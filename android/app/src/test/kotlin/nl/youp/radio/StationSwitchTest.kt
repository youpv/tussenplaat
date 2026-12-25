package nl.youp.radio

import android.view.KeyEvent
import android.widget.LinearLayout
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StationSwitchTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun forgetStation() {
        context.settings.edit().clear().commit()
    }

    @Test fun carButtonsKeepSkipAndLiveAndNameTheSpotifySkip() {
        val radio = mediaButtons(spotify = false)
        val spotify = mediaButtons(spotify = true)
        assertEquals(listOf(skipCommand, liveCommand), radio.map { it.sessionCommand })
        assertEquals(listOf(skipCommand, liveCommand), spotify.map { it.sessionCommand })
        assertEquals("Naar muziek", radio[0].displayName.toString())
        assertEquals("Naar Spotify", mediaButtons(false, true)[0].displayName.toString())
        assertEquals("Volgend nummer", spotify[0].displayName.toString())
        assertEquals("Naar live", spotify[1].displayName.toString())
        assertEquals(CommandButton.SLOT_FORWARD, spotify[0].slots.get(0))
        assertEquals(CommandButton.SLOT_BACK, spotify[1].slots.get(0))
    }

    @Test fun spotifyModeReachesThePhoneAndKeepsLocalFilesProtected() {
        val song = NowPlaying(title = "Vervanging", filler = true, spotify = true, buffering = false)
        assertEquals(song, NowPlaying(song.asExtras()))
        assertFalse(NowPlaying(song.copy(spotify = false).asExtras()).spotify)
    }

    @Test fun realStationTitlesSurviveDutchVoiceSearchAndPlaylistParsing() {
        val aliases = mapOf("radio vijf" to "npo5", "NPO radio 4" to "klassiek", "Radio Tien" to "radio10")
        aliases.forEach { (query, expected) -> assertEquals(expected, stationForSearch(query)?.id) }
        val page = """<script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"initialPlaylist":[[
            {"type":"playout","track":{"title":"Love Really Hurts Without You","artistName":"Billy Ocean"},
                "broadcastDate":"2026-12-19T14:06:10.000Z"},
            {"type":"show","broadcastDate":"2026-12-19T14:00:00.000Z"},
            {"type":"playout","track":{"title":"Broken","artistName":"Invalid"},"broadcastDate":"xxx"}
            ]]}}}</script>"""
        val song = stations.single { it.id == "radio10" }.parse(page).single()
        assertEquals("Billy Ocean", song.artist)
        assertEquals(java.time.Instant.parse("2026-12-19T14:06:10Z").toEpochMilli(), song.startMs)
        assertEquals(0L, song.endMs)
        val klassiek = npoTracks("""{"data":[{"artist":"","composer_name":"Bach","title":"Suite",
            "startdatetime":"2026-12-19T15:06:10","enddatetime":"2026-12-19T15:08:10"}]}""").single()
        assertEquals("Bach", klassiek.artist)
        assertEquals(song.startMs, klassiek.startMs)
    }

    @Test fun skyRadioUsesTheMainStreamAndPlaylistInUtc() {
        val sky = stations.single { it.id == "sky" }
        assertEquals("Sky Radio", sky.name)
        assertEquals("https://playerservices.streamtheworld.com/api/livestream-redirect/SKYRADIO.mp3", sky.stream)
        assertEquals("https://www.skyradio.nl/playlist/sky-radio", sky.playlist)
        assertTrue(sky.autoAds)
        assertFalse(sky.newsAndTalk)
        val song = sky.parse("""<script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"initialPlaylist":[[
            {"type":"playout","track":{"title":"It's Gonna Be a Cold, Cold Christmas","artistName":"Dana"},
                "broadcastDate":"2026-12-20T10:44:44.000Z"}
            ]]}}}</script>""").single()
        assertEquals(BroadcastTrack("Dana", "It's Gonna Be a Cold, Cold Christmas", "",
            java.time.Instant.parse("2026-12-20T10:44:44Z").toEpochMilli(), 0), song)
    }

    @Test fun spotifyPoolKeepsClassicalSeparateAndAvoidsRecentSongs() {
        fun catalogue() = context.assets.open("spotify.tsv").reader()
        val all = SpotifyChoice.read(catalogue())
        assertEquals(108, all.size)
        assertEquals(all.size, all.distinctBy { it.uri }.size)
        for (classical in listOf(false, true)) {
            val selector = SpotifySelection(classical) { songs ->
                assertTrue(songs.all { (it.style == "classical") == classical })
                songs.indices.toList().toIntArray()
            }
            selector.load(catalogue())
            val pool = all.filter { (it.style == "classical") == classical }
            selector.onAir(listOf(BroadcastTrack(pool.first().artist, pool.first().title, "", 1L, 0L)))
            val other = ExternalTrack(pool[1].uri, null, null, null, null)
            val selected = List(8) { requireNotNull(selector.choose(other, all)) }
            assertEquals(8, selected.toSet().size)
            assertFalse(pool[0] in selected || pool[1] in selected)
        }
    }

    @Test fun remoteVolumeKeysAndMuteGoThroughTheActivePlayer() {
        val service = Robolectric.buildService(RadioService::class.java).create()
        val screen = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val player = player(service.get())
            val bar = RoomVolumeBar(screen.get()) { player }
            val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN)
            assertFalse(bar.handle(down))
            val room = player.javaClass.getDeclaredField("room").apply { isAccessible = true }.get(player) as RoomOutput
            val loop = java.net.InetAddress.getByName("127.0.0.1") as java.net.Inet4Address
            RoomOutput::class.java.getDeclaredField("selected").apply { isAccessible = true }
                .set(room, RoomTarget.Cast(loop, loop, "Woonkamer", 8009, "cast-123321"))
            room.volume.attach(null)
            assertTrue(player.isCommandAvailable(Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS))
            player.setDeviceVolume(42, 0)
            assertTrue(bar.handle(down))
            assertTrue(bar.handle(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN)))
            assertEquals(40, player.deviceVolume)
            assertEquals(.4f, room.volume.gain, .001f)
            bar.render(true)
            assertEquals(40, screen.get().findViewById<android.widget.SeekBar>(R.id.room_level).progress)
            screen.get().findViewById<android.view.View>(R.id.room_mute).performClick()
            assertTrue(player.isDeviceMuted)
            assertEquals(0f, room.volume.gain, .001f)
            assertTrue(bar.handle(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP)))
            assertEquals(2, player.deviceVolume)
            room.disconnect()
            assertFalse(bar.handle(down))
        } finally { screen.destroy(); service.destroy() }
    }

    @Test fun steeringWheelKeysCycleStationsAndTheChoiceSurvivesARestart() {
        val service = Robolectric.buildService(RadioService::class.java).create()
        val player = player(service.get())
        assertEquals(stations.map { it.id }, (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))

        player.seekToNext()
        assertEquals(stations[1].id, player.currentMediaItem?.mediaId)
        player.seekToPrevious()
        player.seekToPrevious()
        assertEquals(stations.last().id, player.currentMediaItem?.mediaId)
        assertFalse(player.playWhenReady)
        service.destroy()

        val again = Robolectric.buildService(RadioService::class.java).create()
        assertEquals(stations.last().id, player(again.get()).currentMediaItem?.mediaId)
        again.destroy()
    }

    @Test fun choosingAStationFromTheCarListSelectsIt() {
        val service = Robolectric.buildService(RadioService::class.java).create()
        val player = player(service.get())
        player.setMediaItem(stations[2].item())
        assertEquals(stations[2].id, player.currentMediaItem?.mediaId)
        assertEquals(stations[2].id, context.settings.getString(STATION_KEY, null))
        service.destroy()
    }

    @Test fun phoneShowsEveryStationAsOneTapTile() {
        context.settings.edit().putString(STATION_KEY, stations[1].id).commit()
        val screen = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = screen.get()
        val row = activity.findViewById<LinearLayout>(R.id.stations)
        val tiles = (0 until row.childCount).map { row.getChildAt(it) }
        assertEquals(stations.map { it.name }, tiles.map { it.contentDescription.toString() })
        assertEquals(listOf(false, true) + List(stations.size - 2) { false }, tiles.map { it.isSelected })
        assertTrue(tiles.all { it.isClickable && it.minimumHeight >= 48 * activity.resources.displayMetrics.density })
        screen.destroy()
    }

    @Test fun everyStationHasItsOwnIconAndSleeve() {
        assertEquals(stations.size, stations.map { it.icon }.toSet().size)
        assertEquals(stations.size, stations.map { stationMark(it.id) }.toSet().size)
        stations.forEach {
            assertNotNull(context.getDrawable(it.icon))
            val uri = requireNotNull(it.item().mediaMetadata.artworkUri)
            assertEquals(it.id, uri.getQueryParameter("station"))
            assertEquals(it.icon.toString(), uri.lastPathSegment)
        }
    }

    private fun player(service: RadioService) = RadioService::class.java.getDeclaredField("player")
        .apply { isAccessible = true }.get(service) as Player

    @Test fun longClassicalCreditsKeepTheFirstTwoPerformersOnScreen() {
        val names = "Steele Johnson, Graeme [klarinet],Shifrin, David [klarinet],Kibbey, Bridget [harp]"
        assertEquals("Graeme Steele Johnson, David Shifrin e.a.", stations.single { it.id == "klassiek" }.artistLabel(names))
        assertEquals(names, stations.first().artistLabel(names))
    }

    @Test fun realNpoPlaylistContributesSixteenUnqueuedRecordingsAndNeverRepeatsTheLastSix() {
        val history = javaClass.getResourceAsStream("/npo2-airplay.json")!!.bufferedReader().use { npoTracks(it.readText()) }
        assertEquals(50, history.size)
        assertEquals(18, history.count { it.spotifyUri != null })
        val selection = SpotifySelection(false) { rows -> rows.indices.toList().toIntArray() }
        selection.onAir(history)
        val suggestions = selection.discover()
        assertEquals(16, suggestions.size)
        assertTrue(suggestions.all { it.queueId == -1L && history.takeLast(6).none { recent -> recent.spotifyUri == it.uri } })
        assertEquals(16, List(16) { selection.choose(null, suggestions)!!.uri }.distinct().size)
        val queue = suggestions.take(2).mapIndexed { index, song -> song.copy(queueId = index.toLong()) }
        assertEquals(0L, selection.choose(null, queue)?.queueId)
        assertEquals(1L, selection.choose(null, queue)?.queueId)
        val playing = queue.last()
        val current = ExternalTrack(playing.uri, playing.title, playing.artist, null, null)
        assertNull(selection.choose(current, listOf(playing)))
    }

    @Test fun suggestionsUseBroadcastRecordingIdsOutsideTheQueueWithoutProposingRecentSongs() {
        val rows = """{"data":[{"artist":"Bill Withers","title":"Who Is He (And What Is He To You)",
            "startdatetime":"2026-12-20T00:49:39","enddatetime":"2026-12-20T00:52:51",
            "spotify_url":"https://open.spotify.com/track/1KywyxekfDEp3Ym7YP7S25"}]}"""
        val broadcast = npoTracks(rows).single()
        assertEquals("spotify:track:1KywyxekfDEp3Ym7YP7S25", broadcast.spotifyUri)
        assertNull(npoTracks(rows.replace("open.spotify.com", "open.spotify.com.example")).single().spotifyUri)
        assertNull(npoTracks(rows.replace("/track/", "/playlist/")).single().spotifyUri)
        val selection = SpotifySelection(false) { set -> set.indices.toList().toIntArray() }
        selection.onAir(listOf(broadcast))
        assertTrue(selection.discover().isEmpty())
        selection.onAir(listOf(broadcast) + List(6) { BroadcastTrack("Ander", "Nummer $it", "", 0, 0) })
        val match = selection.discover().single()
        assertEquals(192_000, match.durationMs)
        assertEquals(broadcast.spotifyUri, match.uri)
        selection.load(context.assets.open("spotify.tsv").reader())
        assertTrue(match in selection.discover())
        assertTrue(selection.discover().size > 50)
        val inQueue = match.copy(queueId = 123, durationMs = 189_700)
        val ranked = selection.ranked(null, listOf(inQueue) + selection.discover())
        assertEquals(inQueue, ranked.single { it.uri == match.uri })
    }

    @Test fun anotherStationContinuesWithAnotherSongAndArtist() {
        val songs = listOf("Queen" to "One Vision", "Queen" to "Innuendo", "U2" to "One").mapIndexed { i, (artist, title) ->
            SpotifyChoice("spotify:track:" + "$i".repeat(22), artist, title, 200_000)
        }
        val history = SpotifyHistory()
        val picks = List(3) {
            SpotifySelection(false, history) { set -> set.indices.toList().toIntArray() }.choose(null, songs)!!.title
        }
        assertEquals(listOf("One Vision", "One", "Innuendo"), picks)
    }

    @Test fun browsableSpotifyResultsAreMatchedWithoutTheQueueAndDiscardedWhenDisabled() {
        val id = "spotify:track:1KywyxekfDEp3Ym7YP7S25"
        fun fromService(mediaId: String, playable: Boolean, duration: Long = 192_833) =
            androidx.media3.common.MediaItem.Builder().setMediaId(mediaId).setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder().setArtist("Bill Withers")
                    .setTitle("Who Is He (And What Is He To You)").setRecordingYear(1972).setGenre("Soul")
                    .setDurationMs(duration).setIsPlayable(playable).build()).build()
        assertNull(SpotifySearch.recording(fromService("spotify:episode:" + id.takeLast(22), true)))
        assertNull(SpotifySearch.recording(fromService(id, false)))
        val hit = requireNotNull(SpotifySearch.recording(fromService(id, true)))
        assertEquals(192_833, hit.durationMs)
        assertEquals(1972, hit.era)
        val selection = SpotifySelection(false) { set -> set.indices.toList().toIntArray() }
        selection.addResults(listOf(hit, hit))
        val choices = selection.discover()
        assertEquals(listOf(hit), choices)
        val fromQueue = hit.copy(queueId = 9, durationMs = 0, style = "", era = 0)
        val enriched = selection.ranked(null, listOf(fromQueue) + choices).single()
        assertEquals(hit.copy(queueId = 9), enriched)
        val queueOnly = selection.ranked(null, listOf(fromQueue.copy(durationMs = 192_810))).single()
        assertEquals(hit.copy(queueId = 9, durationMs = 192_810), queueOnly)
        val answer = selection.suggestions("", "")
        assertEquals(id, answer.getBundle("0")?.getString("uri"))
        assertEquals(hit, selection.choose(null, choices))
        selection.clearResults()
        assertTrue(selection.discover().isEmpty())
    }
}
