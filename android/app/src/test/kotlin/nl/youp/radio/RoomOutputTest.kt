package nl.youp.radio

import android.os.Bundle
import android.os.Looper
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.ListenableFuture
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomOutputTest {
    private val loop = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)) as Inet4Address
    private val cast = RoomTarget.Cast(loop, loop, "Woonkamer", 8009, "cast-123321")

    private fun answer(command: ListenableFuture<SessionResult>): Bundle {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!command.isDone && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.yield()
        }
        val result = command.get(1, TimeUnit.MILLISECONDS)
        assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
        return result.extras
    }

    @Test fun volumeReadsFirstCoalescesChangesAndStopsWhenLeavingTheRoom() {
        val writes = mutableListOf<RoomLevel>()
        val remote = object : RoomVolume {
            override fun readLevel() = RoomLevel(32)
            override fun setLevel(level: RoomLevel) { writes += level }
        }
        val controller = RoomVolumeControl({ it.run() }) {}
        val main = shadowOf(Looper.getMainLooper())
        controller.attach(remote)
        main.idle()
        assertEquals(RoomLevel(32), controller.level)
        assertTrue(writes.isEmpty())
        controller.set(RoomLevel(33))
        controller.set(RoomLevel(37))
        main.idleFor(100, TimeUnit.MILLISECONDS)
        assertEquals(listOf(RoomLevel(37)), writes)
        controller.set(RoomLevel(47))
        controller.detach()
        main.idleFor(4, TimeUnit.SECONDS)
        assertNull(controller.level)
        assertEquals(listOf(RoomLevel(37)), writes)
    }

    private class Speaker(var playsAt: RoomLevel?) : RoomVolume {
        var offline = false
        var fixed = false
        override fun readLevel() = if (offline) throw java.io.IOException() else playsAt
        override fun setLevel(level: RoomLevel) {
            if (offline || fixed) throw java.io.IOException()
            playsAt = level
        }
    }

    @Test fun aLostAnswerNeverTurnsTheMusicDown() {
        val speaker = Speaker(RoomLevel(30))
        val controller = RoomVolumeControl({ it.run() }) {}
        val main = shadowOf(Looper.getMainLooper())
        controller.attach(speaker)
        main.idle()
        speaker.offline = true
        main.idleFor(1, TimeUnit.MINUTES)
        assertEquals("30% of a speaker at 30%", 1f, controller.gain)
        assertEquals(RoomLevel(30), controller.level)
        // Pressing a key at that moment doesn't change that either.
        controller.set(RoomLevel(34))
        main.idleFor(10, TimeUnit.SECONDS)
        assertEquals(1f, controller.gain)
        speaker.offline = false
        main.idleFor(10, TimeUnit.SECONDS)
        assertFalse(controller.digital)
        assertEquals(RoomLevel(34), speaker.playsAt)
        assertEquals(RoomLevel(34), controller.level)
        // The same after a pause, with the first question unanswered.
        controller.detach()
        speaker.offline = true
        controller.attach(speaker)
        main.idleFor(1, TimeUnit.MINUTES)
        speaker.offline = false
        main.idleFor(10, TimeUnit.SECONDS)
        assertTrue(!controller.digital && controller.gain == 1f && controller.level == RoomLevel(34))
    }

    @Test fun onlyAFixedOutputIsAttenuatedInTheStream() {
        val main = shadowOf(Looper.getMainLooper())
        // It says nothing about its level.
        val silent = RoomVolumeControl({ it.run() }) {}
        silent.attach(Speaker(null))
        main.idle()
        assertTrue(silent.digital && silent.gain == 1f)
        silent.set(RoomLevel(50))
        assertEquals(.5f, silent.gain)
        // It tells its level and refuses another. Count from what it plays at.
        val fixed = Speaker(RoomLevel(40)).apply { this.fixed = true }
        val controller = RoomVolumeControl({ it.run() }) {}
        controller.attach(fixed)
        main.idle()
        controller.set(RoomLevel(30))
        main.idleFor(10, TimeUnit.SECONDS)
        assertTrue(controller.digital)
        assertEquals(RoomLevel(30), controller.level)
        assertEquals(.75f, controller.gain)
        controller.detach(reset = true)
        assertEquals(1f, controller.gain)
    }

    @Test fun aSlowDeviceCannotDelayOrEraseExistingResults() {
        val next = CountDownLatch(1)
        val group = RoomTarget.Cast(loop, loop, "Groep", 32001, "cast-225511")
        val output = RoomOutput(RuntimeEnvironment.getApplication(), {}, { fail(it) }, search = { found ->
            found(cast)
            next.await()
            found(cast)
            found(group)
            R.string.room_upnp_failed
        })
        try {
            val first = answer(output.scan())
            val id = first.getStringArrayList("ids")!!.single()
            assertTrue(first.getBoolean("scanning"))
            val more = output.more(1)
            assertFalse(more.isDone)
            next.countDown()
            val both = answer(more)
            assertEquals(2, both.getStringArrayList("ids")!!.size)
            assertEquals(id, both.getStringArrayList("ids")!!.first())
            val end = answer(output.more(2))
            assertFalse(end.getBoolean("scanning"))
            assertEquals(R.string.room_upnp_failed, end.getInt("issue"))
            assertEquals(both.getStringArrayList("ids"), end.getStringArrayList("ids"))
            assertFalse(output.active)
        } finally { output.release() }
    }

    @Test fun cancelSettlesAWaitingPickerAndIgnoresLateCallbacks() {
        val hold = CountDownLatch(1)
        val output = RoomOutput(RuntimeEnvironment.getApplication(), {}, { fail(it) }, search = { found ->
            found(cast)
            try { hold.await() } finally { found(RoomTarget.Cast(loop, loop, "Late", 8008, "late-2222")) }
            0
        })
        try {
            assertEquals(1, answer(output.scan()).getStringArrayList("ids")!!.size)
            val more = output.more(1)
            output.cancelSearch()
            assertFalse(answer(more).getBoolean("scanning"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, answer(output.more(1)).getStringArrayList("ids")!!.size)
            assertFalse(output.active)
        } finally { output.release() }
    }

    @Test fun noAutomaticDiscoveryOrPlaybackAndNoUnconfirmedTarget() {
        var count = 0
        var pin = "AA:BB"
        val output = RoomOutput(RuntimeEnvironment.getApplication(), {}, { fail(it) },
            search = { found -> count++; found(cast); 0 }, identify = { pin })
        try {
            fun scan() = answer(output.scan()).getStringArrayList("ids")!!.single()
            assertFalse(output.active)
            assertEquals(0, count)
            val id = scan()
            assertFalse(output.select("http://127.0.0.1/", null))
            assertFalse(output.select(id, pin))
            val check = answer(output.check(id))
            assertEquals(pin, check.getString("fingerprint"))
            assertFalse(check.getBoolean("known"))
            assertFalse(output.select(id, "FA:KE"))
            assertTrue(output.select(id, pin, afterSong = true))
            assertNull(output.link)
            val extras = Bundle().also(output::writeTo)
            assertEquals("Woonkamer", extras.getString(RoomOutput.NAME))
            assertFalse(extras.getBoolean(RoomOutput.READY))
            assertTrue(extras.getBoolean(RoomOutput.AFTER_SONG))
            assertFalse(extras.containsKey("fingerprint"))
            output.disconnect()
            assertFalse(output.active)
            assertFalse(output.waitingForSpotify)
            val again = scan()
            assertNotEquals(id, again)
            assertFalse(output.select(id, pin))
            assertTrue(answer(output.check(again)).getBoolean("known"))
            pin = "AA:CC"
            val changed = answer(output.check(again))
            assertTrue(changed.getBoolean("changed"))
            assertFalse(changed.getBoolean("known"))
            assertFalse(output.select(again, "AA:BB"))
        } finally { output.release() }
    }

    @Test fun aSpeakerIsForgottenWhenNothingPlaysThere() {
        val pin = "AA:BB"
        var home = true
        val output = RoomOutput(RuntimeEnvironment.getApplication(), {}, { fail(it) },
            search = { found -> found(cast); 0 }, identify = { pin }, onNetwork = { home })
        val main = shadowOf(Looper.getMainLooper())
        fun choose(afterSong: Boolean = false) {
            val id = answer(output.scan()).getStringArrayList("ids")!!.single()
            answer(output.check(id))
            assertTrue(output.select(id, pin, afterSong))
        }
        try {
            choose()
            output.leaveSilent()
            assertTrue("a short pause keeps the speaker", output.active)
            main.idleFor(4, TimeUnit.MINUTES)
            assertTrue(output.active)
            main.idleFor(61, TimeUnit.SECONDS)
            assertFalse(output.active)

            choose()
            home = false
            output.leaveSilent()
            assertFalse("away from its network", output.active)
            home = true

            choose()
            output.leaveSilent(now = true)
            assertFalse("the app was closed, or the car took over", output.active)

            choose(afterSong = true)
            main.idleFor(6, TimeUnit.MINUTES)
            assertTrue("still waiting for the Spotify song", output.active)
        } finally { output.release() }
    }
}
