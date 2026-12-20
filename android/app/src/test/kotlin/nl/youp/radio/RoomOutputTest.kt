package nl.youp.radio

import android.os.Bundle
import android.os.Looper
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.ListenableFuture
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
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

    @Test fun noAutomaticDiscoveryOrPlaybackAndNoUnconfirmedTarget() {
        var count = 0
        var pin = "AA:BB"
        val output = RoomOutput(RuntimeEnvironment.getApplication(), {}, { fail(it) },
            search = { count++; listOf(cast) }, identify = { pin })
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
            assertTrue(output.select(id, pin))
            assertNull(output.link)
            val extras = Bundle().also(output::writeTo)
            assertEquals("Woonkamer", extras.getString(RoomOutput.NAME))
            assertFalse(extras.getBoolean(RoomOutput.READY))
            assertFalse(extras.containsKey("fingerprint"))
            output.disconnect()
            assertFalse(output.active)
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
}
