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

        private val recording = Regex("https://open[.]spotify[.]com/(?:intl-[a-zA-Z-]+/)?track/([A-Za-z0-9]{22})(?:[?#].*)?")

        fun fromLink(link: String): String? =
            recording.matchEntire(link)?.let { "spotify:track:" + it.groupValues[1] }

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

/** The recordings that were picked, the last one at the end. Kept in memory only. */
internal class SpotifyHistory {
    private val played = ArrayDeque<String>()
    @get:Synchronized var artist = ""
        private set
    @Synchronized fun list() = played.toList()
    @Synchronized fun add(song: SpotifyChoice) {
        played.remove(song.uri)
        played.addLast(song.uri)
        while (played.size > 100) played.removeFirst()
        artist = song.artist
    }

    companion object {
        /** Every station continues, or each would start with the same song. */
        val shared = SpotifyHistory()
    }
}

internal class SpotifySelection(
    private val classical: Boolean,
    private val picked: SpotifyHistory = SpotifyHistory(),
    private val rank: (Array<SpotifyChoice>) -> IntArray,
) {
    @Volatile private var catalogue = emptyMap<String, SpotifyChoice>()
    @Volatile private var history = emptyList<BroadcastTrack>()
    private var found = emptyList<SpotifyChoice>()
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
        history = tracks
    }

    fun addResults(songs: List<SpotifyChoice>) {
        found = (songs + found).distinctBy { it.uri }.take(60)
    }

    fun clearResults() { found = emptyList() }

    val seed: String? get() = history.lastOrNull()?.artist

    // Recording ids in the public NPO playlist lead to new suggestions even
    // with an empty queue. Air time is an estimate, never the stop clock.
    fun discover(): List<SpotifyChoice> {
        val familiar = catalogue.values.filter { (it.style == "classical") == classical }
        val onAir = history.dropLast(6).asReversed().mapNotNull { track ->
            val uri = track.spotifyUri ?: return@mapNotNull null
            val length = (track.endMs - track.startMs).takeIf { it in 30_000..900_000 } ?: return@mapNotNull null
            SpotifyChoice(uri, track.artist, track.title, length.toInt())
        }
        return (familiar + found + onAir).distinctBy { it.uri }
    }

    fun ranked(current: ExternalTrack?, available: List<SpotifyChoice>): List<SpotifyChoice> {
        val recent = history.takeLast(6)
        // The same recording can occur in search and the queue. Keep the
        // working queue command and the service's style and year together,
        // including after Spotify has declined direct playback by id.
        val searched = found.associateBy { it.uri }
        val sources = available.groupBy { it.uri }
        val choices = sources.values.map { entries ->
            val item = entries.first()
            val recording = catalogue[item.uri] ?: searched[item.uri] ?: item
            val duration = item.durationMs.takeIf { it > 0 } ?: lengths[item.uri]
                ?: recording.durationMs.takeIf { it > 0 } ?: entries.lastOrNull { it.durationMs > 0 }?.durationMs ?: 0
            recording.copy(queueId = item.queueId, durationMs = duration)
        }.filter { song ->
            (song.style.isBlank() || song.style.equals("classical", true) == classical) &&
                (current == null || !song.matches(current)) &&
                recent.none { it.spotifyUri == song.uri || it.artist.equals(song.artist, true) &&
                    it.title.substringBefore(" - ").equals(song.title.substringBefore(" - "), true) }
        }
        if (choices.isEmpty()) return emptyList()
        // A guest may appear only in the queue or only in the search
        // result. Check all credits with the same rules, then keep one pick.
        val otherCredits = choices.flatMap { song ->
            sources.getValue(song.uri).mapNotNull { entry ->
                if (entry.artist == song.artist && entry.title == song.title) null
                else song.copy(artist = entry.artist, title = entry.title)
            }
        }
        val order = rank((choices + otherCredits).toTypedArray())
        val blocked = otherCredits.mapIndexedNotNull { index, song ->
            if (choices.size + index !in order) song.uri else null
        }.toSet()
        val eligible = order.filter { it < choices.size && choices[it].uri !in blocked }.map { choices[it] }
        val heard = picked.list()
        val fresh = eligible.filterNot { it.uri in heard }
        if (fresh.isNotEmpty()) return fresh.sortedBy { it.artist.equals(picked.artist, true) }
        // A direct selection can be refused, leaving only a short queue.
        // Reuse its least recent match only after exhausting the safe choices.
        return eligible.sortedBy { heard.indexOf(it.uri) }
    }

    /** A skip consumes a choice just like a start. Don't pick the same recording again. */
    fun choose(current: ExternalTrack?, available: List<SpotifyChoice>): SpotifyChoice? {
        val selected = ranked(current, available).firstOrNull() ?: return null
        picked.add(selected)
        return selected
    }
}
