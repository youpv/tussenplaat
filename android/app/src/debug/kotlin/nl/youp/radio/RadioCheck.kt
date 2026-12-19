package nl.youp.radio

import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import androidx.core.content.edit
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Exercises the public platform browser/session bridge used by car hosts, in the debug APK only. */
@androidx.media3.common.util.UnstableApi
class RadioCheck : Instrumentation() {
    private var spotify = false
    private var fast = false
    private var testNext = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        fast = arguments?.getString("spotify") == "last15"
        testNext = fast && arguments?.getString("next") == "yes"
        spotify = fast || arguments?.getString("spotify") == "one"
        start()
    }

    override fun onStart() {
        val context = targetContext
        var activity: Activity? = null
        var browser: MediaBrowser? = null
        var controls: MediaController.TransportControls? = null
        val report = StringBuilder()
        var probe: SpotifyProbe? = null
        val saved = context.settings
        val hadSource = saved.contains(SPOTIFY_SOURCE)
        val previous = saved.getBoolean(SPOTIFY_SOURCE, false)
        var changed = false
        fun sourceStatus(): ExternalStatus {
            lateinit var status: ExternalStatus
            runOnMainSync {
                val source = ExternalPlayer.spotify(context) {}
                status = try { source.status() } finally { source.release() }
            }
            return status
        }
        val result = runCatching {
            if (spotify) {
                val status = sourceStatus()
                check(status.ready) { "Spotify not ready: ${status.reason}" }
                check((status.track?.durationMs ?: 0L) in 15_000L..900_000L)
                if (fast) runOnMainSync { probe = SpotifyProbe(context) }
                report.appendLine("Local paused Spotify session ready")
            }
            check(spotify || !previous) { "Local test requires local music" }
            val parsed = npoTracks("""{"data":[{},{"artist":"A","title":"B","startdatetime":"2026-12-19T08:55:06","enddatetime":"2026-12-19T08:57:51","image_url_400x400":"https://example.org/cover"}]}""")
            check(parsed.single().startMs == 1797666906000L && parsed.single().artwork.isEmpty())
            report.appendLine("Playlist OK")
            activity = startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val ready = CompletableFuture<Unit>()
            runOnMainSync {
                browser = MediaBrowser(context, ComponentName(context, RadioService::class.java),
                    object : MediaBrowser.ConnectionCallback() {
                        override fun onConnected() { ready.complete(Unit) }
                        override fun onConnectionFailed() {
                            ready.completeExceptionally(IllegalStateException("MediaBrowser connection failed"))
                        }
                    }, null).apply { connect() }
            }
            ready.get(10, TimeUnit.SECONDS)
            val host = checkNotNull(browser)
            fun list(id: String): List<MediaBrowser.MediaItem> {
                val result = CompletableFuture<List<MediaBrowser.MediaItem>>()
                runOnMainSync {
                    host.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
                        override fun onChildrenLoaded(parentId: String, items: MutableList<MediaBrowser.MediaItem>) {
                            result.complete(items)
                        }
                        override fun onError(parentId: String) {
                            result.completeExceptionally(IllegalStateException("Cannot browse $parentId"))
                        }
                    })
                }
                return result.get(10, TimeUnit.SECONDS)
            }
            val tab = list(host.root).single { it.mediaId == "stations" }
            check(tab.isBrowsable && !tab.isPlayable)
            val available = list(checkNotNull(tab.mediaId))
            check(available.map { it.mediaId } == stations.map { it.id } && available.all { it.isPlayable })
            report.appendLine("All stations offered: ${available.map { it.description.title }}")
            val item = available.single { it.mediaId == "npo2" }
            check(item.isPlayable && item.description.title == "NPO Radio 2")
            report.appendLine("Browser OK  ${host.root} / ${tab.description.title} / ${item.description.title}")
            val controller = MediaController(context, host.sessionToken)
            val remote = controller.transportControls
            controls = remote
            remote.playFromMediaId(checkNotNull(item.mediaId), null)
            fun until(label: String, seconds: Int = 15, condition: () -> Boolean) {
                val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds.toLong())
                while (System.nanoTime() < end) {
                    if (condition()) {
                        report.appendLine("$label OK")
                        return
                    }
                    Thread.sleep(100)
                }
                error("$label timed out: ${controller.playbackState}, ${controller.metadata?.description}")
            }
            until("Live audio", 40) { controller.playbackState?.state == PlaybackState.STATE_PLAYING }
            report.appendLine("Initial delay ${controller.extras?.getInt("delay")} ms above lookahead")
            val actions = checkNotNull(controller.playbackState).customActions.map { it.action }
            report.appendLine("Actions $actions")
            check(actions.containsAll(listOf(skipCommand.customAction, liveCommand.customAction)))
            until("Playable library", 40) { (controller.extras?.getInt("librarySize") ?: 0) >= 13 }
            check(controller.extras?.getBoolean("filler") == false) { "Start outside a break" }
            if (spotify) {
                changed = true
                runOnMainSync { saved.edit { putBoolean(SPOTIFY_SOURCE, true) } }
                waitForIdleSync()
            }
            val requestedAt = System.nanoTime()
            remote.sendCustomAction(skipCommand.customAction, Bundle.EMPTY)
            until("Full song") {
                controller.extras?.run { getBoolean("filler") && getInt("total") > 0 } == true
            }
            if (spotify) {
                check(controller.extras?.getString("status") == "Spotify") { "Used local fallback" }
                check(sourceStatus().reason == ExternalReason.ALREADY_PLAYING)
                if (testNext) {
                    val first = controller.extras?.getString("title")
                    remote.sendCustomAction(skipCommand.customAction, Bundle.EMPTY)
                    until("Second Spotify song", 6) {
                        controller.extras?.run {
                            getBoolean("spotify") && getString("status") == "Spotify" &&
                                getInt("total") > 0 && getString("title") != first
                        } == true
                    }
                }
                // Disarm follow-up requests without disturbing the current track.
                runOnMainSync { saved.edit { putBoolean(SPOTIFY_SOURCE, false) } }
                report.appendLine("Spotify PLAYING, disarmed for subsequent breaks")
            }
            val name = checkNotNull(controller.metadata).getString(MediaMetadata.METADATA_KEY_TITLE)
            remote.sendCustomAction(liveCommand.customAction, Bundle.EMPTY)
            until("Live queued") { controller.extras?.getBoolean("pendingLive") == true }
            check(checkNotNull(controller.metadata).getString(MediaMetadata.METADATA_KEY_TITLE) == name)
            val duration = checkNotNull(controller.extras).getInt("total")
            report.appendLine("Song ${if (spotify) "Spotify" else name} ($duration ms)")
            check(duration >= 15000)
            if (fast) {
                val p = checkNotNull(probe)
                check(p.startedAt > 0)
                runOnMainSync { p.seekToLastSeconds() }
                until("Seek confirmed", 5) { (controller.extras?.getInt("elapsed") ?: 0) >= duration - 16_000 }
                until("Track end", 23) { p.pausedAfterEnd > 0L || p.safetyPause }
                check(!p.safetyPause) { "Automatic pause failed, test guard stopped following track" }
                check(p.pausedAfterEnd - p.userSeekAt >= 11_500L)
            }
            until("Return to radio", if (fast) 4 else duration / 1000 + 25) {
                controller.extras?.getBoolean("filler") == false &&
                    controller.playbackState?.state == PlaybackState.STATE_PLAYING
            }
            val played = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requestedAt)
            report.appendLine("Return after $played ms, including the final crossfade")
            if (!fast) check(played >= duration - (if (spotify) 3_750 else 750))
            if (spotify) {
                until("Spotify stopped or paused", 4) {
                    sourceStatus().reason != ExternalReason.ALREADY_PLAYING
                }
            }
            remote.pause()
            until("Pause") { controller.playbackState?.state == PlaybackState.STATE_PAUSED }
        }
        runOnMainSync {
            probe?.done(report)
            controls?.stop()
            browser?.disconnect()
            activity?.finish()
            if (changed) saved.edit(commit = true) {
                if (hadSource) putBoolean(SPOTIFY_SOURCE, previous) else remove(SPOTIFY_SOURCE)
            }
        }
        result.exceptionOrNull()?.let { report.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "\n$report") })
    }
}
