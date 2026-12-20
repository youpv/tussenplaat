package nl.youp.radio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.edit
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

internal val roomCommand = SessionCommand("nl.youp.radio.ROOM", Bundle.EMPTY)

internal fun Context.canUseRoom() = Build.VERSION.SDK_INT < 37 ||
    checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

/** Owned by the playback service, not by the visible dialog. The activity
 * can only choose an opaque id from the last search, never an arbitrary URL. */
internal class RoomOutput(
    private val context: Context,
    private val changed: () -> Unit,
    private val failure: (String) -> Unit,
    private val search: () -> List<RoomTarget> = RoomDiscovery(context)::search,
    private val identify: (RoomTarget.Cast) -> String = RoomIdentity::identify,
) {
    companion object {
        const val NAME = "room.name"
        const val READY = "room.ready"
        const val ERROR = "room.error"
        const val SCAN = "scan"
        const val CHECK = "check"
        const val SELECT = "select"
        const val STOP = "stop"
    }

    private val main = Handler(Looper.getMainLooper())
    private val network = Executors.newSingleThreadExecutor()
    private val saved = context.getSharedPreferences("room_receivers", Context.MODE_PRIVATE)
    private var released = false
    private var generation = 0
    private var found = emptyMap<String, RoomTarget>()
    private var inspected: Pair<String, String>? = null
    private var pin: String? = null
    @Volatile private var selected: RoomTarget? = null
    @Volatile var link: RoomLink? = null
        private set
    val active: Boolean get() = selected != null
    private var ready = false
    private var message = ""

    fun writeTo(extras: Bundle) {
        extras.putString(NAME, selected?.name.orEmpty())
        extras.putBoolean(READY, ready)
        extras.putString(ERROR, message)
    }

    private fun async(job: () -> (() -> Bundle)): ListenableFuture<SessionResult> {
        val future = SettableFuture.create<SessionResult>()
        val serial = ++generation
        try {
            network.execute {
                val result = runCatching { job() }
                main.post {
                    if (released || serial != generation || future.isCancelled) {
                        future.set(SessionResult(SessionError.ERROR_INVALID_STATE))
                    } else {
                        val response = result.getOrNull()?.invoke()
                        if (response != null) future.set(SessionResult(SessionResult.RESULT_SUCCESS, response))
                        else future.set(SessionResult(SessionError.ERROR_IO))
                    }
                }
            }
        } catch (_: RejectedExecutionException) { future.set(SessionResult(SessionError.ERROR_INVALID_STATE)) }
        return future
    }

    fun scan(): ListenableFuture<SessionResult> {
        if (!context.canUseRoom()) return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
        found = emptyMap()
        inspected = null
        message = ""
        return async {
            val devices = search().take(48).associateBy { UUID.randomUUID().toString() }
            val result = Bundle().apply {
                putStringArrayList("ids", ArrayList(devices.keys))
                devices.forEach { (id, device) ->
                    putString(id, device.name + "\n" + device.kind + " · " + device.address.hostAddress)
                    putBoolean("cast.$id", device is RoomTarget.Cast)
                }
            }
            return@async { found = devices; result }
        }
    }

    fun check(id: String): ListenableFuture<SessionResult> {
        val cast = found[id] as? RoomTarget.Cast
        if (cast == null || !context.canUseRoom())
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
        inspected = null
        return async {
            val fingerprint = identify(cast)
            val previous = saved.getString(cast.id, null)
            val result = Bundle().apply {
                putString("fingerprint", fingerprint)
                putBoolean("known", previous == fingerprint)
                putBoolean("changed", previous != null && previous != fingerprint)
            }
            return@async { inspected = id to fingerprint; result }
        }
    }

    fun select(id: String, fingerprint: String?): Boolean {
        val device = found[id] ?: return false
        if (!context.canUseRoom() || released) return false
        if (device is RoomTarget.Cast) {
            if (fingerprint == null || inspected != (id to fingerprint)) return false
            saved.edit { putString(device.id, fingerprint) }
        }
        inspected = null
        pause()
        selected = device
        pin = fingerprint
        message = ""
        changed()
        return true
    }

    fun resume(station: Station) {
        if (message.isNotEmpty()) {
            message = ""
            changed()
        }
        val target = selected ?: return
        if (link != null) return
        val expected = pin
        lateinit var current: RoomLink
        current = RoomLink(target.local, target.address, { url, lost ->
            when (target) {
                is RoomTarget.Cast -> RoomCastSession.play(RoomIdentity.open(target, checkNotNull(expected)), url, station.name, lost)
                is RoomTarget.Renderer -> target.device.play(url, station.name)
            }
        }, ready = {
            main.post {
                if (link === current && !released) {
                    ready = true
                    changed()
                }
            }
        }, lost = { text ->
            main.post {
                if (link === current && !released) {
                    // Pause first: never start the phone loudspeaker on network loss.
                    failure(text)
                    disconnect(text)
                }
            }
        })
        link = current
        current.start()
        changed()
    }

    fun pause() {
        val old = link
        link = null
        ready = false
        old?.close()
        if (old != null && !released) changed()
    }

    fun disconnect(text: String = "") {
        pause()
        selected = null
        pin = null
        message = text
        if (!released) changed()
    }

    fun release() {
        released = true
        disconnect()
        network.shutdownNow()
        found = emptyMap()
    }
}
