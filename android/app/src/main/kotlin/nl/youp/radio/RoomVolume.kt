package nl.youp.radio

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executor

internal data class RoomLevel(val value: Int, val muted: Boolean = false) {
    init { require(value in 0..100) }
}

/** All device IO runs on the service's network executor. */
internal interface RoomVolume {
    fun readLevel(): RoomLevel?
    fun setLevel(level: RoomLevel)
}

internal interface CastConnection : RoomVolume, AutoCloseable

/** A sender never sets a default level on a receiver. If there is no remote
 * control (e.g. a fixed HDMI output), attenuate just our own encoded stream. */
internal class RoomVolumeControl(
    private val worker: Executor,
    private val changed: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var device: RoomVolume? = null
    @Volatile private var version = 0L
    private var software = RoomLevel(100)
    var level: RoomLevel? = null
        private set
    @Volatile var gain = 1f
        private set
    val digital get() = device == null

    fun attach(remote: RoomVolume?) {
        detach()
        device = remote
        if (remote != null && software == RoomLevel(100)) refresh.run()
        else useSoftware(software)
    }

    private fun useSoftware(value: RoomLevel) {
        device = null
        software = value
        gain = if (value.muted) 0f else value.value / 100f
        level = value
        changed()
    }

    fun set(value: RoomLevel) {
        if (level == null || value == level) return
        val remote = device ?: return useSoftware(value)
        val serial = ++version
        level = value
        // Coalesce intermediate positions while dragging, never queue up a
        // string of slow SOAP requests for a device the listener left.
        main.removeCallbacks(refresh)
        main.removeCallbacksAndMessages(this)
        main.postDelayed({
            worker.execute {
                if (serial != version) return@execute
                val ok = runCatching { remote.setLevel(value) }.isSuccess
                main.post {
                    if (serial == version) {
                        if (ok) main.postDelayed(refresh, 800)
                        else useSoftware(value)
                    }
                }
            }
        }, this, 80)
        changed()
    }

    private val refresh = object : Runnable {
        override fun run() {
            val remote = device ?: return
            val serial = version
            worker.execute {
                val current = runCatching { remote.readLevel() }.getOrNull()
                main.post {
                    if (serial != version) return@post
                    if (current == null) useSoftware(level ?: software)
                    else {
                        if (current != level) {
                            level = current
                            changed()
                        }
                        main.postDelayed(this, 3_000)
                    }
                }
            }
        }
    }

    fun detach(reset: Boolean = false) {
        version++
        main.removeCallbacks(refresh)
        main.removeCallbacksAndMessages(this)
        device = null
        level = null
        if (reset) {
            software = RoomLevel(100)
            gain = 1f
        }
    }
}
