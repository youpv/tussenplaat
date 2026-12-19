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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Exercises the public platform browser/session bridge used by car hosts, in the debug APK only. */
@androidx.media3.common.util.UnstableApi
class RadioCheck : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val context = targetContext
        var activity: Activity? = null
        var browser: MediaBrowser? = null
        var controls: MediaController.TransportControls? = null
        val report = StringBuilder()
        val result = runCatching {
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
            val item = list(checkNotNull(tab.mediaId)).single { it.mediaId == "npo2" }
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
            val requestedAt = System.nanoTime()
            remote.sendCustomAction(skipCommand.customAction, Bundle.EMPTY)
            until("Full song") { controller.extras?.getBoolean("filler") == true }
            val name = checkNotNull(controller.metadata).getString(MediaMetadata.METADATA_KEY_TITLE)
            remote.sendCustomAction(liveCommand.customAction, Bundle.EMPTY)
            until("Live queued") { controller.extras?.getBoolean("pendingLive") == true }
            check(checkNotNull(controller.metadata).getString(MediaMetadata.METADATA_KEY_TITLE) == name)
            val duration = checkNotNull(controller.extras).getInt("total")
            report.appendLine("Song $name ($duration ms)")
            check(duration >= 15000)
            until("Return to radio", duration / 1000 + 25) {
                controller.extras?.getBoolean("filler") == false &&
                    controller.playbackState?.state == PlaybackState.STATE_PLAYING
            }
            val played = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requestedAt)
            report.appendLine("Return after $played ms, including the final crossfade")
            check(played >= duration - 750)
            remote.pause()
            until("Pause") { controller.playbackState?.state == PlaybackState.STATE_PAUSED }
        }
        runOnMainSync {
            controls?.stop()
            browser?.disconnect()
            activity?.finish()
        }
        result.exceptionOrNull()?.let { report.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "\n$report") })
    }
}
