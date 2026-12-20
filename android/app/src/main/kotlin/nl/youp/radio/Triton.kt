package nl.youp.radio

import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException

/** One sideband per MP3 connection. Timestamps start at the first byte, including the opening burst. */
internal class Triton(
    private val mount: String,
    private val title: (String, Int, Int, Long) -> Unit,
    private val preRoll: (Int) -> Unit,
    private val metadata: (BroadcastTrack) -> Unit,
) {
    val session = UUID.randomUUID()
    @Volatile var unsupported = false
        private set
    @Volatile private var closed = false
    @Volatile private var request: HttpURLConnection? = null
    private var worker: Future<*>? = null
    private var bytes = 0L
    private data class Cue(val at: Long, val track: BroadcastTrack?, val preRollMs: Int = 0,
                           val spotMs: Int = 0, val spotStartMs: Long = 0)
    private val pending = ArrayDeque<Cue>()

    fun endpoint(audio: URL): String? {
        if (audio.protocol != "https" || !audio.host.endsWith(".live.streamtheworld.com") ||
            audio.port != -1 && audio.port != 443) return null
        return "https://${audio.host}/${mount}_SBM?sbmid=$session"
    }

    fun start(audio: URL, workers: ExecutorService) {
        val url = endpoint(audio)
        if (url == null) {
            unsupported = true
            return
        }
        try {
            worker = workers.submit { listen(url) }
        } catch (_: RejectedExecutionException) {
            // The station was closed during the audio redirect.
        }
    }

    private fun listen(url: String) {
        var retry = 1_000L
        var connected = false
        while (!closed) {
            val socket = connection(url)
            request = socket
            try {
                if (closed) return
                socket.instanceFollowRedirects = false
                socket.readTimeout = 360_000 // A whole song can pass between events.
                socket.setRequestProperty("Accept", "text/event-stream")
                socket.setRequestProperty("Accept-Encoding", "identity")
                val status = socket.responseCode
                if (status == 200 && socket.contentType?.startsWith("text/event-stream") == true) {
                    connected = true
                    socket.inputStream.bufferedReader().use(::readEvents)
                } else if (!connected && status in 200..499 && status != 429) {
                    unsupported = true
                    return
                }
            } catch (_: IOException) {
                // A lost sideband can reconnect to the same playing MP3.
            } finally {
                request = null
                socket.disconnect()
            }
            if (closed) return
            if (!connected && retry >= 4_000) {
                unsupported = true
                return
            }
            Thread.sleep(retry)
            retry = minOf(30_000L, retry * 2)
        }
    }

    fun close() {
        synchronized(this) { closed = true }
        worker?.cancel(true)
        request?.disconnect()
    }

    internal fun readEvents(reader: BufferedReader) {
        val data = StringBuilder()
        while (!closed) {
            val line = reader.readLine() ?: return
            if (line.startsWith("data:")) {
                if (line.length + data.length > 65_536) throw IOException()
                data.append(line, 5, line.length).append('\n')
            } else if (line.isEmpty() && data.isNotEmpty()) {
                try {
                    cue(JSONObject(data.toString()))?.let(::enqueue)
                } catch (_: JSONException) {
                    // Ignore a malformed event without losing the next song.
                }
                data.clear()
            }
        }
    }

    private fun cue(event: JSONObject): Cue? {
        if (event.optString("type") != "onCuePoint") return null
        val at = when (val time = event.opt("timestamp")) {
            is Int -> time.toLong()
            is Long -> time
            else -> return null
        }
        if (at < 0) return null
        val p = event.optJSONObject("parameters") ?: return null
        val name = event.optString("name")
        val category = p.optString("stwcueCategory")
        if (name == "ad" && p.optString("ad_type") == "break") {
            if (category == "COMMERCIAL") {
                val duration = p.optString("cue_time_duration").trim().toIntOrNull()?.takeIf { it in 1..120_000 }
                val start = p.optString("cue_time_start").trim().toLongOrNull()
                    ?.takeIf { it in 1_000_000_000_000L..4_000_000_000_000L }
                return Cue(at, null, spotMs = duration ?: 0, spotStartMs = start ?: 0)
            }
            // Individual stream starts have no stwcueCategory or station jingle.
            if (at == 0L && category.isEmpty() && p.optString("cue_title") == "Advertisement") {
                val duration = p.optString("cue_time_duration").trim().toIntOrNull() ?: return null
                if (duration in 1..120_000) return Cue(at, null, duration)
            }
            return null
        }
        if (name != "track" || category == "COMMERCIAL") return null
        val artist = (p.opt("track_artist_name") as? String)?.trim()?.take(180) ?: return null
        val title = (p.opt("cue_title") as? String)?.trim()?.take(240) ?: return null
        val start = p.optString("cue_time_start").trim().toLongOrNull() ?: return null
        if (artist.isEmpty() || title.isEmpty() || start !in 1_000_000_000_000L..4_000_000_000_000L) return null
        val duration = p.optLong("cue_time_duration")
        val end = if (duration in 1..3_600_000L) start + duration else 0L
        return Cue(at, BroadcastTrack(artist, title, "", start, end))
    }

    // A cue can arrive before its audio, or during a quiet socket after the burst.
    // Keep decoding and the byte count together so both paths see the same write head.
    @Synchronized fun audio(count: Int, feed: () -> Unit) {
        feed()
        bytes += count
        dispatch()
    }

    @Synchronized private fun enqueue(cue: Cue) {
        if (closed || pending.size >= 64) return
        pending.addLast(cue)
        dispatch()
    }

    private fun dispatch() {
        // Mp3::decode waits for 4096 bytes. The engine ignores titles before that first frame.
        if (bytes < 4096) return
        val head = bytes / 16 // 128 kbit/s
        while (pending.isNotEmpty() && pending.first().at <= head) {
            val cue = pending.removeFirst()
            if (cue.preRollMs > 0) {
                preRoll(cue.preRollMs)
                continue
            }
            val track = cue.track
            if (track != null) metadata(track)
            val behind = head - cue.at
            if (behind <= 60_000)
                title(if (track == null) "" else "${track.artist} - ${track.title}", behind.toInt(), cue.spotMs, cue.spotStartMs)
        }
    }
}
