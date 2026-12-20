package nl.youp.radio

import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SleepTimerTest {
    private val radio = NowPlaying(title = "Starman", artist = "David Bowie", buffering = false)
    private var gain = 1f
    private var pauses = 0
    private val timer = SleepTimer({ gain = it }, { pauses++ })

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun deadline() = Bundle().also(timer::writeTo).getLong(SleepTimer.DEADLINE)

    @Test fun fadeEndsAtTheDeadlineAndOnlyPausesOnce() {
        assertTrue(timer.set(1, radio))
        timer.observe(radio.copy(title = "Heroes"))
        advance(55_000)
        assertEquals(1f, gain, 0f)
        advance(2_500)
        assertEquals(0.5f, gain, 0.01f)
        advance(2_499)
        assertEquals(0, pauses)
        advance(1)
        assertEquals(1, pauses)
        assertEquals(1f, gain, 0f)
        assertEquals(0L, deadline())
        advance(60_000)
        assertEquals(1, pauses)
    }

    @Test fun replacingAndCancellingDuringFadeRestoreVolumeAndRemoveOldCallbacks() {
        timer.set(1, radio)
        advance(58_000)
        assertTrue(gain < 1f)
        timer.set(2, radio)
        assertEquals(1f, gain, 0f)
        advance(118_000)
        assertTrue(gain < 1f)
        timer.set(SleepTimer.OFF, radio)
        assertEquals(1f, gain, 0f)
        advance(60_000)
        assertEquals(0, pauses)
    }

    @Test fun invalidInputLeavesTheCurrentTimerAlone() {
        val now = SystemClock.elapsedRealtime()
        assertTrue(timer.set(720, radio))
        for (invalid in listOf(-2, Int.MIN_VALUE, 721, Int.MAX_VALUE)) {
            assertFalse(timer.set(invalid, radio))
            assertEquals(now + 720 * 60_000L, deadline())
        }
        timer.clear()
    }

    @Test fun aNewTitleEndsTheTimerEarlyButMissingMetadataAndCoverUpdatesDoNot() {
        timer.set(SleepTimer.AFTER_TRACK, NowPlaying())
        timer.observe(radio)
        timer.observe(radio.copy(artwork = "cover"))
        timer.observe(radio.copy(title = ""))
        timer.observe(radio.copy(title = "STARMAN"))
        assertEquals(0, pauses)
        timer.observe(radio.copy(title = "Heroes"))
        assertEquals(1, pauses)
        advance(15 * 60_000L)
        assertEquals(1, pauses)
    }

    @Test fun missingTitlesStillHaveAStrictFifteenMinuteLimit() {
        timer.set(SleepTimer.AFTER_TRACK, NowPlaying())
        advance(15 * 60_000L - 1)
        assertEquals(0, pauses)
        advance(1)
        assertEquals(1, pauses)
    }

    @Test fun locallyKnownEndFadesAndReturningFromSpotifyAlsoEndsTheTimer() {
        timer.set(SleepTimer.AFTER_TRACK, radio.copy(filler = true, elapsed = 174_000, total = 180_000))
        advance(4_000)
        assertTrue(gain < 1f)
        advance(2_000)
        assertEquals(1, pauses)
        timer.set(SleepTimer.AFTER_TRACK, radio.copy(filler = true, spotify = true))
        timer.observe(radio)
        assertEquals(2, pauses)
    }
}
