package nl.youp.radio

import android.app.Activity
import android.app.Instrumentation
import android.media.AudioAttributes
import android.os.Bundle
import java.io.File

/** Exercise the real network, guide and decoder. No speaker, focus claim or saved preferences. */
class ProgrammeCheck : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val report = StringBuilder()
        val station = stations.first()
        val guide = requireNotNull(station.guide)
        val radio = NativeRadio(station.id)
        val local = File(targetContext.cacheDir, "programme-test.mp3")
        val result = runCatching {
            val focus = playbackFocus({}, {}, {}, {})
            check(!focus.willPauseWhenDucked())
            check(focus.audioAttributes.contentType == AudioAttributes.CONTENT_TYPE_MUSIC)
            report.appendLine("Focus request permits notification ducking")
            val request = connection(guide.url)
            val shows = try {
                request.inputStream.bufferedReader().use { guide.parse(it.readText()) }
            } finally {
                request.disconnect()
            }
            val at = System.currentTimeMillis() - 12_000
            val current = shows.single { at in it.startMs until it.endMs }
            targetContext.assets.open("impactmoderato.mp3").use { input ->
                local.outputStream().use { input.copyTo(it) }
            }
            check(radio.register(local.path, "Kevin MacLeod", "Impact Moderato", "pop", 1998, 100f, .47f, false))
            radio.configure(12, ads = false, news = false, talk = false)
            radio.programmes(arrayOf(current))
            val stream = connection(station.stream)
            try {
                stream.setRequestProperty("Icy-MetaData", "1")
                stream.inputStream.use { input ->
                    radio.connect(stream.getHeaderFieldInt("icy-metaint", 0))
                    val chunk = ByteArray(8192)
                    var received = 0
                    while (received < 480_000) {
                        val n = input.read(chunk)
                        check(n > 0)
                        radio.feed(chunk, n)
                        received += n
                    }
                }
            } finally {
                stream.disconnect()
            }
            val pcm = ShortArray(1920)
            check(radio.render(pcm) == 960)
            val first = radio.snapshot()
            check(first.filler && first.status == "${current.name} overslaan")
            report.appendLine("${current.name} -> ${first.title} from first 20 ms, all other filters off")
            radio.programmes(emptyArray())
            repeat(50) { check(radio.render(pcm) == 960) }
            val next = radio.snapshot()
            check(next.filler && next.elapsed == first.elapsed + 1000)
            report.appendLine("Unchecking keeps the same song playing. No speaker playback")
        }
        radio.close()
        local.delete()
        result.exceptionOrNull()?.let { report.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "\n$report") })
    }
}
