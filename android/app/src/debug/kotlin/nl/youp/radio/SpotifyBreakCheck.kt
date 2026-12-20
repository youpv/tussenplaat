package nl.youp.radio

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import java.io.DataInputStream
import java.io.File

/**
 * Accelerate the recorded input around the 10:57 campaign. The actual Spotify app
 * seeks to the last 15 seconds. Inspect the radio PCM without sending it to a speaker.
 */
class SpotifyBreakCheck : Instrumentation() {
    private var requested = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        requested = arguments?.getString("spotify") == "last15"
        start()
    }

    override fun onStart() {
        val report = StringBuilder()
        val clip = File(targetContext.cacheDir, "campaign-test.mp3")
        val radio = NativeRadio("npo2")
        var probe: SpotifyProbe? = null
        var control: MusicHandoff? = null
        val result = runCatching {
            check(requested && targetContext.settings.getBoolean(SPOTIFY_SOURCE, false))
            check(clip.length() == 330L * 24_000)
            val pcm = ShortArray(1920)
            radio.configure(12, ads = true, news = false, talk = false)
            radio.connect(0)
            var known = 0
            var requestedLength = 0
            var chosenLength = 0
            val selection = SpotifySelection(false) { rows ->
                known = rows.count { it.durationMs > 0 }
                requestedLength = radio.targetMs()
                radio.rank(rows).also { order ->
                    chosenLength = order.firstOrNull()?.let { rows[it].durationMs } ?: 0
                }
            }
            selection.load(targetContext.assets.open("spotify.tsv").reader())
            val queue = requireNotNull(ExternalSpotifySource(targetContext).session()).queue()
            selection.prepare(queue) { true }
            val focus = mutableListOf<Boolean>()
            var interrupted = false
            runOnMainSync {
                probe = SpotifyProbe(targetContext)
                control = MusicHandoff(radio, { focus.add(it) }, { interrupted = true }) {
                    ExternalPlayer.spotify(targetContext, it, null, selection::choose)
                }.apply { configure(true) }
            }
            val player = requireNotNull(control)
            val observer = requireNotNull(probe)
            var played = 0
            var received = 0
            val tail = ByteArray(22 * 24_000)
            DataInputStream(clip.inputStream().buffered()).use { input ->
                val packet = ByteArray(480)
                while (radio.externalRequest() == 0) {
                    input.readFully(packet)
                    radio.feed(packet, packet.size)
                    received += packet.size
                    played += radio.render(pcm) / 48
                    check(played < 48_000)
                }
                check(played in 46_500..46_850 && radio.snapshot().status == "Reclame overslaan")
                report.appendLine("Automatic campaign trigger at $played ms, no skip button")
                runOnMainSync { player.play() }
                val timeout = SystemClock.elapsedRealtime() + 4000
                while ((observer.startedAt == 0L || radio.externalRequest() != 0) &&
                    SystemClock.elapsedRealtime() < timeout) Thread.sleep(20)
                check(observer.startedAt > 0 && radio.externalRequest() == 0) { "Spotify did not start" }
                report.appendLine("Queue size ${queue.size}, known durations $known, target $requestedLength ms, selected $chosenLength ms")
                runOnMainSync { observer.seekToLastSeconds() }
                val rest = ByteArray(8192)
                while (received < 280 * 24_000) {
                    val count = minOf(rest.size, 280 * 24_000 - received)
                    input.readFully(rest, 0, count)
                    radio.feed(rest, count)
                    received += count
                }
                input.readFully(tail)
            }
            // The station has already resumed. The engine must retain its first
            // post-break sample while the selected track is still playing.
            var silence = 0
            var returned = -1
            var firstRadioAt = -1L
            val packet = ByteArray(480)
            val start = SystemClock.elapsedRealtime()
            for (step in 0 until 1100) {
                val wait = start + step * 20L - SystemClock.elapsedRealtime()
                if (wait > 0) Thread.sleep(wait)
                // Continue feeding at the playout rate. With a stopped socket
                // the displayed delay includes time waiting for the network.
                tail.copyInto(packet, 0, step * 480, (step + 1) * 480)
                radio.feed(packet, packet.size)
                received += packet.size
                check(radio.render(pcm) == 960)
                if (radio.lastReturnFrame() < 0 && step >= 40) {
                    check(pcm.all { it.toInt() == 0 }) { "Radio leaked under Spotify" }
                    silence += 20
                } else if (radio.lastReturnFrame() >= 0 && returned < 0) {
                    returned = (radio.lastReturnFrame() / 48).toInt()
                    firstRadioAt = SystemClock.elapsedRealtime() - observer.userSeekAt
                }
                if (observer.pausedAfterEnd > 0 && returned >= 0 && pcm.any { it.toInt() != 0 }) break
            }
            report.appendLine("Silent radio $silence ms. First return at $returned ms, $firstRadioAt ms after seek")
            check(returned in 256_687..256_830 && firstRadioAt >= 10_250L && silence > 8_000)
            check(!observer.safetyPause && observer.pausedAfterEnd - observer.userSeekAt >= 11_500L)
            check(known > 0 && requestedLength > 0 && chosenLength > 0)
            check(kotlin.math.abs(chosenLength - observer.duration) <= 500L)
            runOnMainSync { check(!interrupted && focus == listOf(true, false)) }
            report.appendLine("Automatic Spotify handoff and buffered return OK")
        }
        runOnMainSync {
            control?.pause()
            control?.close()
            probe?.done(report)
        }
        radio.close()
        clip.delete()
        result.exceptionOrNull()?.let { report.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "\n$report") })
    }
}
