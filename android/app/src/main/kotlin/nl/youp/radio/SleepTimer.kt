package nl.youp.radio

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Owned by RadioPlayer. Its playback wake lock keeps the main looper running with the screen off. */
internal class SleepTimer(
    private val volume: (Float) -> Unit,
    private val expire: () -> Unit,
) : Runnable {
    private val handler = Handler(Looper.getMainLooper())
    private var minutes = OFF
    private var deadline = 0L
    private var song: NowPlaying? = null

    fun writeTo(extras: Bundle) {
        extras.putLong(DEADLINE, deadline)
        extras.putInt(MINUTES, minutes)
    }

    fun set(value: Int, current: NowPlaying): Boolean {
        if (value !in AFTER_TRACK..MAX_MINUTES) return false
        clear()
        minutes = value
        if (value != OFF) {
            val delay = if (value == AFTER_TRACK) {
                song = current
                // Local tracks have a sample position. Broadcast and Spotify titles can arrive late.
                val left = current.total - current.elapsed
                if (current.filler && !current.spotify && left > 0) minOf(left.toLong(), TRACK_LIMIT)
                else TRACK_LIMIT
            } else value * 60_000L
            deadline = SystemClock.elapsedRealtime() + delay
        }
        run()
        return true
    }

    fun observe(current: NowPlaying) {
        val previous = song ?: return
        if (current.buffering) return
        if (previous.buffering || previous.title.isBlank()) {
            song = current
            return
        }
        val sourceChanged = previous.filler != current.filler || previous.spotify != current.spotify
        val titleChanged = current.title.isNotBlank() && !previous.title.equals(current.title, ignoreCase = true)
        if (sourceChanged || titleChanged) finish()
    }

    // Recheck on resume as well: elapsedRealtime includes deep sleep while audio focus was lost.
    override fun run() {
        handler.removeCallbacks(this)
        if (minutes == OFF) {
            volume(1f)
            return
        }
        val left = deadline - SystemClock.elapsedRealtime()
        if (left <= 0) return finish()
        volume(minOf(1f, left.toFloat() / FADE_MS))
        handler.postDelayed(this, if (left > FADE_MS) left - FADE_MS else minOf(left, 50L))
    }

    private fun finish() {
        clear()
        expire()
        volume(1f)
    }

    fun clear() {
        handler.removeCallbacks(this)
        deadline = 0
        song = null
        minutes = OFF
    }

    companion object {
        const val MINUTES = "sleepMinutes"
        const val DEADLINE = "sleepDeadline"
        const val OFF = 0
        const val AFTER_TRACK = -1
        const val MAX_MINUTES = 720
        const val TRACK_LIMIT_MINUTES = 15
        private const val TRACK_LIMIT = TRACK_LIMIT_MINUTES * 60_000L
        private const val FADE_MS = 5_000L
    }
}
