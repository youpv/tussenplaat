package nl.youp.radio

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Runs on the main thread. The audio thread never waits for a Binder call.
 * The decoder owns the break and the buffered cursor. Android owns the other song.
 */
internal class MusicHandoff(
    private val radio: NativeRadio,
    private val transferFocus: (Boolean) -> Unit,
    private val pauseFromSource: () -> Unit,
    create: (ExternalListener) -> ExternalPlayer,
) : ExternalListener {
    private val handler = Handler(Looper.getMainLooper())
    private val player = create(this)
    private var enabled = false
    private var paused = true
    private var closed = false
    private var id = 0
    private var track: ExternalTrack? = null
    private var pick: ExternalPick? = null
    private var elapsed = 0
    private var stalled = false
    private var pendingSince = 0L
    private var lastEnd = 0L
    private var unavailable = false

    private val tick = object : Runnable {
        override fun run() {
            if (closed || paused || (!enabled && id == 0)) return
            val now = SystemClock.elapsedRealtime()
            when {
                id == 0 -> {
                    val request = radio.externalRequest()
                    if (request != 0) {
                        val readiness = player.status()
                        // The previous callback just paused the next song. Give
                        // the app time to publish PAUSED before requesting it.
                        if (readiness.ready) {
                            id = request
                            pendingSince = now
                            unavailable = false
                            transferFocus(true)
                            player.start(id.toLong())
                        } else if (now - lastEnd >= 500) {
                            unavailable = true
                            radio.externalFailed(request)
                        }
                    }
                }
                track == null -> {
                    // Resolve before the engine's 3 s fallback. This only
                    // cancels an unconfirmed play, never a started song.
                    if (now - pendingSince >= 2300 || radio.externalRequest() != id) {
                        player.finish(id.toLong())
                    }
                }
                radio.externalEnough(id) -> stop()
                !stalled -> updateTime()
            }
            if (!closed && !paused && (enabled || id != 0))
                handler.postDelayed(this, if (track == null) 50 else 200)
        }
    }

    private fun updateTime() {
        val duration = track?.durationMs
        val left = player.remainingMs(id.toLong())
        if (duration != null && left != null && left in 0..duration && duration in 1..Int.MAX_VALUE.toLong()) {
            elapsed = (duration - left).toInt()
            radio.externalRemaining(id, (left - ExternalPlayer.SPOTIFY_TAIL_MS).coerceAtLeast(0).toInt())
        } else radio.externalRemaining(id, -1)
    }

    override fun onEvent(event: ExternalEvent) {
        if (closed || id == 0 || event.requestId != id.toLong()) return
        when (event) {
            is ExternalEvent.Started -> {
                if (!radio.externalStarted(id)) {
                    player.pause(event.requestId)
                    player.finish(event.requestId)
                    return
                }
                track = event.track
                pick = event.pick
                elapsed = 0
                if (paused) player.pause(event.requestId) else updateTime()
            }
            is ExternalEvent.Metadata -> {
                track = event.track
                if (event.pick != null) {
                    pick = event.pick
                    elapsed = 0
                }
            }
            is ExternalEvent.Stalled -> {
                stalled = event.stalled
                if (stalled) radio.externalRemaining(id, -1) else updateTime()
            }
            is ExternalEvent.Paused -> {
                radio.externalRemaining(id, -1)
                if (event.cause == ExternalPauseCause.EXTERNAL && !paused) pauseFromSource()
            }
            is ExternalEvent.Resumed -> updateTime()
            is ExternalEvent.Rejected -> complete(false)
            is ExternalEvent.Finished -> {
                // A manual switch in the music app belongs to the listener.
                // Don't grab focus back from the song they selected.
                if (event.end == ExternalEnd.SKIPPED || event.end == ExternalEnd.REMOTE) pauseFromSource()
                complete(event.end == ExternalEnd.TAIL || event.end == ExternalEnd.NATURAL || event.end == ExternalEnd.TRACK_CHANGED)
            }
        }
    }

    private fun complete(natural: Boolean) {
        val finished = id
        id = 0
        track = null
        pick = null
        stalled = false
        unavailable = !natural
        if (natural) lastEnd = SystemClock.elapsedRealtime()
        transferFocus(false)
        if (natural) radio.externalEnded(finished) else radio.externalFailed(finished)
    }

    fun describe(state: NowPlaying): NowPlaying {
        if (id == 0) {
            if (!state.filler) unavailable = false
            return if (unavailable && enabled && state.filler) state.copy(status = "Lokale muziek") else state
        }
        val song = track
        return state.copy(
            title = song?.title ?: "Spotify",
            artist = song?.artist.orEmpty(), artwork = "",
            status = when {
                song == null -> "Spotify starten…"
                stalled -> "Spotify laadt…"
                pick == ExternalPick.DISCOVERY -> "Spotify · ontdekt"
                pick == ExternalPick.QUEUE -> "Spotify · wachtrij"
                else -> "Spotify"
            },
            filler = true, spotify = song != null, buffering = false, elapsed = elapsed,
            total = song?.durationMs?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: 0,
        )
    }

    fun configure(value: Boolean) {
        if (value == enabled) return
        enabled = value
        radio.useExternal(value)
        if (!enabled && id != 0 && track == null) player.finish(id.toLong())
        schedule()
    }

    val busy: Boolean get() = id != 0

    /** Ends an already playing track: for "Nu casten", or when the radio is
     * back right after the listener turned it on. */
    fun stop() {
        if (id == 0) return
        val request = id.toLong()
        if (track != null) player.pause(request)
        player.finish(request)
    }

    fun next(): Boolean {
        if (id == 0) return false
        if (!paused && track != null && !stalled && radio.canReplace(id) && !player.next(id.toLong())) {
            // The queue may have ended or have no compatible track left.
            // The requested skip ends this song. The engine can use local music if needed.
            player.pause(id.toLong())
            player.finish(id.toLong())
        }
        return true
    }

    private fun schedule() {
        handler.removeCallbacks(tick)
        if (!paused && (enabled || id != 0)) handler.post(tick)
    }

    fun pause() {
        if (paused) return
        paused = true
        schedule()
        if (id != 0) {
            if (track == null) player.finish(id.toLong()) else player.pause(id.toLong())
        }
    }

    fun play() {
        if (!paused) return
        paused = false
        if (id != 0 && track != null) player.resume(id.toLong())
        schedule()
    }

    fun close() {
        closed = true
        handler.removeCallbacks(tick)
        player.release()
    }
}
