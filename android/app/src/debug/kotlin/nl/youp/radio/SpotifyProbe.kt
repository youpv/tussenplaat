package nl.youp.radio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArrayList

/** Only for an explicitly requested device test. No track names or account data are logged. */
internal class SpotifyProbe(context: Context) : ExternalObserver {
    private val session = requireNotNull(ExternalSpotifySource(context).session())
    private val first = requireNotNull(session.snapshot())
    private val origin = SystemClock.elapsedRealtime()
    private val main = Handler(Looper.getMainLooper())
    private val observations = CopyOnWriteArrayList<String>()
    private var key = requireNotNull(first.track).key
    @Volatile var duration = requireNotNull(first.track?.durationMs)
        private set
    private var armed = false
    private var guardScheduled = false
    @Volatile var safetyPause = false
        private set
    @Volatile var userSeekAt = 0L
        private set
    @Volatile var pausedAfterEnd = 0L
        private set
    @Volatile var startedAt = 0L
        private set

    init {
        check(first.state == ExternalState.PAUSED && first.local && first.canSeek && duration > 20_000)
        session.observe(this)
        changed()
    }

    override fun gone() { observations += "Session gone" }

    override fun changed() {
        val now = SystemClock.elapsedRealtime()
        val state = session.snapshot() ?: return
        val current = state.track?.key == key
        val at = state.positionAt(now)
        observations += "${now-origin}ms ${if (current) "original" else "new"} ${state.state} ${state.positionMs}/${state.track?.durationMs} at=$at last=${state.updatedAtMs-origin} pause=${state.canPause}"
        if (!armed && state.state == ExternalState.PLAYING && state.local && state.track != null &&
            state.track.durationMs != null && state.track.durationMs > 20_000 && state.canSeek) {
            key = state.track.key
            duration = state.track.durationMs
            if (startedAt == 0L) startedAt = now
        }
        if (!armed) return
        if (state.state == ExternalState.PAUSED && current && at != null &&
            duration - at in 2_500L..3_500L && pausedAfterEnd == 0L) pausedAfterEnd = now
        if (!current && state.state == ExternalState.PLAYING && !guardScheduled) {
            guardScheduled = true
            main.postDelayed({
                val next = session.snapshot()
                if (armed && next?.local == true && next.track?.key != key && next.state == ExternalState.PLAYING) {
                    safetyPause = true
                    session.pause()
                }
            }, maxOf(550L, userSeekAt + 16_200 - now))
        }
    }

    fun seekToLastSeconds() {
        val state = requireNotNull(session.snapshot())
        check(state.state == ExternalState.PLAYING && state.local && state.track?.key == key && state.canSeek)
        armed = true
        userSeekAt = SystemClock.elapsedRealtime()
        session.seekTo(duration - 15_000)
    }

    fun done(report: StringBuilder) {
        armed = false
        main.removeCallbacksAndMessages(null)
        session.unobserve()
        observations.distinctBy { it.substringBefore("ms ").toLongOrNull()?.div(80) to it.substringAfter("ms ").substringBefore("/") .substringBeforeLast(" ") }.forEach { report.appendLine(it) }
        report.appendLine("Safety pause $safetyPause, paused ${if (pausedAfterEnd == 0L) "unconfirmed" else (pausedAfterEnd-userSeekAt)} ms after seek")
    }
}
