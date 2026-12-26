package nl.youp.radio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.edit
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.net.InetAddress
import java.net.NetworkInterface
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
    private val search: ((RoomTarget) -> Unit) -> Int = RoomDiscovery(context)::search,
    private val identify: (RoomTarget.Cast) -> String = RoomIdentity::identify,
    levelChanged: () -> Unit = changed,
    private val onNetwork: (InetAddress) -> Boolean = { runCatching { NetworkInterface.getByInetAddress(it) != null }.getOrDefault(true) },
) {
    companion object {
        const val NAME = "room.name"
        const val READY = "room.ready"
        const val ERROR = "room.error"
        const val DIGITAL = "room.digital"
        const val SCAN = "scan"
        const val MORE = "more"
        const val CANCEL = "cancel"
        const val CHECK = "check"
        const val SELECT = "select"
        const val ASK_TIMING = "room.askTiming"
        const val AFTER_SONG = "room.afterSong"
        const val CAST_NOW = "castNow"
        const val STOP = "stop"
        /** How long a paused radio may still continue on the same speaker. */
        const val KEEP = 5 * 60_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private val network = Executors.newSingleThreadExecutor()
    val volume = RoomVolumeControl(network, levelChanged)
    private val saved = context.getSharedPreferences("room_receivers", Context.MODE_PRIVATE)
    private var released = false
    private var generation = 0
    private val found = linkedMapOf<String, RoomTarget>()
    private var scanning: java.util.concurrent.Future<*>? = null
    private var waiting: SettableFuture<SessionResult>? = null
    private var issue = 0
    private var inspected: Pair<String, String>? = null
    private var pin: String? = null
    @Volatile private var selected: RoomTarget? = null
    @Volatile var link: RoomLink? = null
        private set
    val active: Boolean get() = selected != null
    var waitingForSpotify = false
        private set
    private var ready = false
    private var message = ""
    private var silentSince = 0L
    private val expire = Runnable { leaveSilent() }

    fun writeTo(extras: Bundle) {
        extras.putString(NAME, selected?.name.orEmpty())
        extras.putBoolean(READY, ready)
        extras.putBoolean(AFTER_SONG, waitingForSpotify)
        extras.putString(ERROR, message)
        extras.putBoolean(DIGITAL, volume.digital)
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
        cancelSearch()
        found.clear()
        inspected = null
        message = ""
        issue = 0
        val serial = ++generation
        scanning = network.submit {
            val result = try {
                search { device ->
                    main.post {
                        if (serial != generation || scanning == null || found.size >= 48) return@post
                        if (found.values.none { existing -> existing.sameReceiver(device) }) {
                            found[UUID.randomUUID().toString()] = device
                            deliver()
                        }
                    }
                }
            } catch (_: InterruptedException) {
                return@submit
            } catch (_: SecurityException) {
                R.string.room_permission
            } catch (_: Exception) {
                R.string.room_search_failed
            }
            main.post {
                if (serial != generation || scanning == null) return@post
                scanning = null
                issue = result
                deliver()
            }
        }
        return more(0)
    }

    private fun RoomTarget.sameReceiver(other: RoomTarget): Boolean {
        // A speaker group and an individual Cast speaker can share an IP address.
        if (this is RoomTarget.Cast && other is RoomTarget.Cast)
            return id == other.id || (address == other.address && port == other.port)
        return kind == other.kind && address == other.address
    }

    /** At most one outstanding request. Return as soon as something changes,
     * without polling, reordering rows or exposing local devices to other apps. */
    fun more(count: Int): ListenableFuture<SessionResult> {
        val next = SettableFuture.create<SessionResult>()
        waiting?.set(SessionResult(SessionError.ERROR_INVALID_STATE))
        waiting = next
        if (count != found.size || scanning == null) deliver()
        return next
    }

    private fun deliver() {
        val next = waiting ?: return
        waiting = null
        val data = Bundle().apply {
            putStringArrayList("ids", ArrayList(found.keys))
            putBoolean("scanning", scanning != null)
            putInt("issue", issue)
            found.forEach { (id, device) ->
                putString(id, device.name + "\n" + device.kind)
                putBoolean("cast.$id", device is RoomTarget.Cast)
            }
        }
        next.set(SessionResult(SessionResult.RESULT_SUCCESS, data))
    }

    fun cancelSearch() {
        scanning?.cancel(true)
        scanning = null
        deliver()
    }

    fun check(id: String): ListenableFuture<SessionResult> {
        cancelSearch()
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

    fun select(id: String, fingerprint: String?, afterSong: Boolean = false): Boolean {
        cancelSearch()
        val device = found[id] ?: return false
        if (!context.canUseRoom() || released) return false
        if (device is RoomTarget.Cast) {
            if (fingerprint == null || inspected != (id to fingerprint)) return false
            saved.edit { putString(device.id, fingerprint) }
        }
        inspected = null
        pause()
        volume.detach(reset = true)
        waitingForSpotify = afterSong
        selected = device
        pin = fingerprint
        message = ""
        silent()
        changed()
        return true
    }

    private fun silent() {
        silentSince = SystemClock.elapsedRealtime()
        main.removeCallbacks(expire)
        main.postDelayed(expire, KEEP)
    }

    /** The choice of a speaker lasts as long as something plays there, a short
     * pause included. Afterwards, or away from its network, the phone or the
     * car plays again. With [now] the pause doesn't count. */
    fun leaveSilent(now: Boolean = false) {
        val target = selected ?: return
        if (link != null || (waitingForSpotify && !now)) return
        // The timer stands still while the phone sleeps. The clock doesn't.
        if (now || SystemClock.elapsedRealtime() - silentSince >= KEEP || !onNetwork(target.local)) disconnect()
    }

    fun resume() {
        if (waitingForSpotify || message.isNotEmpty()) {
            waitingForSpotify = false
            message = ""
            changed()
        }
        val target = selected ?: return
        if (link != null) return
        val expected = pin
        val title = context.applicationInfo.loadLabel(context.packageManager).toString()
        lateinit var current: RoomLink
        current = RoomLink(target.local, target.address, { url, lost ->
            when (target) {
                is RoomTarget.Cast -> RoomCastSession.play(RoomIdentity.open(target, checkNotNull(expected)), url, title, lost)
                is RoomTarget.Renderer -> target.device.play(url, title)
            }
        }, ready = {
            main.post {
                if (link === current && !released) {
                    ready = true
                    volume.attach(when (target) {
                        is RoomTarget.Cast -> current.volume
                        is RoomTarget.Renderer -> target.device.volume
                    })
                    changed()
                }
            }
        }, lost = { text ->
            main.post {
                if (link === current && !released) {
                    // Pause first: never start the phone loudspeaker on network loss.
                    failure(text)
                    // Retain the chosen room. A retry must never play through
                    // the phone simply because the last connection failed.
                    message = text
                    changed()
                }
            }
        })
        link = current
        main.removeCallbacks(expire)
        current.start()
        changed()
    }

    fun pause() {
        val old = link
        volume.detach()
        link = null
        ready = false
        old?.close()
        if (old != null && !released) {
            silent()
            changed()
        }
    }

    fun disconnect(text: String = "") {
        pause()
        main.removeCallbacks(expire)
        selected = null
        waitingForSpotify = false
        volume.detach(reset = true)
        pin = null
        message = text
        if (!released) changed()
    }

    fun release() {
        released = true
        cancelSearch()
        disconnect()
        network.shutdownNow()
        found.clear()
    }
}
