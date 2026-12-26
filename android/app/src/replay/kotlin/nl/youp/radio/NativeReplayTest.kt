package nl.youp.radio

import android.os.Looper
import org.robolectric.Shadows.shadowOf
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
    @Test fun skyRadioOpeningSpotIsReplacedFromTheFirstSampleOnlyWhenEnabled() {
        for (ads in listOf(true, false)) {
            val radio = NativeRadio("sky")
            try {
                val track = File("../../assets/music/impactmoderato.mp3")
                assertTrue(radio.register(track.absolutePath, "Test", "Lokale muziek", "pop", 1999, 100f, .5f, false))
                radio.configure(12, ads, false, false)
                radio.connect(0)
                val events = Triton("SKYRADIO", radio::streamTitle, radio::preRoll) {
                    radio.metadata(it.artist, it.title, "", it.startMs, it.endMs)
                }
                val pcm = ShortArray(1920)
                var heardReplacement = false
                var played = 0
                File("../../captures/stations/sky-start/sky-00.mp3").inputStream().buffered().use { audio ->
                    val packet = ByteArray(320)
                    var offset = 0
                    while (true) {
                        val count = audio.read(packet)
                        if (count < 0) break
                        events.audio(count) { radio.feed(packet, count) }
                        if (166347 in offset until offset + count)
                            events.readEvents(("""data: {"type":"onCuePoint","name":"ad","timestamp":0,
                                |data: "parameters":{"ad_type":"break","cue_title":"Advertisement","cue_time_duration":"20000"}}"""
                                .trimMargin() + "\n\n").reader().buffered())
                        if (323082 in offset until offset + count)
                            events.readEvents(("""data: {"type":"onCuePoint","name":"track","timestamp":20035,
                                |data: "parameters":{"stwcueCategory":"MUSIC","track_artist_name":"Ariana Grande",
                                |data: "cue_title":"Santa Tell Me","cue_time_start":"1797765554661 ","cue_time_duration":"202158"}}"""
                                .trimMargin() + "\n\n").reader().buffered())
                        offset += count
                        val n = radio.render(pcm)
                        if (n > 0) {
                            if (played == 0) assertEquals(ads, radio.snapshot().filler)
                            played += n
                            heardReplacement = heardReplacement || radio.snapshot().filler
                        }
                    }
                }
                assertTrue(played > 0)
                assertEquals(ads, heardReplacement)
                repeat(4100) { radio.render(pcm) }
                assertFalse(radio.snapshot().filler)
                assertEquals("Santa Tell Me", radio.snapshot().title)
                println("Sky Radio start ads=$ads first replacement=$heardReplacement returned to Santa Tell Me")
            } finally { radio.close() }
        }
    }

    @Test fun skyKeepsTheNewsOnJoinAndCoversJustTheFollowingSponsor() {
        val radio = NativeRadio("sky")
        try {
            radio.configure(12, true, false, false)
            radio.connect(0)
            radio.useExternal(true)
            val events = Triton("SKYRADIO", radio::streamTitle, radio::preRoll) {}
            fun cue(at: Int, duration: Int, age: Long) {
                val started = System.currentTimeMillis() - age
                events.readEvents(("""data: {"type":"onCuePoint","name":"ad","timestamp":$at,
                    |data: "parameters":{"ad_type":"break","stwcueCategory":"COMMERCIAL",
                    |data: "cue_time_start":"$started ","cue_time_duration":"$duration"}}"""
                    .trimMargin() + "\n\n").reader().buffered())
            }
            val pcm = ShortArray(1920)
            var played = 0
            var request = 0
            var finish = -1
            File("../../captures/stations/sky-1300-b/sky-00.mp3").inputStream().buffered().use { audio ->
                val packet = ByteArray(320)
                for (offset in 0 until 95 * 16_000 step packet.size) {
                    check(audio.read(packet) == packet.size)
                    events.audio(packet.size) { radio.feed(packet, packet.size) }
                    // Replay both cue offsets and ages, even on a different day.
                    if (160078 in offset until offset + packet.size) cue(0, 29_996, 127_822)
                    if (767373 in offset until offset + packet.size) cue(47_673, 5_751, 5_649)
                    if (finish >= 0) {
                        if (played == finish) {
                            radio.externalEnded(request)
                            finish = -1
                        } else radio.externalRemaining(request, finish - played)
                    }
                    played += radio.render(pcm) / 48
                    if (finish == -1 && radio.externalRequest() != 0) {
                        assertEquals(0, request)
                        assertTrue("Unexpected skip at $played ms", played in 46_650..46_820)
                        request = radio.externalRequest()
                        assertTrue(radio.externalStarted(request))
                        finish = played + 15_000
                    }
                }
            }
            assertTrue(request > 0)
            val returned = radio.lastReturnFrame() / 48
            assertTrue("Rejoined at $returned ms", returned in 53_424L..53_620L)
            assertFalse(radio.snapshot().filler)
        } finally { radio.close() }
    }

    @Test fun spotifyStopsWhenTheSpotTheListenerTunedInToIsOver() = coverSkyOpeningAd("over")
    @Test fun castNowWhileSpotifyCoversSkyOpeningAd() = coverSkyOpeningAd("now")
    @Test fun castAfterTheSpotifySongThatCoversSkyOpeningAd() = coverSkyOpeningAd("later")

    private fun coverSkyOpeningAd(ending: String) {
        run {
            val radio = NativeRadio("sky")
            val focus = mutableListOf<Boolean>()
            val song = ExternalTrack("id", "Op de telefoon", "Test", null, 183_000)
            val commands = mutableListOf<String>()
            lateinit var listener: ExternalListener
            val handoff = MusicHandoff(radio, { focus.add(it) }, { fail("Unexpected pause") }) { sink ->
                listener = sink
                object : ExternalPlayer {
                    override fun status() = ExternalStatus(null, song, null)
                    override fun start(requestId: Long): ExternalReason? {
                        commands += "play"
                        sink.onEvent(ExternalEvent.Started(requestId, song, true))
                        return null
                    }
                    override fun next(requestId: Long) = false
                    override fun resume(requestId: Long) = false
                    override fun pause(requestId: Long): Boolean {
                        commands += "pause"
                        return true
                    }
                    override fun finish(requestId: Long) {
                        commands += "finish"
                        sink.onEvent(ExternalEvent.Finished(requestId, ExternalEnd.CALLER, song))
                    }
                    override fun remainingMs(requestId: Long) = 180_000L
                    override fun release() {}
                }
            }
            try {
                val path = File("../../assets/music/impactmoderato.mp3").absolutePath
                assertTrue(radio.register(path, "Test", "Op de speaker", "pop", 1999, 100f, .5f, false))
                radio.configure(12, true, false, false)
                radio.connect(0)
                handoff.configure(true)
                handoff.play()
                radio.preRoll(20_000)
                val pcm = ShortArray(1920)
                File("../../captures/stations/sky-start/sky-00.mp3").inputStream().use {
                    val packet = ByteArray(4096)
                    repeat(64) { _ -> radio.feed(packet, it.read(packet)) }
                    if (ending == "over") {
                        val main = shadowOf(Looper.getMainLooper())
                        repeat(50) { assertEquals(960, radio.render(pcm)) }
                        main.idle()
                        assertTrue(handoff.describe(radio.snapshot()).spotify)
                        // The opening spot lasts 20 s. Twelve more are needed to look ahead.
                        repeat(71) { _ ->
                            radio.feed(packet, it.read(packet))
                            repeat(12) { assertEquals(960, radio.render(pcm)) }
                            main.idleFor(java.time.Duration.ofMillis(200))
                        }
                        assertEquals(listOf("play", "pause", "finish"), commands)
                        assertEquals(listOf(true, false), focus)
                        val view = handoff.describe(radio.snapshot())
                        assertFalse(view.filler)
                        assertTrue("${view.delay} ms", view.delay < 3_000 && pcm.any { it != 0.toShort() })
                        assertTrue(radio.lastReturnFrame() / 48 in 20_000L..20_200L)
                        return
                    }
                }
                repeat(50) { assertEquals(960, radio.render(pcm)) }
                val id = radio.externalRequest().toLong()
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue(handoff.describe(radio.snapshot()).spotify)
                handoff.configure(false) // The speaker is selected. No more Spotify starts.
                assertTrue(handoff.busy)
                assertEquals(listOf("play"), commands)
                if (ending == "now") {
                    handoff.stop()
                    assertEquals(listOf("play","pause","finish"), commands)
                } else {
                    listener.onEvent(ExternalEvent.Finished(id, ExternalEnd.TAIL, song))
                    assertEquals(listOf("play"), commands)
                }
                assertFalse(handoff.busy)
                assertEquals(listOf(true,false), focus)
                repeat(75) { assertEquals(960, radio.render(pcm)) }
                assertTrue(pcm.any { it != 0.toShort() })
                assertEquals("Op de speaker", radio.snapshot().title)
                assertEquals(0, radio.externalRequest())
            } finally { handoff.close(); radio.close() }
        }
    }

    @Test fun folderTakesPriorityAndDetachingDoesNotCutOffThePlayingFile() {
        val radio = NativeRadio("npo2")
        try {
            val file = File("../../assets/music/impactmoderato.mp3")
            val local = file.absolutePath
            val (frames, bpm, energy, gain) = requireNotNull(NativeRadio.measure(local, "", "Zonder tags", "", 0))
            assertNull(NativeRadio.measure(local, "Test", "Hardcore", "Happy Hardcore", 0))
            assertTrue(radio.register(local, "Test", "Standaard", "pop", 1999, 100f, .5f, false))
            radio.folder(arrayOf(FolderTrack(local, "", "Zonder tags", "", 0,
                frames.toLong(), bpm.toFloat(), energy.toFloat(), gain.toFloat())))
            radio.configure(12, true, false, false)
            radio.connect(0)
            val pcm = ShortArray(1920)
            file.inputStream().buffered().use { audio ->
                val packet = ByteArray(4096)
                repeat(85) {
                    val count = audio.read(packet)
                    radio.feed(packet, count)
                }
                assertEquals(960, radio.render(pcm))
                radio.skip()
                repeat(75) { assertEquals(960, radio.render(pcm)) }
                assertEquals("Zonder tags", radio.snapshot().title)
                radio.folder(emptyArray())
                repeat(50) { assertEquals(960, radio.render(pcm)) }
                assertTrue(radio.snapshot().filler)
                assertEquals("Zonder tags", radio.snapshot().title)
                assertTrue(pcm.any { it != 0.toShort() })
            }
        } finally { radio.close() }
    }

    @Test fun skipArtistsInSpotifyQueueAndDiscovery() {
        val radio = NativeRadio("npo2")
        try {
            val prefs = RuntimeEnvironment.getApplication().settings
            val artists = listOf("Ella Langley", "Taylor Swift", "Alex Warren")
            prefs.saveArtists(artists + "Ed Sheeran")
            prefs.edit().putBoolean(SKIP_BANDS_IL, true).apply()
            radio.skippedSongs(prefs)
            val selection = SpotifySelection(false, rank = radio::rank)
            val duet = SpotifyChoice("spotify:track:" + "a".repeat(22), "Ed Sheeran & Elton John", "Merry Christmas", 200000)
            val guest = SpotifyChoice("spotify:track:" + "b".repeat(22), "Riley Green", "Duet (feat. Ella Langley)", 180000)
            val cover = SpotifyChoice("spotify:track:" + "c".repeat(22), "Another Artist", duet.title, 210000)
            val more = listOf("Taylor Swift", "Alex Warren", "Temper City", "Lola Marsh")
            assertTrue(radio.rank(more.map { cover.copy(artist = it) }.toTypedArray()).isEmpty())
            prefs.edit().putBoolean(SKIP_BANDS_IL, false).apply()
            radio.skippedSongs(prefs)
            assertEquals(2, radio.rank(more.map { cover.copy(artist = it) }.toTypedArray()).size)
            val queue = listOf(duet.copy(queueId = 1), guest.copy(queueId = 2))
            assertNull(selection.choose(null, queue))
            selection.addResults(listOf(duet.copy(artist = "Elton John"), guest.copy(title = "Duet")))
            assertNull(selection.choose(null, queue + selection.discover()))
            selection.addResults(listOf(duet, guest, cover))
            assertEquals(cover, selection.choose(null, queue + selection.discover()))
            assertEquals(1, selection.suggestions("", "").getInt("count"))
            prefs.saveArtists(artists)
            radio.skippedSongs(prefs)
            assertEquals(duet.copy(queueId = 1), selection.choose(null, queue))
            assertEquals(2, selection.suggestions("", "").getInt("count"))
        } finally {
            radio.close()
        }
    }

    @Test fun campaignWithAnEmptyQueueAndTheRealRecordingCatalogue() {
        val radio = NativeRadio("npo2")
        try {
            val selection = SpotifySelection(false, rank = radio::rank)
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
                radio.avoid(arrayOf(choice.artist,choice.title), emptyArray())
                assertTrue(radio.rank(arrayOf(choice)).isEmpty())
            }
        } finally {
            radio.close()
        }
    }
}
