package nl.youp.radio

import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.TimeUnit

/** Opt-in hardware check. Only an exact, previously approved receiver may play. */
@UnstableApi
class RoomSwitchCheck : Instrumentation() {
    private lateinit var wanted: String
    private val log = StringBuilder()
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        wanted = arguments?.getString("speaker").orEmpty()
        start()
    }

    override fun onStart() {
        val result = runCatching {
            require(wanted.isNotBlank())
            val context = targetContext
            lateinit var session: ListenableFuture<MediaController>
            runOnMainSync {
                session = MediaController.Builder(context,
                    SessionToken(context, ComponentName(context, RadioService::class.java))).buildAsync()
            }
            val player = session.get(6, TimeUnit.SECONDS)
            fun send(action: String, id: String = "", pin: String? = null, count: Int = 0): Bundle {
                lateinit var response: ListenableFuture<SessionResult>
                val request = Bundle().apply {
                    putString("action", action)
                    putString("id", id)
                    putString("fingerprint", pin)
                    putInt("count", count)
                }
                runOnMainSync { response = player.sendCustomCommand(roomCommand, request) }
                val answer = response.get(14, TimeUnit.SECONDS)
                check(answer.resultCode == SessionResult.RESULT_SUCCESS) { "$action ${answer.resultCode}" }
                return answer.extras
            }
            val original = context.settings.getString(STATION_KEY, null)
            var active = false
            try {
                var list = send(RoomOutput.SCAN)
                while (list.getBoolean("scanning"))
                    list = send(RoomOutput.MORE, count = list.getStringArrayList("ids")?.size ?: 0)
                val id = list.getStringArrayList("ids").orEmpty().filter {
                    list.getString(it)?.substringBeforeLast('\n') == wanted
                }.singleOrNull() ?: error("Geen unieke ontvanger met deze naam")
                val pin = if (list.getBoolean("cast.$id")) {
                    val checked = send(RoomOutput.CHECK, id)
                    check(checked.getBoolean("known")) { "Geen bevestigde ontvanger" }
                    checkNotNull(checked.getString("fingerprint"))
                } else null
                log.appendLine(if (pin == null) "UPnP" else "Google Cast")
                for (station in listOf("sky", "radio10", "sky")) {
                    val start = SystemClock.elapsedRealtime()
                    runOnMainSync { player.setMediaItem(stations.single { it.id == station }.item()) }
                    if (!active) {
                        send(RoomOutput.SELECT, id, pin)
                        active = true
                    }
                    var first = -1L
                    var prev = ""
                    while (true) {
                        val elapsed = SystemClock.elapsedRealtime() - start
                        check(elapsed < 19_000) { "Geen bevestiging van de ontvanger" }
                        var extras = Bundle.EMPTY
                        var playing = false
                        var current: String? = null
                        runOnMainSync {
                            extras = player.sessionExtras
                            playing = player.playWhenReady
                            current = player.currentMediaItem?.mediaId
                        }
                        val error = extras.getString(RoomOutput.ERROR, "")
                        check(error.isEmpty()) { error }
                        val ready = extras.getBoolean(RoomOutput.READY)
                        val selected = extras.getString(RoomOutput.NAME) == wanted
                        val now = NowPlaying(extras)
                        val state = "$current output=$selected ready=$ready playing=$playing buffering=${now.buffering} filler=${now.filler}"
                        if (state != prev) log.appendLine("$elapsed ms $state")
                        prev = state
                        if (playing && current == station && selected && ready && !now.buffering) {
                            if (first < 0) first = elapsed
                            if (elapsed - first >= 2500) break
                        } else first = -1
                        SystemClock.sleep(120)
                    }
                }
            } finally {
                runOnMainSync { player.pause() }
                SystemClock.sleep(1800)
                runOnMainSync {
                    log.appendLine("paused=${!player.playWhenReady}")
                    if (original != null) stations.find { it.id == original }?.let { player.setMediaItem(it.item()) }
                }
                SystemClock.sleep(250)
                runOnMainSync { MediaController.releaseFuture(session) }
            }
        }
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "\n$log") })
    }
}
