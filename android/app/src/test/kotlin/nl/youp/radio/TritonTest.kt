package nl.youp.radio

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TritonTest {
    private val titles = mutableListOf<Pair<String, Int>>()
    private val tracks = mutableListOf<BroadcastTrack>()
    private val inserted = mutableListOf<Int>()
    private val commercials = mutableListOf<Pair<Int, Long>>()
    private val triton = Triton("SKYRADIO", { text, offset, duration, start ->
        titles.add(text to offset)
        if (duration > 0) commercials.add(duration to start)
    }, { inserted.add(it) }, { tracks.add(it) })

    private val ad = """data: {"type":"onCuePoint","name":"ad","timestamp":0,
        |data: "parameters":{"stwcueCategory":"COMMERCIAL","ad_type":"break",
        |data: "cue_title":"Spot","track_artist_name":"Advertiser","cue_time_start":"1797764112880 "}}""".trimMargin()
    private val song = """data: {
        |data: "type":"onCuePoint","name":"track","timestamp":0,
        |data: "parameters":{"stwcueCategory":"MUSIC","cue_title":"Christmas Through Your Eyes",
        |data: "track_artist_name":"Gloria Estefan","cue_time_start":"1797763908393 ",
        |data: "cue_time_duration":"213263"}
        |data: }""".trimMargin()

    private fun events(vararg items: String) {
        val sse = items.joinToString("\n\n", postfix = "\n\n").replace("\n", "\r\n")
        triton.readEvents(sse.reader().buffered())
    }

    @Test fun commercialKeepsItsDurationAndOriginalTimeEvenWhenSentAsTheFirstEvent() {
        triton.audio(160_078) {}
        events(ad.replace("1797764112880 ", "1797767864745 ").replace(
            "\"Spot\"", "\"NIX18 Kerst / Rijksoverheid\",\"cue_time_duration\":\"29996\""))
        assertEquals(29_996 to 1_797_767_864_745L, commercials.single())
        assertEquals("" to 10_004, titles.single())
    }

    @Test fun streamStartSpotIsAnExactDurationSeparateFromTheScheduledAdBreak() {
        val start = """data: {"type":"onCuePoint","name":"ad","timestamp":0,
            |data: "parameters":{"ad_type":"break","cue_title":"Advertisement","cue_time_duration":"20000"}}""".trimMargin()
        events(start.replace(":0,", ":2000,"), start.replace("20000", "-5"), start.replace("20000", "999999"))
        triton.audio(166347) {}
        assertTrue(inserted.isEmpty())
        events(start, song.replace(":0,", ":20035,"))
        assertEquals(listOf(20000), inserted)
        assertTrue(titles.isEmpty())
        triton.audio(323082 - 166347) {}
        assertEquals(listOf("Gloria Estefan - Christmas Through Your Eyes" to 157), titles)
    }

    @Test fun joiningDuringAdsMarksTheEntireOpeningBurstAndWaitsForLaterAudio() {
        triton.audio(160_078) {}
        events(ad, ad.replace(":0,", ":11154,"), ad.replace(":0,", ":11520,"))
        assertEquals(listOf("" to 10_004), titles)
        triton.audio(191_843 - 160_078) {}
        assertEquals(listOf("" to 10_004, "" to 836, "" to 470), titles)
        assertTrue(tracks.isEmpty())
    }

    @Test fun musicKeepsTheFullCreditAndUtcTimesEvenWhenTheCueArrivesFirst() {
        events(song)
        triton.audio(512) {}
        assertTrue(titles.isEmpty())
        triton.audio(160_079 - 512) {}
        assertEquals(listOf("Gloria Estefan - Christmas Through Your Eyes" to 10_004), titles)
        assertEquals(BroadcastTrack("Gloria Estefan", "Christmas Through Your Eyes", "",
            1_797_763_908_393L, 1_797_764_121_656L), tracks.single())
    }

    @Test fun onlyConfirmedBreaksReachTheDetectorAndBadEventsDoNotHideTheNextSong() {
        triton.audio(16_000) {}
        events(": keepalive\n", "data: {\n", ad.replace("break", "pre"), ad.replace("COMMERCIAL", "OTHER"),
            ad.replace("\"ad\"", "\"track\""), ad.replace("onCuePoint", "other"), ad.replace(":0,", ":-1,"),
            song.replace("1797763908393 ", "invalid"), song)
        assertEquals(listOf("Gloria Estefan - Christmas Through Your Eyes" to 1_000), titles)
        assertEquals(1, tracks.size)
        triton.close()
        events(ad)
        assertEquals(1, titles.size)
    }

    @Test fun sidebandUsesOnlyTheRedirectedSecureHostAndItsOwnSession() {
        val url = URL("https://21633.live.streamtheworld.com:443/SKYRADIO.mp3?ignored=true")
        assertEquals("https://21633.live.streamtheworld.com/SKYRADIO_SBM?sbmid=${triton.session}",
            triton.endpoint(url))
        val ten = Triton("RADIO10", { _, _, _, _ -> }, {}, {})
        assertNotEquals(triton.session, ten.session)
        assertEquals("https://21633.live.streamtheworld.com/RADIO10_SBM?sbmid=${ten.session}", ten.endpoint(url))
        assertNull(triton.endpoint(URL("http://21633.live.streamtheworld.com/SKYRADIO.mp3")))
        assertNull(triton.endpoint(URL("https://21633.live.streamtheworld.com.example.org/SKYRADIO.mp3")))
        assertNull(triton.endpoint(URL("https://21633.live.streamtheworld.com:8080/SKYRADIO.mp3")))
    }
}
