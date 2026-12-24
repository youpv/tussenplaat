package nl.youp.radio

import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal interface RoomCodec : Closeable {
    fun write(pcm: ShortArray, gain: Float)
}

/** How much sound the receiver has been given beyond what it can have played. */
internal class RoomLead(private val now: () -> Long = System::nanoTime) {
    private var began = now()
    private var frames = 0L
    val nanos: Long get() = frames * 1_000_000_000L / 48_000 - (now() - began)
    fun sent(count: Int) { frames += count }
    fun restart() {
        began = now()
        frames = 0
    }
}

/**
 * The receiver requests the local URL *before* Cast confirms PLAYING.
 * Run the control connection and encoder independently so neither waits
 * on the other. The radio cursor stays parked until a real GET arrives.
 */
internal class RoomLink(
    private val source: Inet4Address,
    private val destination: Inet4Address,
    private val connect: (String, (String) -> Unit) -> AutoCloseable,
    private val ready: () -> Unit,
    private val lost: (String) -> Unit,
    private val encoder: ((ByteArray) -> Unit) -> RoomCodec = ::RoomEncoder,
) : Closeable {
    companion object {
        /** Measured on a Sonos with a strong signal: stalls of 0.4, 1.3 and
         * 2.9 s within half a minute. A receiver keeps no more sound than it
         * was sent, so stay this far ahead and catch up after a stall. The
         * sound in the room trails the phone by the same amount. */
        const val LEAD_SECONDS = 4
        /** A receiver with a full buffer may stop reading for a while. */
        const val PATIENCE_SECONDS = 8L
        private const val LEAD = LEAD_SECONDS * 1_000_000_000L
        private const val LOW = 1_000_000_000L
    }

    private data class Audio(val samples: ShortArray, val gain: Float)
    private val queue = ArrayBlockingQueue<Audio>(8)
    private val closed = AtomicBoolean()
    @Volatile private var relay: RoomRelay? = null
    @Volatile private var accepted = false
    @Volatile private var control: AutoCloseable? = null
    val volume: RoomVolume? get() = control as? RoomVolume
    val canWrite: Boolean get() = !closed.get() && relay?.connected == true

    fun start() {
        thread(name = "Radio · encoder", isDaemon = true, priority = Thread.MAX_PRIORITY) {
            try {
                RoomRelay(source, destination).use { server ->
                    relay = server
                    if (closed.get()) return@thread
                    encoder(server::packet).use { output ->
                        startReceiver(server.url)
                        var lastActive = System.nanoTime()
                        var started = false
                        // A receiver expects continuous AAC even while a new
                        // station fills its first buffer. Never advance the
                        // radio or a replacement track to fill a network gap.
                        val silence = ShortArray(96 * 60)
                        val lead = RoomLead()
                        var request = 0
                        while (!closed.get()) {
                            if (server.connected) {
                                lastActive = System.nanoTime()
                                // A receiver that opens the stream again starts empty.
                                if (request != server.requests) {
                                    request = server.requests
                                    lead.restart()
                                }
                                val early = lead.nanos - LEAD
                                if (early > 0) {
                                    TimeUnit.NANOSECONDS.sleep(minOf(early, 60_000_000L))
                                    continue
                                }
                                val audio = queue.poll(60, TimeUnit.MILLISECONDS)
                                if (audio == null) {
                                    // The receiver still has sound to play. Silence now
                                    // would be a hole in the middle of a song.
                                    if (lead.nanos > LOW || closed.get() || !server.connected) continue
                                    output.write(silence, 1f)
                                    lead.sent(silence.size / 2)
                                    continue
                                }
                                output.write(audio.samples, audio.gain)
                                lead.sent(audio.samples.size / 2)
                                if (accepted && !started) {
                                    started = true
                                    ready()
                                }
                            } else {
                                val limit = if (started) 6 else 25
                                if (System.nanoTime() - lastActive > TimeUnit.SECONDS.toNanos(limit.toLong()))
                                    throw IOException("De ontvanger haalt het geluid niet op.")
                                Thread.sleep(25)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                fail("De ontvanger krijgt geen geluid. Controleer het wifi-netwerk en probeer het opnieuw.")
            }
        }
    }

    private fun startReceiver(url: String) {
        thread(name = "Radio · afspeelapparaat", isDaemon = true) {
            try {
                if (closed.get()) return@thread
                val session = connect(url, ::fail)
                synchronized(this) {
                    if (!closed.get()) {
                        control = session
                        accepted = true
                        return@thread
                    }
                }
                session.close()
            } catch (error: Exception) {
                if (!closed.get()) android.util.Log.w("Radio", "Ontvanger starten: ${error.javaClass.simpleName}")
                fail(if (error is RoomCastSession.Failure) error.message!!
                    else "De ontvanger reageert niet. Tik op afspelen om het opnieuw te proberen.")
            }
        }
    }

    /** Blocks once the receiver is far enough ahead. A slow sink must slow
     * down the producer rather than silently dropping a piece of a song. */
    fun write(pcm: ShortArray, from: Int, until: Int, gain: Float) {
        if (closed.get()) return
        if (!queue.offer(Audio(pcm.copyOfRange(from, until), gain), PATIENCE_SECONDS, TimeUnit.SECONDS))
            fail("Het afspeelapparaat reageert niet meer.")
    }

    private fun fail(reason: String) {
        if (shutdown()) lost(reason)
    }

    private fun shutdown(): Boolean {
        if (!closed.compareAndSet(false, true)) return false
        queue.clear()
        val session = synchronized(this) { control.also { control = null } }
        thread(name = "Radio · verbreken", isDaemon = true) {
            relay?.close()
            runCatching { session?.close() }
        }
        return true
    }

    override fun close() { shutdown() }
}
