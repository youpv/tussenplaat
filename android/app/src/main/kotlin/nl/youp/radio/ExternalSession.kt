package nl.youp.radio

// Pure state machine behind ExternalPlayer. No Android imports, so plain JVM tests drive it.

internal enum class ExternalState { PLAYING, PAUSED, TRANSITION, STOPPED, ERROR, NONE }

internal data class ExternalSnapshot(
    val state: ExternalState,
    val local: Boolean,
    val positionMs: Long?,
    val updatedAtMs: Long,
    val speed: Float,
    val canPlay: Boolean,
    val canPause: Boolean,
    val canSeek: Boolean,
    val track: ExternalTrack?,
    val canNext: Boolean = false,
    val canPlayId: Boolean = false,
) {
    fun positionAt(nowMs: Long): Long? {
        val base = positionMs ?: return null
        val moved = if (state == ExternalState.PLAYING) ((nowMs - updatedAtMs).coerceAtLeast(0) * speed).toLong() else 0L
        val position = (base + moved).coerceAtLeast(0)
        return track?.durationMs?.let { position.coerceAtMost(it) } ?: position
    }
}

internal interface ExternalObserver {
    fun changed()
    fun gone()
}

/** One controllable session. Implementations only exist for the source's allowed package. */
internal interface ExternalPort {
    val packageName: String
    fun snapshot(): ExternalSnapshot?
    fun play()
    fun queue(): List<SpotifyChoice>
    fun playTrack(choice: SpotifyChoice)
    fun next()
    fun pause()
    fun seekTo(positionMs: Long)
    fun observe(observer: ExternalObserver)
    fun unobserve()
}

internal interface ExternalSource {
    val allowedPackage: String
    fun hasAccess(): Boolean
    /** May throw SecurityException when access was revoked between checks. */
    fun session(): ExternalPort?
}

internal interface ExternalClock {
    fun now(): Long
    fun isMainThread(): Boolean
    /** Returns a cancel function. */
    fun after(delayMs: Long, block: () -> Unit): () -> Unit
}

internal class ExternalSession(
    private val source: ExternalSource,
    private val clock: ExternalClock,
    private val listener: ExternalListener,
    private val startTimeoutMs: Long = 5_000,
    private val endLeadMs: Long = 0,
    private val select: ((ExternalTrack?, List<SpotifyChoice>) -> SpotifyChoice?)? = null,
    private val discover: (() -> List<SpotifyChoice>)? = null,
) : ExternalPlayer {
    private enum class Phase { STARTING, PLAYING, PAUSED }

    private inner class Request(val id: Long, val port: ExternalPort) : ExternalObserver {
        var phase = Phase.STARTING
        var track: ExternalTrack? = null
        var lastPlaying: ExternalSnapshot? = null
        var pauseRequested = false
        var resumeRequested = false
        var stalled = false
        var sentAtMs = 0L
        var cancelTimeout: () -> Unit = {}
        var overlap: Overlap? = null
        var wanted: SpotifyChoice? = null
        fun confirmPick(): ExternalPick? {
            val choice = wanted ?: return null
            wanted = null
            return if (choice.queueId >= 0) ExternalPick.QUEUE else ExternalPick.DISCOVERY
        }
        var switching = false
        var cancelDirect: () -> Unit = {}

        override fun changed() { if (active === this) onChanged(this) }
        override fun gone() { if (active === this) onGone(this) }
    }

    // Spotify can publish the NEXT title while the original is still fading.
    // On the Samsung this happened 5949 ms before the end of Starman. Track
    // the remaining overlap in *playback* time, including pauses and stalls.
    private data class Overlap(val nextKey: String, val finishAtMs: Long)

    private var active: Request? = null
    private var released = false
    private var directIgnored = false

    private fun choose(port: ExternalPort, snapshot: ExternalSnapshot): SpotifyChoice? {
        val pick = select ?: return null
        val queue = port.queue()
        // Queue ids are session-specific. Preserve them for duplicate recordings.
        val pool = if (snapshot.canPlayId && !directIgnored && discover != null) queue + discover() else queue
        return pick(snapshot.track, pool)
    }

    private fun playChoice(request: Request, choice: SpotifyChoice, before: ExternalSnapshot) {
        request.cancelDirect()
        request.wanted = choice
        if (choice.queueId < 0 && discover != null) {
            // Some Spotify versions advertise an action but leave the original
            // song unchanged. Try the ordinary queue once, while there is still
            // time in the engine's start window. Never race a pending transition.
            request.cancelDirect = clock.after(700) {
                if (active !== request || request.wanted !== choice || request.pauseRequested) return@after
                val now = request.port.snapshot() ?: return@after
                if (!now.local || now.state != before.state || now.track?.key != before.track?.key) return@after
                directIgnored = true
                val queued = select?.invoke(now.track, request.port.queue())?.takeIf { it.queueId >= 0 }
                when {
                    queued != null -> playChoice(request, queued, now)
                    request.phase == Phase.STARTING ->
                        end(request, ExternalReason.NO_CONFIRMATION, ExternalEnd.CALLER)
                    else -> endSkipped(request, now)
                }
            }
        }
        command(request) { it.playTrack(choice) }
    }

    private fun endSkipped(request: Request, state: ExternalSnapshot) {
        // The listener explicitly asked to skip. Stop only the same local track.
        if (state.local && state.canPause && state.track?.key == request.track?.key) {
            detach(request)
            if (state.state == ExternalState.PLAYING) command(request) { it.pause() }
            emit(ExternalEvent.Finished(request.id, ExternalEnd.CALLER, request.track))
        }
    }

    override fun status(): ExternalStatus {
        checkThread()
        active?.let { return ExternalStatus(ExternalReason.ALREADY_PLAYING, it.track, it.id) }
        return when (val found = find()) {
            is Found -> ExternalStatus(readiness(found.snapshot), found.snapshot?.track, null)
            is Missing -> ExternalStatus(found.reason, null, null)
        }
    }

    override fun start(requestId: Long): ExternalReason? {
        checkThread()
        active?.let { end(it, ExternalReason.CALLER, ExternalEnd.CALLER) }
        if (released) return reject(requestId, ExternalReason.CALLER)
        val found = when (val result = find()) {
            is Found -> result
            is Missing -> return reject(requestId, result.reason)
        }
        readiness(found.snapshot)?.let { return reject(requestId, it) }
        val snapshot = found.snapshot ?: return reject(requestId, ExternalReason.NOT_PAUSED)
        val request = Request(requestId, found.port)
        val choice = choose(request.port, snapshot)
        if (select != null && choice == null) return reject(requestId, ExternalReason.NO_TRACK)
        request.track = snapshot.track
        active = request
        request.port.observe(request)
        request.sentAtMs = clock.now()
        request.wanted = choice
        request.cancelTimeout = clock.after(startTimeoutMs) {
            if (active === request && request.phase == Phase.STARTING) end(request, ExternalReason.NO_CONFIRMATION, ExternalEnd.CALLER)
        }
        if (choice != null) {
            playChoice(request, choice, snapshot)
        } else {
            if (snapshot.canSeek && (snapshot.positionMs ?: 0) > FRESH_MS) command(request) { it.seekTo(0) }
            command(request) { it.play() }
        }
        // A session may already report PLAYING synchronously (in-process sessions).
        if (active === request) onChanged(request)
        return null
    }

    override fun next(requestId: Long): Boolean {
        checkThread()
        val request = active?.takeIf { it.id == requestId && it.phase == Phase.PLAYING && !it.switching } ?: return false
        val state = request.port.snapshot()?.takeIf { it.local && it.state == ExternalState.PLAYING } ?: return false
        val choice = choose(request.port, state)
        if (choice == null && (select != null || !state.canNext)) return false
        request.cancelTimeout()
        request.switching = true
        request.wanted = choice
        request.overlap = null
        request.stalled = true
        emit(ExternalEvent.Stalled(request.id, true))
        request.cancelTimeout = clock.after(startTimeoutMs) {
            if (active === request && request.switching) {
                val now = request.port.snapshot()
                request.switching = false
                request.wanted = null
                if (now?.local == true && now.state == ExternalState.PLAYING && now.canPause &&
                    now.track?.key == state.track?.key) endSkipped(request, now)
                else request.changed()
            }
        }
        if (choice != null) playChoice(request, choice, state) else command(request) { it.next() }
        return true
    }

    override fun pause(requestId: Long): Boolean {
        checkThread()
        val request = active?.takeIf { it.id == requestId && it.phase == Phase.PLAYING } ?: return false
        request.pauseRequested = true
        command(request) { it.pause() }
        return true
    }

    override fun resume(requestId: Long): Boolean {
        checkThread()
        val request = active?.takeIf { it.id == requestId && it.phase == Phase.PAUSED } ?: return false
        val snapshot = request.port.snapshot() ?: return false
        if (snapshot.state != ExternalState.PAUSED || !snapshot.canPlay || !snapshot.local) return false
        request.resumeRequested = true
        command(request) { it.play() }
        return true
    }

    override fun finish(requestId: Long) {
        checkThread()
        active?.takeIf { it.id == requestId }?.let { end(it, ExternalReason.CALLER, ExternalEnd.CALLER) }
    }

    override fun remainingMs(requestId: Long): Long? {
        checkThread()
        val request = active?.takeIf { it.id == requestId && it.phase == Phase.PLAYING && !it.switching } ?: return null
        val snapshot = request.port.snapshot()?.takeIf { it.state == ExternalState.PLAYING && it.speed > 0f } ?: return null
        val position = snapshot.positionAt(clock.now()) ?: return null
        request.overlap?.let {
            if (snapshot.track?.key != it.nextKey) return null
            return (it.finishAtMs - position).coerceAtLeast(0)
        }
        if (snapshot.track?.key != request.track?.key) return null
        val duration = snapshot.track?.durationMs ?: return null
        return (duration - position).coerceAtLeast(0)
    }

    override fun release() {
        checkThread()
        active?.let { end(it, ExternalReason.CALLER, ExternalEnd.CALLER) }
        released = true
    }

    private fun onChanged(request: Request) {
        val snapshot = request.port.snapshot()
        if (snapshot == null) return finishOrReject(request, ExternalEnd.SESSION_GONE, ExternalReason.SESSION_GONE)
        if (!snapshot.local) return finishOrReject(request, ExternalEnd.REMOTE, ExternalReason.REMOTE)
        when (request.phase) {
            Phase.STARTING -> onStarting(request, snapshot)
            Phase.PLAYING, Phase.PAUSED -> onRunning(request, snapshot)
        }
        if (active === request && request.phase == Phase.PLAYING && !request.switching && endLeadMs > 0) {
            // Handler time only schedules the next sample. Confirm the player, song,
            // route and playback position again before sending any pause.
            request.cancelTimeout()
            if (snapshot.state != ExternalState.PLAYING || !snapshot.speed.isFinite() || snapshot.speed <= 0 ||
                request.pauseRequested || !snapshot.canPause || snapshot.updatedAtMs <= 0) return
            val position = snapshot.positionAt(clock.now()) ?: return
            val overlap = request.overlap
            val key = overlap?.nextKey ?: request.track?.key ?: return
            if (snapshot.track?.key != key) return
            val duration = overlap?.finishAtMs ?: snapshot.track.durationMs ?: return
            val left = duration - position - endLeadMs
            if (left > 0) {
                request.cancelTimeout = clock.after((left / snapshot.speed).toLong().coerceAtLeast(1)) { request.changed() }
            } else {
                detach(request)
                command(request) { it.pause() }
                emit(ExternalEvent.Finished(request.id, ExternalEnd.TAIL, request.track))
            }
        }
    }

    private fun onStarting(request: Request, snapshot: ExternalSnapshot) {
        when (snapshot.state) {
            ExternalState.PLAYING -> {
                val track = snapshot.track ?: return
                if (request.wanted?.matches(track) == false) return
                request.cancelDirect()
                val pick = request.confirmPick()
                request.cancelTimeout()
                request.phase = Phase.PLAYING
                request.track = track
                request.lastPlaying = snapshot
                val now = clock.now()
                val fromStart = (snapshot.positionAt(now) ?: Long.MAX_VALUE) <= FRESH_MS + (now - request.sentAtMs)
                emit(ExternalEvent.Started(request.id, track, fromStart, pick))
            }
            ExternalState.ERROR, ExternalState.STOPPED, ExternalState.NONE ->
                end(request, ExternalReason.NO_CONFIRMATION, ExternalEnd.CALLER)
            // PAUSED (our play not processed yet) and TRANSITION (buffering): keep waiting for the timeout.
            ExternalState.PAUSED, ExternalState.TRANSITION -> Unit
        }
    }

    private fun onRunning(request: Request, snapshot: ExternalSnapshot) {
        val previous = request.lastPlaying
        val track = snapshot.track
        val now = clock.now()
        if (request.switching) {
            if (snapshot.state == ExternalState.PLAYING && track != null && track.key != request.track?.key &&
                request.wanted?.matches(track) != false) {
                request.cancelTimeout()
                request.cancelDirect()
                request.switching = false
                val pick = request.confirmPick()
                request.track = track
                request.lastPlaying = snapshot
                request.stalled = false
                emit(ExternalEvent.Metadata(request.id, track, pick))
                emit(ExternalEvent.Stalled(request.id, false))
                return
            }
            if (!request.pauseRequested && snapshot.state != ExternalState.ERROR) return
            request.switching = false
            request.cancelTimeout()
        }
        val endKnown = previous?.track?.durationMs != null
        val left = previous?.let { old ->
            old.track?.durationMs?.minus(old.positionAt(now) ?: return@let null)
        }
        val nearEnd = left != null && left <= END_SLACK_MS

        // Track switch: next queue item (or a different item the user picked).
        if (request.overlap == null && track != null && request.track != null && track.key != request.track!!.key) {
            val at = snapshot.positionAt(now)
            if (left != null && left in 120..MAX_OVERLAP_MS && at != null && at in 0..EDGE_MS &&
                snapshot.state == ExternalState.PLAYING && !request.pauseRequested) {
                request.overlap = Overlap(track.key, at + left)
            } else {
                val end = when {
                    previous == null -> ExternalEnd.SKIPPED // was paused: user picked another track
                    nearEnd -> ExternalEnd.NATURAL
                    !endKnown -> ExternalEnd.TRACK_CHANGED
                    else -> ExternalEnd.SKIPPED
                }
                if (end != ExternalEnd.SKIPPED) pauseFollowing(request, snapshot)
                return finish(request, end)
            }
        }
        request.overlap?.let { overlap ->
            if (track != null && track.key != overlap.nextKey) return finish(request, ExternalEnd.SKIPPED)
            request.cancelTimeout()
            if (snapshot.state == ExternalState.PLAYING) {
                val remaining = overlap.finishAtMs - (snapshot.positionAt(now) ?: return@let)
                if (remaining <= 0) {
                    pauseFollowing(request, snapshot)
                    return finish(request, ExternalEnd.NATURAL)
                }
                // Re-read the live session on wake. Wall time alone never
                // pauses a player, and a late callback cannot own a new song.
                request.cancelTimeout = clock.after(remaining) { request.changed() }
            }
        }
        // Same track restarting from near its end: repeat-one or the same track queued twice.
        if (request.overlap == null && snapshot.state == ExternalState.PLAYING && nearEnd &&
            snapshot.updatedAtMs > previous.updatedAtMs && (snapshot.positionMs ?: Long.MAX_VALUE) < REPEAT_WINDOW_MS) {
            pauseFollowing(request, snapshot)
            return finish(request, ExternalEnd.NATURAL)
        }
        if (request.overlap == null && track != null && request.track != null && track != request.track) {
            request.track = track
            emit(ExternalEvent.Metadata(request.id, track))
            if (active !== request) return
        }
        when (snapshot.state) {
            ExternalState.PLAYING -> {
                request.lastPlaying = snapshot
                if (request.stalled) { request.stalled = false; emit(ExternalEvent.Stalled(request.id, false)) }
                if (active === request && request.phase == Phase.PAUSED) {
                    request.phase = Phase.PLAYING
                    val cause = if (request.resumeRequested) ExternalPauseCause.REQUESTED else ExternalPauseCause.EXTERNAL
                    request.resumeRequested = false
                    emit(ExternalEvent.Resumed(request.id, cause))
                }
            }
            ExternalState.PAUSED -> {
                // Queue ran out: some players pause at the end instead of stopping.
                if (request.overlap == null && nearEnd && request.phase == Phase.PLAYING && !request.pauseRequested && atEdge(snapshot)) {
                    return finish(request, ExternalEnd.NATURAL)
                }
                request.lastPlaying = null
                if (request.stalled) { request.stalled = false; emit(ExternalEvent.Stalled(request.id, false)) }
                if (active === request && request.phase == Phase.PLAYING) {
                    request.phase = Phase.PAUSED
                    val cause = if (request.pauseRequested) ExternalPauseCause.REQUESTED else ExternalPauseCause.EXTERNAL
                    request.pauseRequested = false
                    emit(ExternalEvent.Paused(request.id, cause))
                }
            }
            ExternalState.TRANSITION -> {
                // Buffering between tracks is expected; only report a stall mid-track.
                if (request.phase == Phase.PLAYING && !nearEnd && !request.stalled) {
                    request.stalled = true
                    emit(ExternalEvent.Stalled(request.id, true))
                }
            }
            ExternalState.STOPPED, ExternalState.NONE -> finish(request, if (nearEnd) ExternalEnd.NATURAL else ExternalEnd.STOPPED)
            ExternalState.ERROR -> finish(request, ExternalEnd.FAILED)
        }
    }

    /** Paused at the very end or reset to zero: the queue ended, not a user pause a few seconds early. */
    private fun atEdge(snapshot: ExternalSnapshot): Boolean {
        val position = snapshot.positionMs ?: return false
        val duration = snapshot.track?.durationMs ?: return false
        return position <= EDGE_MS || position >= duration - EDGE_MS
    }

    private fun pauseFollowing(request: Request, snapshot: ExternalSnapshot) {
        if (snapshot.canPause && snapshot.state != ExternalState.PAUSED) command(request) { it.pause() }
    }

    private fun onGone(request: Request) = finishOrReject(request, ExternalEnd.SESSION_GONE, ExternalReason.SESSION_GONE)

    private fun finishOrReject(request: Request, end: ExternalEnd, reason: ExternalReason) {
        if (request.phase == Phase.STARTING) {
            detach(request)
            emit(ExternalEvent.Rejected(request.id, reason))
        } else finish(request, end)
    }

    private fun finish(request: Request, end: ExternalEnd) {
        val track = request.track
        detach(request)
        emit(ExternalEvent.Finished(request.id, end, track))
    }

    /** Ends a request on our side. An unconfirmed start is paused so our play never sounds late. */
    private fun end(request: Request, reason: ExternalReason, finished: ExternalEnd) {
        if (request.phase == Phase.STARTING) {
            val snapshot = runCatching { request.port.snapshot() }.getOrNull()
            if (snapshot == null || snapshot.canPause) command(request) { it.pause() }
            detach(request)
            emit(ExternalEvent.Rejected(request.id, reason))
        } else finish(request, finished)
    }

    private fun detach(request: Request) {
        request.cancelDirect()
        request.cancelTimeout()
        request.port.unobserve()
        if (active === request) active = null
    }

    private fun command(request: Request, block: (ExternalPort) -> Unit) {
        // Defence in depth: the source only hands out ports for its package, check again anyway.
        if (request.port.packageName != source.allowedPackage) return
        block(request.port)
    }

    private fun reject(requestId: Long, reason: ExternalReason): ExternalReason {
        emit(ExternalEvent.Rejected(requestId, reason))
        return reason
    }

    private fun emit(event: ExternalEvent) = listener.onEvent(event)

    private sealed interface Lookup
    private class Found(val port: ExternalPort, val snapshot: ExternalSnapshot?) : Lookup
    private class Missing(val reason: ExternalReason) : Lookup

    private fun find(): Lookup = try {
        if (!source.hasAccess()) Missing(ExternalReason.NO_ACCESS)
        else source.session()
            ?.takeIf { it.packageName == source.allowedPackage }
            ?.let { Found(it, it.snapshot()) }
            ?: Missing(ExternalReason.NO_SESSION)
    } catch (_: SecurityException) {
        Missing(ExternalReason.NO_ACCESS)
    }

    private fun checkThread() = check(clock.isMainThread()) { "ExternalPlayer must be used on the main thread" }

    companion object {
        /** Position counted as "fresh from the start". */
        const val FRESH_MS = 2_000L
        /** Within this distance from the duration, a track switch counts as a natural end. */
        const val END_SLACK_MS = 3_000L
        const val MAX_OVERLAP_MS = 12_500L
        /** A restart of the same track below this position after near-end counts as a repeat. */
        const val REPEAT_WINDOW_MS = 5_000L
        const val EDGE_MS = 1_000L

        internal fun readiness(snapshot: ExternalSnapshot?): ExternalReason? = when {
            snapshot == null -> ExternalReason.NOT_PAUSED
            !snapshot.local -> ExternalReason.REMOTE
            snapshot.state == ExternalState.PLAYING || snapshot.state == ExternalState.TRANSITION -> ExternalReason.ALREADY_PLAYING
            snapshot.state != ExternalState.PAUSED -> ExternalReason.NOT_PAUSED
            snapshot.track == null -> ExternalReason.NO_TRACK
            !snapshot.canPlay || !snapshot.canPause -> ExternalReason.NO_CONTROLS
            else -> null
        }
    }
}
