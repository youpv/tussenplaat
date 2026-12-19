package nl.youp.radio

import android.media.AudioAttributes
import android.media.AudioManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FocusTest {
    @Test fun notificationDoesNotPauseButCallStillDoes() {
        var playing = true
        var waitingForFocus = false
        var quiet = false
        var interruptions = 0
        val focus = playbackFocus(
            duck = { quiet = it },
            pause = { playing = false; waitingForFocus = true; ++interruptions },
            resume = { if (waitingForFocus) playing = true; waitingForFocus = false },
            stop = { playing = false; waitingForFocus = false }
        )
        assertFalse(focus.willPauseWhenDucked())
        assertEquals(AudioAttributes.USAGE_MEDIA, focus.audioAttributes.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_MUSIC, focus.audioAttributes.contentType)
        val manager = RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java)
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.requestAudioFocus(focus))
        val listener = requireNotNull(shadowOf(manager).lastAudioFocusRequest.listener)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertTrue(playing && quiet)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(playing && !quiet)
        assertEquals(0, interruptions)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(playing)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(playing)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse(playing)
        manager.abandonAudioFocusRequest(focus)
    }
}
