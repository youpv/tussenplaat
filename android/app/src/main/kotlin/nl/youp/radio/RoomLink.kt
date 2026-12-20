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
    private data class Audio(val samples: ShortArray, val gain: Float)
    private val queue = ArrayBlockingQueue<Audio>(8)
    private val closed = AtomicBoolean()
    @Volatile private var relay: RoomRelay? = null
    @Volatile private var accepted = false
    @Volatile private var control: AutoCloseable? = null
    val volume: RoomVolume? get() = control as? RoomVolume
    val canWrite: Boolean get() = !closed.get() && relay?.connected == true

    fun start() {
        thread(name = "Radio · encoder", isDaemon = true) {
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
                        while (!closed.get()) {
                            if (server.connected) {
                                lastActive = System.nanoTime()
                                val audio = queue.poll(60, TimeUnit.MILLISECONDS)
                                if (audio == null) {
                                    if (!closed.get() && server.connected) output.write(silence, 1f)
                                    continue
                                }
                                output.write(audio.samples, audio.gain)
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

    /** Called at the 48 kHz render rate. A slow sink must slow down the
     * producer rather than silently dropping a piece of a song. */
    fun write(pcm: ShortArray, from: Int, until: Int, gain: Float) {
        if (closed.get()) return
        if (!queue.offer(Audio(pcm.copyOfRange(from, until), gain), 2, TimeUnit.SECONDS))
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
