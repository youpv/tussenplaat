package nl.youp.radio

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile

/** Run the real 10:57 broadcast through the APK's JNI decoder without opening an AudioTrack. */
class ReplayCheck : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val report = StringBuilder()
        val clip = File(targetContext.cacheDir, "campaign-test.mp3")
        val music = File(targetContext.cacheDir, "mix-test.mp3")
        val engine = NativeRadio("npo2")
        val result = runCatching {
            check(clip.length() == 330L * 24_000)
            targetContext.assets.open("impactmoderato.mp3").use { input ->
                music.outputStream().use { input.copyTo(it) }
            }
            check(engine.register(music.path, "Kevin MacLeod", "Impact Moderato", "pop", 1998, 100f, .47f, false))
            engine.configure(12, ads = true, news = false, talk = false)
            engine.connect(480)
            // Stress case: leave the erroneous song title in place for the whole clip.
            val title = "StreamTitle='Miss Montreal - Being alone at Christmas';".toByteArray()
            val wire = ByteArray(481 + 16 * ((title.size + 15) / 16))
            val output = ShortArray(1920)
            var elapsed = 0
            var began = -1
            var returned = -1
            var lastPosition = -1
            var count = 0
            DataInputStream(clip.inputStream().buffered()).use { input ->
                repeat(330 * 50) { frame ->
                    input.readFully(wire, 0, 480)
                    if (frame == 0) {
                        wire[480] = ((wire.size - 481) / 16).toByte()
                        title.copyInto(wire, 481)
                    } else wire[480] = 0
                    engine.feed(wire, if (frame == 0) wire.size else 481)
                    val samples = engine.render(output)
                    if (samples == 0 && elapsed == 0) return@repeat
                    check(samples == 960)
                    elapsed += 20
                    val now = engine.snapshot()
                    if (now.filler) {
                        check(returned < 0 && now.status == "Reclame overslaan")
                        if (began < 0) began = elapsed - now.elapsed
                        if (lastPosition < 0 || lastPosition > now.elapsed) {
                            if (lastPosition >= 0) check(lastPosition >= now.total - 20)
                            ++count
                        }
                        lastPosition = now.elapsed
                    } else if (began >= 0 && returned < 0) {
                        check(lastPosition >= 75_624 - 20)
                        // First radio sample during the 1.5 s return fade, within
                        // the resolution of one MP3 frame and one output buffer.
                        returned = elapsed - now.delay - 1500
                        report.appendLine("Extra delay ${now.delay} ms")
                    }
                }
            }
            report.appendLine("Ad 47556..256687 ms, entry fade at $began ms, return at $returned ms, $count songs")
            check(began in 46_500..46_806 && returned in 256_645..256_830 && count == 3)
            report.appendLine("Campaign + Ster OK, continuous 20 ms output, no speaker playback")
            check(!joinMidSpot(clip, music, false))
            check(joinMidSpot(clip, music, true))
            report.appendLine("Cold start inside the campaign: music from the first output buffer with history")
        }
        engine.close()
        music.delete()
        clip.delete()
        result.exceptionOrNull()?.let { report.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "\n$report") })
    }

    // Reuse the same 192 kbit/s clip for both inputs on device. The paired
    // host test also exercises a separate 96 kbit/s encoder and network offset.
    private fun joinMidSpot(clip: File, music: File, withHistory: Boolean): Boolean {
        val radio = NativeRadio("npo2")
        try {
            check(radio.register(music.path, "Kevin MacLeod", "Impact Moderato", "pop", 1998, 100f, .47f, false))
            radio.connect(0)
            RandomAccessFile(clip, "r").use { file ->
                if (withHistory) {
                    file.seek(1493L * 576)
                    radio.history(ByteArray(384 * 1024).also { file.readFully(it) })
                }
                file.seek(2080L * 576) // 49.92 s, over two seconds into the campaign
                val chunk = ByteArray(8192)
                repeat(63) {
                    file.readFully(chunk)
                    radio.feed(chunk, chunk.size)
                }
            }
            check(radio.render(ShortArray(1920)) == 960)
            return radio.snapshot().filler
        } finally {
            radio.close()
        }
    }
}
