package nl.youp.radio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Convert a raw AAC-LC access unit from MediaCodec to an ADTS frame.
 * MPEG-4, no CRC, 48 kHz (index 3), stereo, one access unit per frame. */
internal fun aacHeader(payloadBytes: Int): ByteArray {
    val size = payloadBytes + 7
    require(size in 8..8191)
    return byteArrayOf(0xff.toByte(), 0xf1.toByte(), 0x4c, (0x80 or (size ushr 11)).toByte(),
        (size ushr 3).toByte(), ((size shl 5) or 31).toByte(), 0xfc.toByte())
}

/** One encoder per room session, on its own thread. The samples come only
 * from Radio's final mix. The device microphone and Spotify are never inputs. */
internal class RoomEncoder(private val packet: (ByteArray) -> Unit) : RoomCodec {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private var submitted = 0L
    private val info = MediaCodec.BufferInfo()

    init {
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48_000, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (error: Exception) {
            codec.release()
            throw error
        }
    }

    override fun write(pcm: ShortArray, gain: Float) {
        var offset = 0
        val deadline = System.nanoTime() + 2_000_000_000L
        while (offset < pcm.size) {
            drain()
            if (System.nanoTime() > deadline) throw IOException("Audio-encoder reageert niet")
            val index = codec.dequeueInputBuffer(15_000)
            if (index < 0) continue
            val data = checkNotNull(codec.getInputBuffer(index)).apply { clear() }.order(ByteOrder.nativeOrder())
            val n = minOf(pcm.size - offset, data.remaining() / 4 * 2)
            if (gain == 1f) data.asShortBuffer().put(pcm, offset, n)
            else for (i in offset until offset + n) data.putShort((pcm[i] * gain).roundToInt().toShort())
            codec.queueInputBuffer(index, 0, n * 2, submitted * 1_000_000 / 48_000, 0)
            submitted += n / 2
            offset += n
        }
        drain()
    }

    private fun drain() {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return
            if (index < 0) continue
            val next = try {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val bytes = checkNotNull(codec.getOutputBuffer(index))
                    val header = aacHeader(info.size)
                    header.copyOf(header.size + info.size).also {
                        bytes.position(info.offset)
                        bytes.get(it, header.size, info.size)
                    }
                } else null
            } finally { codec.releaseOutputBuffer(index, false) }
            if (next != null) packet(next)
        }
    }

    override fun close() {
        try { codec.stop() } finally { codec.release() }
    }
}
