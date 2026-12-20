package nl.youp.radio

import org.junit.Assert.*
import org.junit.Test

class ExternalSessionTest {
    private val song = ExternalTrack("spotify:track:a", "A", "Artist", "Album", 180_000)
    private val next = ExternalTrack("spotify:track:b", "B", "Artist", "Album", 200_000)
    private val firstChoice = SpotifyChoice(song.key, "Artist", "A", 180_000, 104, "pop", 1970, .5f)
    private val secondChoice = firstChoice.copy(uri = next.key, title = "B", durationMs = 200_000)

    private class FakeClock : ExternalClock {
        var now = 1_000_000L
        var main = true
        val timers = mutableListOf<Pair<Long, () -> Unit>>()
        override fun now() = now
        override fun isMainThread() = main
        override fun after(delayMs: Long, block: () -> Unit): () -> Unit {
            val timer = (now + delayMs) to block
            timers += timer
            return { timers.remove(timer) }
        }
        fun advance(ms: Long) {
            now += ms
            timers.filter { it.first <= now }.forEach { timers.remove(it); it.second() }
        }
    }

    private class FakePort(override val packageName: String, var snapshot: ExternalSnapshot?) : ExternalPort {
        val commands = mutableListOf<String>()
        var observer: ExternalObserver? = null
        override fun snapshot() = snapshot
        override fun play() { commands += "play" }
        var upcoming = emptyList<SpotifyChoice>()
        override fun queue() = upcoming
        override fun playTrack(choice: SpotifyChoice) { commands += "track:${choice.uri}" }
        override fun next() { commands += "next" }
        override fun pause() { commands += "pause" }
        override fun seekTo(positionMs: Long) { commands += "seek:$positionMs" }
        override fun observe(observer: ExternalObserver) { this.observer = observer }
        override fun unobserve() { observer = null }
        fun push(next: ExternalSnapshot?) { snapshot = next; observer?.changed() }
    }

    private class FakeSource(var port: ExternalPort?, var access: Boolean = true) : ExternalSource {
        override val allowedPackage = ExternalPlayer.SPOTIFY_PACKAGE
        override fun hasAccess() = access
        override fun session() = port
    }

    private val clock = FakeClock()
    private val events = mutableListOf<ExternalEvent>()

    private fun snap(
        state: ExternalState,
        position: Long = 0,
        track: ExternalTrack? = song,
        local: Boolean = true,
        canSeek: Boolean = true,
    ) = ExternalSnapshot(state, local, position, clock.now, 1f, canPlay = true, canPause = true, canSeek = canSeek, track = track)

    private fun player(port: ExternalPort?, access: Boolean = true) =
        ExternalSession(FakeSource(port, access), clock, { events += it }, startTimeoutMs = 5_000)

    private fun started(position: Long = 60_000): Pair<FakePort, ExternalSession> {
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED, position))
        val player = player(port)
        assertNull(player.start(1))
        port.push(snap(ExternalState.PLAYING, 0))
        port.commands.clear()
        events.clear()
        return port to player
    }

    @Test fun matchingUriReplacesPausedSongThenSkipRearmsTheThreeSecondBoundary() {
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED, 150_000, next))
        val player = ExternalSession(FakeSource(port), clock, { events += it }, endLeadMs = ExternalPlayer.SPOTIFY_TAIL_MS,
            select = { current, _ -> if (current?.key == next.key) firstChoice else secondChoice })
        player.start(7)
        assertEquals(listOf("track:${song.key}"), port.commands)
        port.push(snap(ExternalState.PLAYING, 150_000, next))
        assertTrue(events.isEmpty()) // the old title sometimes outlasts the first PLAYING event
        port.push(snap(ExternalState.PLAYING, track = song))
        clock.advance(140_000)
        assertFalse(player.next(8))
        assertTrue(player.next(7))
        assertFalse(player.next(7))
        assertEquals("track:${next.key}", port.commands.last())
        assertNull(player.remainingMs(7))
        port.push(snap(ExternalState.TRANSITION, 140_000))
        port.push(snap(ExternalState.PLAYING, 0, next))
        assertEquals(next, player.status().track)
        assertEquals(listOf(ExternalEvent.Started(7, song, true, ExternalPick.DISCOVERY), ExternalEvent.Stalled(7, true),
            ExternalEvent.Metadata(7, next, ExternalPick.DISCOVERY), ExternalEvent.Stalled(7, false)), events)
        clock.advance(196_999)
        assertEquals(3_001L, player.remainingMs(7))
        assertFalse("pause" in port.commands)
        clock.advance(1)
        assertEquals(1, port.commands.count { it == "pause" })
        assertEquals(ExternalEvent.Finished(7, ExternalEnd.TAIL, next), events.last())
        assertNull(port.observer)
    }

    @Test fun spotifyCutFollowsSeeksPausesBufferingAndRealSpeed() {
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED))
        val player = ExternalSession(FakeSource(port), clock, { events += it }, endLeadMs = ExternalPlayer.SPOTIFY_TAIL_MS)
        player.start(1)
        port.push(snap(ExternalState.PLAYING))
        port.push(snap(ExternalState.PLAYING, 165_000))
        clock.advance(9_000)
        port.push(snap(ExternalState.TRANSITION, 174_000))
        clock.advance(14_000)
        port.push(snap(ExternalState.PLAYING, 174_000))
        port.push(snap(ExternalState.PAUSED, 174_000))
        clock.advance(14_000)
        port.push(snap(ExternalState.PLAYING, 174_000))
        clock.advance(2_000)
        port.push(snap(ExternalState.PLAYING, 165_000).copy(speed = 2f))
        clock.advance(5_999)
        assertEquals(listOf("play"), port.commands)
        clock.advance(1)
        assertEquals(listOf("play", "pause"), port.commands)
        assertEquals(ExternalEvent.Finished(1, ExternalEnd.TAIL, song), events.last())
    }

    @Test fun spotifyNeverStopsAnotherDeviceOrAPreviouslyReplacedSong() {
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED))
        val player = ExternalSession(FakeSource(port), clock, { events += it }, endLeadMs = ExternalPlayer.SPOTIFY_TAIL_MS)
        player.start(2)
        port.push(snap(ExternalState.PLAYING, 165_000).copy(canNext = true))
        assertTrue(player.next(2))
        port.push(snap(ExternalState.PLAYING, track = next))
        assertEquals(listOf("play", "next"), port.commands)
        clock.advance(12_000)
        port.snapshot = snap(ExternalState.PLAYING, 197_000, next, local = false)
        clock.advance(185_000)
        assertEquals(listOf("play", "next"), port.commands)
        assertEquals(ExternalEvent.Finished(2, ExternalEnd.REMOTE, next), events.last())
    }

    @Test fun wrongQueueEntryCannotConfirmTheRequestedRecording() {
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED, track = next))
        val player = ExternalSession(FakeSource(port), clock, { events += it }, endLeadMs = ExternalPlayer.SPOTIFY_TAIL_MS,
            select = { _, _ -> firstChoice })
        player.start(1)
        port.push(snap(ExternalState.PLAYING, track = next))
        clock.advance(5_000)
        assertEquals(listOf("track:${song.key}", "pause"), port.commands)
        assertEquals(ExternalEvent.Rejected(1, ExternalReason.NO_CONFIRMATION), events.single())
    }

    @Test fun startSeeksToBeginningPlaysAndConfirms() {
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED, 60_000))
        val player = player(port)
        assertTrue(player.status().ready)
        assertNull(player.start(7))
        assertEquals(listOf("seek:0", "play"), port.commands)
        assertTrue(events.isEmpty())
        port.push(snap(ExternalState.PLAYING, 0))
        assertEquals(listOf(ExternalEvent.Started(7, song, fromStart = true)), events)
        assertEquals(7L, player.status().requestId)
    }

    @Test fun withoutSeekStartsMidTrackAndSaysSo() {
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED, 60_000, canSeek = false))
        val player = player(port)
        player.start(1)
        assertEquals(listOf("play"), port.commands)
        port.push(snap(ExternalState.PLAYING, 60_000, canSeek = false))
        assertEquals(ExternalEvent.Started(1, song, fromStart = false), events.single())
    }

    @Test fun rejectsWithoutAnyCommand() {
        val cases = listOf(
            snap(ExternalState.PLAYING) to ExternalReason.ALREADY_PLAYING,
            snap(ExternalState.TRANSITION) to ExternalReason.ALREADY_PLAYING,
            snap(ExternalState.PAUSED, local = false) to ExternalReason.REMOTE,
            snap(ExternalState.PAUSED, track = null) to ExternalReason.NO_TRACK,
            snap(ExternalState.STOPPED) to ExternalReason.NOT_PAUSED,
            null to ExternalReason.NOT_PAUSED,
        )
        for ((index, case) in cases.withIndex()) {
            val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, case.first)
            events.clear()
            assertEquals(case.second, player(port).start(index.toLong()))
            assertEquals(listOf(ExternalEvent.Rejected(index.toLong(), case.second)), events)
            assertTrue("commands for ${case.second}", port.commands.isEmpty())
            assertNull(port.observer)
        }
    }

    @Test fun noAccessAndNoSessionAreClearStatuses() {
        assertEquals(ExternalReason.NO_ACCESS, player(null, access = false).status().reason)
        assertEquals(ExternalReason.NO_SESSION, player(null).status().reason)
        assertEquals(ExternalReason.NO_ACCESS, player(null, access = false).start(3))
        assertEquals(ExternalEvent.Rejected(3, ExternalReason.NO_ACCESS), events.single())
    }

    @Test fun revokedAccessDuringLookupIsNoAccess() {
        val source = object : ExternalSource {
            override val allowedPackage = ExternalPlayer.SPOTIFY_PACKAGE
            override fun hasAccess() = true
            override fun session(): ExternalPort = throw SecurityException("revoked")
        }
        assertEquals(ExternalReason.NO_ACCESS, ExternalSession(source, clock, { events += it }).start(1))
    }

    @Test fun neverCommandsAnotherPackage() {
        val other = FakePort("com.example.other", snap(ExternalState.PAUSED, 60_000))
        val player = player(other)
        assertEquals(ExternalReason.NO_SESSION, player.status().reason)
        assertEquals(ExternalReason.NO_SESSION, player.start(1))
        assertFalse(player.pause(1))
        assertFalse(player.resume(1))
        player.finish(1)
        assertTrue(other.commands.isEmpty())
        assertNull(other.observer)
    }

    @Test fun missingConfirmationRejectsAndPausesOurOwnPlay() {
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED))
        val player = player(port)
        player.start(1)
        port.push(snap(ExternalState.TRANSITION))
        clock.advance(5_000)
        assertEquals(listOf(ExternalEvent.Rejected(1, ExternalReason.NO_CONFIRMATION)), events)
        assertEquals(listOf("play", "pause"), port.commands)
        port.push(snap(ExternalState.PLAYING)) // late, after the fallback
        assertEquals(1, events.size)
    }

    @Test fun requestedAndExternalPauseAndResume() {
        val (port, player) = started()
        assertTrue(player.pause(1))
        assertEquals(listOf("pause"), port.commands)
        port.push(snap(ExternalState.PAUSED, 10_000))
        assertTrue(player.resume(1))
        port.push(snap(ExternalState.PLAYING, 10_000))
        port.push(snap(ExternalState.PAUSED, 20_000)) // user or focus
        port.push(snap(ExternalState.PLAYING, 20_000))
        assertEquals(
            listOf(
                ExternalEvent.Paused(1, ExternalPauseCause.REQUESTED),
                ExternalEvent.Resumed(1, ExternalPauseCause.REQUESTED),
                ExternalEvent.Paused(1, ExternalPauseCause.EXTERNAL),
                ExternalEvent.Resumed(1, ExternalPauseCause.EXTERNAL),
            ),
            events,
        )
        assertEquals(listOf("pause", "play"), port.commands)
    }

    @Test fun naturalTrackChangePausesNextTrack() {
        val (port, player) = started()
        clock.advance(178_500)
        assertEquals(1_500L, player.remainingMs(1))
        clock.advance(2_000)
        port.push(snap(ExternalState.PLAYING, 0, track = next))
        assertEquals(listOf("pause"), port.commands)
        assertEquals(listOf(ExternalEvent.Finished(1, ExternalEnd.NATURAL, song)), events)
        port.push(snap(ExternalState.PAUSED, 300, track = next)) // stale for this request
        assertEquals(1, events.size)
        assertNull(player.status().requestId)
    }

    @Test fun userSkipLeavesSpotifyPlaying() {
        val (port, _) = started()
        clock.advance(30_000)
        port.push(snap(ExternalState.PLAYING, 0, track = next))
        assertTrue(port.commands.isEmpty())
        assertEquals(listOf(ExternalEvent.Finished(1, ExternalEnd.SKIPPED, song)), events)
    }

    @Test fun spotifyChangesTitleSixSecondsBeforeTheFirstTrackHasEnded() {
        val (port, player) = started()
        clock.advance(174_051)
        port.push(snap(ExternalState.PLAYING, 17, track = next))
        assertTrue(port.commands.isEmpty())
        assertEquals(5949L, player.remainingMs(1))
        clock.advance(4449)
        assertEquals(1500L, player.remainingMs(1))
        clock.advance(1499)
        assertTrue(port.commands.isEmpty())
        clock.advance(1)
        assertEquals(listOf("pause"), port.commands)
        assertEquals(listOf(ExternalEvent.Finished(1, ExternalEnd.NATURAL, song)), events)
    }

    @Test fun aStallDuringTheOverlapDoesNotCutTheSongShort() {
        val (port, player) = started()
        clock.advance(174_000)
        port.push(snap(ExternalState.PLAYING, 0, track = next))
        clock.advance(3000)
        port.push(snap(ExternalState.TRANSITION, 3000, track = next))
        clock.advance(9000)
        assertTrue(port.commands.isEmpty())
        port.push(snap(ExternalState.PLAYING, 3000, track = next))
        assertEquals(3000L, player.remainingMs(1))
        clock.advance(3000)
        assertEquals(listOf("pause"), port.commands)
    }

    @Test fun repeatedTrackCountsAsNaturalEnd() {
        val (port, _) = started()
        clock.advance(179_800)
        port.push(snap(ExternalState.PLAYING, 200))
        assertEquals(listOf("pause"), port.commands)
        assertEquals(listOf(ExternalEvent.Finished(1, ExternalEnd.NATURAL, song)), events)
    }

    @Test fun seekBackMidTrackIsNotAnEnd() {
        val (port, _) = started()
        clock.advance(90_000)
        port.push(snap(ExternalState.PLAYING, 1_000))
        assertTrue(events.isEmpty())
        assertTrue(port.commands.isEmpty())
    }

    @Test fun userPauseJustBeforeEndIsNotAnEnd() {
        val (port, _) = started()
        clock.advance(178_000)
        port.push(snap(ExternalState.PAUSED, 178_000))
        assertEquals(listOf(ExternalEvent.Paused(1, ExternalPauseCause.EXTERNAL)), events)
    }

    @Test fun unknownDurationTrackChangeStillPauses() {
        val open = song.copy(durationMs = null)
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED, track = open))
        player(port).start(1)
        port.push(snap(ExternalState.PLAYING, track = open))
        port.commands.clear()
        events.clear()
        clock.advance(240_000)
        port.push(snap(ExternalState.PLAYING, 0, track = next))
        assertEquals(listOf("pause"), port.commands)
        assertEquals(listOf(ExternalEvent.Finished(1, ExternalEnd.TRACK_CHANGED, open)), events)
    }

    @Test fun stallMidTrackIsReportedNotEnded() {
        val (port, _) = started()
        clock.advance(40_000)
        port.push(snap(ExternalState.TRANSITION, 40_000))
        port.push(snap(ExternalState.PLAYING, 40_000))
        assertEquals(listOf(ExternalEvent.Stalled(1, true), ExternalEvent.Stalled(1, false)), events)
    }

    @Test fun metadataUpdateForSameTrack() {
        val (port, _) = started()
        port.push(snap(ExternalState.PLAYING, 1_000, track = song.copy(title = "A (Live)")))
        assertEquals(listOf(ExternalEvent.Metadata(1, song.copy(title = "A (Live)"))), events)
    }

    @Test fun sessionGoneAndRemoteFinish() {
        val (port, _) = started()
        port.observer!!.gone()
        assertEquals(listOf(ExternalEvent.Finished(1, ExternalEnd.SESSION_GONE, song)), events)

        events.clear()
        val (remote, _) = started()
        remote.push(snap(ExternalState.PLAYING, 5_000, local = false))
        assertEquals(listOf(ExternalEvent.Finished(1, ExternalEnd.REMOTE, song)), events)
        assertTrue(remote.commands.isEmpty())
    }

    @Test fun oldEventsAfterNewRequestAreIgnored() {
        val first = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED))
        val source = FakeSource(first)
        val player = ExternalSession(source, clock, { events += it })
        player.start(1)
        val oldObserver = first.observer!!
        val second = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED))
        source.port = second
        player.start(2)
        assertEquals(listOf("play", "pause"), first.commands) // unconfirmed first start withdrawn
        assertEquals(ExternalEvent.Rejected(1, ExternalReason.CALLER), events.single())
        first.snapshot = snap(ExternalState.PLAYING)
        oldObserver.changed()
        oldObserver.gone()
        clock.advance(5_000) // first timeout was cancelled; second times out
        assertEquals(
            listOf(ExternalEvent.Rejected(1, ExternalReason.CALLER), ExternalEvent.Rejected(2, ExternalReason.NO_CONFIRMATION)),
            events,
        )
    }

    @Test fun finishAfterStartLeavesPlaybackAlone() {
        val (port, player) = started()
        player.finish(1)
        assertTrue(port.commands.isEmpty())
        assertEquals(listOf(ExternalEvent.Finished(1, ExternalEnd.CALLER, song)), events)
        assertNull(port.observer)
    }

    @Test fun refusesOffMainThread() {
        val player = player(null)
        clock.main = false
        assertThrows(IllegalStateException::class.java) { player.start(1) }
    }

    private fun discovering(port: FakePort) = ExternalSession(FakeSource(port), clock, { events += it },
        endLeadMs = ExternalPlayer.SPOTIFY_TAIL_MS,
        select = { current, choices -> choices.lastOrNull { it.uri != current?.key } },
        discover = { listOf(firstChoice, secondChoice) })

    @Test fun directWithEmptyQueueNeedsTheSelectedRecordingAndPlayingBeforeTheTimerStarts() {
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED).copy(canPlayId = true))
        val session = discovering(port)
        assertNull(session.start(1))
        assertEquals(listOf("track:${next.key}"), port.commands)
        port.push(snap(ExternalState.TRANSITION, 0, next))
        clock.advance(750)
        assertTrue(events.isEmpty())
        port.push(snap(ExternalState.PLAYING, 0, next).copy(canPlayId = true))
        assertEquals(ExternalEvent.Started(1, next, true, ExternalPick.DISCOVERY), events.single())
        assertTrue(session.next(1))
        assertEquals("track:${song.key}", port.commands.last())
        port.push(snap(ExternalState.PLAYING, 0, song))
        assertEquals(ExternalPick.DISCOVERY, events.filterIsInstance<ExternalEvent.Metadata>().single().pick)
        clock.advance(176_999)
        assertEquals("track:${song.key}", port.commands.last())
        clock.advance(1)
        assertEquals("pause", port.commands.last())
    }

    @Test fun ignoredDirectStartFallsBackToAConfirmedQueueItemOnceAndDisablesThatAction() {
        val ready = snap(ExternalState.PAUSED).copy(canPlayId = true)
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, ready)
        val queued = firstChoice.copy(uri = "queued", title = "Queue", queueId = 29)
        port.upcoming = listOf(queued)
        val session = discovering(port)
        session.start(2)
        clock.advance(699)
        assertEquals(listOf("track:${next.key}"), port.commands)
        clock.advance(1)
        assertEquals(listOf("track:${next.key}", "track:queued"), port.commands)
        assertTrue(events.isEmpty())
        val confirmed = next.copy(key = "queued", title = "Queue")
        port.push(snap(ExternalState.PLAYING, track = confirmed))
        assertEquals(confirmed, session.status().track)
        assertEquals(ExternalPick.QUEUE, (events.single() as ExternalEvent.Started).pick)
        session.finish(2)
        port.push(ready)
        session.start(3)
        assertEquals("track:queued", port.commands.last())
        session.release()
    }

    @Test fun unadvertisedDirectPlayNeverSendsAQueueIdOfMinusOne() {
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, snap(ExternalState.PAUSED))
        val session = discovering(port)
        assertEquals(ExternalReason.NO_TRACK, session.start(1))
        assertTrue(port.commands.isEmpty())
        port.upcoming = listOf(secondChoice.copy(queueId = 13))
        session.start(2)
        assertEquals(listOf("track:${next.key}"), port.commands)
        clock.advance(800)
        assertEquals(1, port.commands.size)
        session.release()
    }

    @Test fun directTimeoutMustNotSendASecondStartToANewRouteOrWhenClosed() {
        val ready = snap(ExternalState.PAUSED).copy(canPlayId = true)
        val port = FakePort(ExternalPlayer.SPOTIFY_PACKAGE, ready)
        port.upcoming = listOf(secondChoice.copy(queueId = 9))
        val session = discovering(port)
        session.start(1)
        port.push(ready.copy(local = false))
        clock.advance(2_000)
        assertEquals(1, port.commands.size)
        port.push(ready)
        session.start(2)
        session.release()
        val before = port.commands.toList()
        clock.advance(8_000)
        assertEquals(before, port.commands)
    }
}
