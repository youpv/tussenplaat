package nl.youp.radio

import java.io.DataInputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Optional real audio replay on a Linux JVM. Only the Spotify playback
 * clock is simulated. Android's Kotlin model, JNI and C++ engine run here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NativeReplayTest {
    @Test fun campaignWithAnEmptyQueueAndTheRealRecordingCatalogue() {
        val radio = NativeRadio("npo2")
        try {
            val selection = SpotifySelection(false, radio::rank)
            val history = javaClass.getResourceAsStream("/npo2-airplay.json")!!.bufferedReader().use { npoTracks(it.readText()) }
            selection.onAir(history)
            assertEquals(16, selection.ranked(null, selection.discover()).size)
            selection.load(RuntimeEnvironment.getApplication().assets.open("spotify.tsv").reader())
            val choices = selection.discover()
            assertTrue(choices.all { it.queueId == -1L })

            radio.configure(12, ads = true, news = false, talk = false)
            radio.connect(0)
            radio.useExternal(true)
            val source = File("../../captures/replay/npo2.mp3")
            DataInputStream(source.inputStream().buffered()).use { input ->
                input.skipNBytes(9624L * 24_000)
                val packet = ByteArray(480)
                val pcm = ShortArray(1920)
                fun step(): Int {
                    input.readFully(packet)
                    radio.feed(packet, packet.size)
                    return radio.render(pcm)
                }
                var played = 0
                while (radio.externalRequest() == 0) {
                    played += step()/48
                    check(played < 48_000)
                }
                val request = radio.externalRequest()
                assertTrue(played in 46_500..46_850)
                assertEquals("Reclame overslaan",radio.snapshot().status)
                val target = radio.targetMs()
                val choice = requireNotNull(selection.choose(null,choices))
                val duration = choice.durationMs - ExternalPlayer.SPOTIFY_TAIL_MS.toInt()
                assertTrue(kotlin.math.abs(duration - target) < 20_000)
                assertTrue(radio.externalStarted(request))
                var quiet = 0
                for (elapsed in 0 until duration step 20) {
                    radio.externalRemaining(request,duration - elapsed)
                    assertEquals(960,step())
                    if (elapsed >= 800 && duration-elapsed > 1_500) {
                        assertTrue(pcm.all { it == 0.toShort() })
                        quiet += 20
                    }
                }
                radio.externalEnded(request)
                repeat(100) { assertEquals(960,step()) }
                val returned = radio.lastReturnFrame()/48
                println("NPO replay start=$played target=$target song=${choice.title} duration=$duration quiet=$quiet radio=$returned")
                assertTrue(quiet > 180_000)
                assertTrue(returned in 256_687L..256_830L)
                assertTrue(pcm.any { it != 0.toShort() })
                assertFalse(radio.snapshot().filler)
                radio.avoid(arrayOf(choice.artist,choice.title))
                assertTrue(radio.rank(arrayOf(choice)).isEmpty())
            }
        } finally {
            radio.close()
        }
    }
}
