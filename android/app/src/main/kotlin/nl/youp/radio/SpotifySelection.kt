package nl.youp.radio

import java.io.Reader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

// Only public recording metadata, no account, cookies, audio or playback URLs.
// The private queue and the recording ids are never saved to disk.
internal fun spotifyDuration(page: String, uri: String): Int? {
    val entity = nextPageProps(page).getJSONObject("state").getJSONObject("data").getJSONObject("entity")
    if (entity.optString("type") != "track" || entity.optString("uri") != uri) return null
    return entity.optInt("duration").takeIf { it in 30_000..900_000 }
}

/** A recording, not an audio file. Spotify resolves the URI on the phone. */
internal data class SpotifyChoice(
    val uri: String, val artist: String, val title: String, val durationMs: Int,
    val bpm: Int = 0, val style: String = "", val era: Int = 0, val energy: Float = -1f,
    val queueId: Long = -1,
) {
    fun matches(track: ExternalTrack): Boolean {
        if (uri == track.key || uri.substringAfterLast(':') == track.key) return true
        // Android occasionally omits the media id or relinks a regional edition.
        return artist.equals(track.artist?.substringBefore(", "), true) &&
            title.substringBefore(" - ").equals(track.title?.substringBefore(" - "), true)
    }

    companion object {
        val trackUri = Regex("spotify:track:[A-Za-z0-9]{22}")

        fun read(input: Reader): List<SpotifyChoice> = input.buffered().useLines { rows ->
            rows.drop(1).map { row ->
                val f = row.split('\t')
                require(f.size == 8 && trackUri.matches(f[0]) && f[1].isNotBlank() && f[2].isNotBlank())
                SpotifyChoice(f[0], f[1], f[2], f[3].toInt(), f[4].toInt(), f[5], f[6].toInt(), f[7].toFloat()).apply {
                    require(durationMs in 30_000..900_000 && bpm in 40..200 && energy in 0f..1f)
                    require(era in 1900..2100 || (era == 0 && style == "classical"))
                }
            }.toList()
        }
    }
}

internal class SpotifySelection(private val classical: Boolean, private val rank: (Array<SpotifyChoice>) -> IntArray) {
    @Volatile private var catalogue = emptyMap<String, SpotifyChoice>()
    @Volatile private var recentlyOnAir = emptyList<BroadcastTrack>()
    private val played = ArrayDeque<String>()
    private val loading = AtomicBoolean()

    companion object {
        // The same queue follows the listener across station switches.
        private val lengths = ConcurrentHashMap<String, Int>()
    }

    /** Queue items on the Samsung have titles and ids but no durations.
     *  Never hold the audio thread or a media controller while finding them. */
    fun prepare(queue: List<SpotifyChoice>, enabled: () -> Boolean) {
        if (!loading.compareAndSet(false, true)) return
        try {
            if (lengths.size > 96) lengths.keys.retainAll(queue.map { it.uri }.toSet())
            for (item in queue) {
                if (!enabled() || Thread.currentThread().isInterrupted) return
                if (item.durationMs > 0 || item.uri in catalogue || lengths.containsKey(item.uri)) continue
                val id = item.uri.substringAfterLast(':')
                val request = connection("https://open.spotify.com/embed/track/$id")
                try {
                    request.connectTimeout = 2_500
                    request.readTimeout = 2_500
                    request.instanceFollowRedirects = false
                    when (request.responseCode) {
                        200 -> Unit
                        404, 410, 451 -> continue // Only this recording is unavailable.
                        else -> return // In particular, stop on a rate limit.
                    }
                    val page = request.inputStream.bufferedReader().use { it.readText() }
                    spotifyDuration(page, item.uri)?.let { lengths[item.uri] = it }
                } catch (_: java.io.IOException) {
                    return
                } catch (_: org.json.JSONException) {
                    // A missing entity for this edition says nothing about the next track.
                    continue
                } finally {
                    request.disconnect()
                }
            }
        } finally {
            loading.set(false)
        }
    }

    fun load(input: Reader) {
        catalogue = SpotifyChoice.read(input).associateBy { it.uri }
    }

    fun onAir(tracks: List<BroadcastTrack>) {
        recentlyOnAir = tracks.takeLast(6)
    }

    /** A skip consumes a choice just like a start. Don't pick the same recording again. */
    fun choose(current: ExternalTrack?, queue: List<SpotifyChoice>): SpotifyChoice? {
        val recent = recentlyOnAir
        val choices = queue.map { item ->
            catalogue[item.uri]?.copy(queueId = item.queueId)
                ?: lengths[item.uri]?.let { item.copy(durationMs = it) } ?: item
        }.filter { song ->
            (song.style.isBlank() || (song.style == "classical") == classical) &&
            (current == null || !song.matches(current)) && song.uri !in played &&
                recent.none { it.artist.equals(song.artist, true) &&
                    it.title.substringBefore(" - ").equals(song.title.substringBefore(" - "), true) }
        }.toTypedArray()
        if (choices.isEmpty()) return null
        val index = rank(choices).firstOrNull() ?: return null
        return choices[index].also {
            played.addLast(it.uri)
            if (played.size > minOf(30, queue.size / 2)) played.removeFirst()
        }
    }
}
