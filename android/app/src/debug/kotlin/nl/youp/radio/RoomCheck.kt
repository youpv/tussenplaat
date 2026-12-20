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

/** Debug check for just the device list. Never select, inspect, play or log device names/addresses. */
@UnstableApi
class RoomCheck : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val log = StringBuilder()
        val result = runCatching {
            val context = targetContext
            check(context.canUseRoom()) { "Lokale netwerktoegang ontbreekt" }
            lateinit var connection: ListenableFuture<MediaController>
            runOnMainSync {
                connection = MediaController.Builder(context,
                    SessionToken(context, ComponentName(context, RadioService::class.java))).buildAsync()
            }
            try {
                val player = connection.get(6, TimeUnit.SECONDS)
                val start = SystemClock.elapsedRealtime()
                var count = 0
                var more = false
                do {
                    val request = Bundle().apply {
                        putString("action", if (more) RoomOutput.MORE else RoomOutput.SCAN)
                        putInt("count", count)
                    }
                    lateinit var response: ListenableFuture<SessionResult>
                    runOnMainSync { response = player.sendCustomCommand(roomCommand, request) }
                    val answer = response.get(18, TimeUnit.SECONDS)
                    check(answer.resultCode == SessionResult.RESULT_SUCCESS) { "Media3 ${answer.resultCode}" }
                    val data = answer.extras
                    val ids = data.getStringArrayList("ids").orEmpty()
                    val kinds = ids.map { data.getString(it, "").substringAfterLast('\n') }
                        .groupingBy { it }.eachCount()
                    count = ids.size
                    more = data.getBoolean("scanning")
                    val issue = data.getInt("issue")
                    log.appendLine("${SystemClock.elapsedRealtime() - start} ms, $count ontvangers $kinds")
                    if (issue != 0) log.appendLine(context.getString(issue))
                } while (more)
            } finally { runOnMainSync { MediaController.releaseFuture(connection) } }
        }
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "\n$log") })
    }
}
