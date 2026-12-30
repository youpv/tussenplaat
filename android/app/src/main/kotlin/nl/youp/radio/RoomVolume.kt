package nl.youp.radio

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executor

internal data class RoomLevel(val value: Int, val muted: Boolean = false) {
    init { require(value in 0..100) }
}

/** All device IO runs on the service's network executor. */
internal interface RoomVolume {
    /** Null without a usable control. Throws when the device didn't answer. */
    fun readLevel(): RoomLevel?
    fun setLevel(level: RoomLevel)
}

internal interface CastConnection : RoomVolume, AutoCloseable

/** A sender never sets a default level on a receiver. If there is no remote
 * control (e.g. a fixed HDMI output), attenuate just our own encoded stream.
 * That comes on top of the device's own level, so a device that is merely out
 * of reach for a moment must never end up there. */
internal class RoomVolumeControl(
    private val worker: Executor,
    private val changed: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var device: RoomVolume? = null
    @Volatile private var version = 0L
    private var software = RoomLevel(100)
    /** The level of a fixed device: what our own stream sounds like at 100%. */
    private var base = 100
    /** The device has told its level, so it has a control. */
    private var known = false
    private var unanswered = 0
    private var wish: RoomLevel? = null
    private var refusals = 0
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
        gain = if (value.muted) 0f else minOf(1f, value.value / base.toFloat())
        level = value
        changed()
    }

    fun set(value: RoomLevel) {
        if (level == null || value == level) return
        if (device == null) return useSoftware(value)
        level = value
        refusals = 0
        send(value)
        changed()
    }

    private fun send(value: RoomLevel) {
        val remote = device ?: return
        val serial = ++version
        wish = value
        // Coalesce intermediate positions while dragging, never queue up a
        // string of slow SOAP requests for a device the listener left.
        main.removeCallbacks(refresh)
        main.removeCallbacksAndMessages(this)
        main.postDelayed({
            worker.execute {
                if (serial != version) return@execute
                val ok = runCatching { remote.setLevel(value) }.isSuccess
                main.post {
                    if (serial != version) return@post
                    if (ok) wish = null else refusals++
                    main.postDelayed(refresh, 800)
                }
            }
        }, this, 80)
    }

    private val refresh = object : Runnable {
        override fun run() {
            val remote = device ?: return
            val serial = version
            worker.execute {
                val answer = runCatching { remote.readLevel() }
                main.post {
                    if (serial != version) return@post
                    val current = answer.getOrNull()
                    val wanted = wish
                    if (current == null) {
                        if (known || answer.isFailure && ++unanswered < 3) main.postDelayed(this, 3_000)
                        else useSoftware(level ?: software)
                        return@post
                    }
                    known = true
                    if (wanted != null && wanted != current) {
                        // The request was lost. Refused twice, by a device that
                        // does answer, means that its level is fixed.
                        if (refusals < 2) return@post send(wanted)
                        base = current.value.coerceAtLeast(1)
                        return@post useSoftware(wanted)
                    }
                    wish = null
                    if (current != level) {
                        level = current
                        changed()
                    }
                    main.postDelayed(this, 3_000)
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
        wish = null
        unanswered = 0
        refusals = 0
        if (reset) {
            known = false
            base = 100
            software = RoomLevel(100)
            gain = 1f
        }
    }
}
