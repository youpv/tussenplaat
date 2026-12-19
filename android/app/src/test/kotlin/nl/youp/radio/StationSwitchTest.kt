package nl.youp.radio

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
}
