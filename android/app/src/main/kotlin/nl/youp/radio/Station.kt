package nl.youp.radio

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

internal data class Station(
    val id: String,
    val name: String,
    val stream: String,
    val playlist: String,
    val parse: (String) -> List<BroadcastTrack>,
    val icon: Int,
    val aliases: Set<String>,
    val historyStream: String? = null,
    val guide: Guide? = null,
    val autoAds: Boolean = true,
    val newsAndTalk: Boolean = true,
    val tritonMount: String? = null,
) {
    fun item() = MediaItem.Builder().setMediaId(id).setUri(stream).setMediaMetadata(
        MediaMetadata.Builder().setTitle(name).setIsBrowsable(false).setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            // Car hosts cache artwork across installs. Resource ids can move on every build.
            .setArtworkUri("android.resource://${BuildConfig.APPLICATION_ID}/$icon?station=$id".toUri()).build()
    ).build()
}

internal data class BroadcastTrack(
    val artist: String, val title: String, val artwork: String,
    val startMs: Long, val endMs: Long,
    val spotifyUri: String? = null,
)

internal val stations = listOf(
    Station("npo2", "NPO Radio 2", "https://icecast.omroep.nl/radio2-bb-mp3",
        "https://www.nporadio2.nl/api/tracks", ::npoTracks,
        R.drawable.ic_station,
        setOf("radio 2", "radio twee", "npo radio twee", "npo 2"),
        historyStream = "https://icecast.omroep.nl/radio2-sb-mp3",
        guide = Guide("https://www.nporadio2.nl/programmering", R.array.npo2_programmes, ::npoSchedule)),
    Station("npo5", "NPO Radio 5", "https://icecast.omroep.nl/radio5-bb-mp3",
        "https://www.nporadio5.nl/api/tracks", ::npoTracks, R.drawable.ic_station_5,
        setOf("radio 5", "radio vijf", "npo radio vijf", "npo 5", "npo vijf"),
        historyStream = "https://icecast.omroep.nl/radio5-sb-mp3",
        guide = Guide("https://www.nporadio5.nl/programmering", null, ::npoSchedule),
        newsAndTalk = false),
    Station("klassiek", "NPO Klassiek", "https://icecast.omroep.nl/radio4-bb-mp3",
        "https://www.npoklassiek.nl/api/tracks", ::npoTracks, R.drawable.ic_station_klassiek,
        setOf("klassiek", "npo klassiek", "radio 4", "radio vier", "npo radio vier", "npo radio 4", "npo 4"),
        historyStream = "https://icecast.omroep.nl/radio4-sb-mp3", newsAndTalk = false),
    Station("radio10", "Radio 10", "https://playerservices.streamtheworld.com/api/livestream-redirect/RADIO10.mp3",
        "https://www.radio10.nl/playlist/radio-10", ::talpaTracks, R.drawable.ic_station_10,
        setOf("radio tien", "10", "tien"), newsAndTalk = false, tritonMount = "RADIO10"),
    Station("sky", "Sky Radio", "https://playerservices.streamtheworld.com/api/livestream-redirect/SKYRADIO.mp3",
        "https://www.skyradio.nl/playlist/sky-radio", ::talpaTracks, R.drawable.ic_station_sky,
        setOf("skyradio", "sky radio 101", "sky radio 101 fm", "sky 101 fm"), newsAndTalk = false, tritonMount = "SKYRADIO"),
)

internal fun stationForSearch(query: String): Station? {
    val text = query.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
    if (text.isBlank()) return stations.first()
    return stations.find { it.name.equals(text, true) || it.id == text || text in it.aliases }
}

internal fun npoTracks(json: String): List<BroadcastTrack> {
    fun timestamp(value: String) = runCatching {
        LocalDateTime.parse(value).atZone(ZoneId.of("Europe/Amsterdam")).toInstant().toEpochMilli()
    }.getOrDefault(0)
    val data = JSONObject(json).getJSONArray("data")
    return buildList {
        for (i in 0 until minOf(50, data.length())) {
            val row = data.optJSONObject(i) ?: continue
            val artist = row.optString("artist").takeUnless { row.isNull("artist") || it.isBlank() }
                .orEmpty().ifBlank { row.optString("composer_name", "") }.trim().take(180)
            val title = row.optString("title").trim().take(240)
            val start = timestamp(row.optString("startdatetime"))
            if (start == 0L || artist.isBlank() || title.isBlank()) continue
            val url = row.optString("image_url_400x400")
            add(BroadcastTrack(artist, title,
                url.takeIf { it.startsWith("https://npo-artistdb.b-cdn.net/") } ?: "",
                start, timestamp(row.optString("enddatetime")),
                SpotifyChoice.fromLink(row.optString("spotify_url"))))
        }
    }.sortedBy { it.startMs }
}

// Radio 10 and Sky Radio publish UTC starts interleaved with show headers, without a track duration.
// Never turn a gap in that list (e.g. news) into a made-up song ending.
internal fun talpaTracks(page: String): List<BroadcastTrack> {
    val batches = nextPageProps(page).getJSONArray("initialPlaylist")
    return buildList {
        for (i in 0 until minOf(3, batches.length())) {
            val batch = batches.optJSONArray(i) ?: continue
            for (j in 0 until minOf(100, batch.length())) {
                val row = batch.optJSONObject(j) ?: continue
                if (row.optString("type") != "playout") continue
                val track = row.optJSONObject("track") ?: continue
                val artist = track.optString("artistName", "").trim().take(180)
                val title = track.optString("title", "").trim().take(240)
                val start = runCatching { Instant.parse(row.optString("broadcastDate")).toEpochMilli() }
                    .getOrNull() ?: continue
                if (artist.isNotEmpty() && title.isNotEmpty())
                    add(BroadcastTrack(artist, title, "", start, 0))
            }
        }
    }.distinctBy { it.startMs }.sortedBy { it.startMs }.takeLast(12)
}

internal fun connection(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = 8_000
    readTimeout = 12_000
    useCaches = false
    setRequestProperty("User-Agent", "Radio/0.5 (Android)")
}

internal val Context.settings: SharedPreferences
    get() = getSharedPreferences("radio", Context.MODE_PRIVATE)

internal data class Options(
    val lookahead: Int, val ads: Boolean, val news: Boolean, val talk: Boolean,
) {
    constructor(prefs: SharedPreferences) : this(
        prefs.getInt("lookahead", 12).coerceIn(10, 15),
        prefs.getBoolean("ads", true),
        prefs.getBoolean("news", false),
        prefs.getBoolean("talk", false)
    )
}

internal fun duration(ms: Int) = String.format(Locale.ROOT, "%d:%02d", ms / 60_000, ms / 1000 % 60)

// Keep the full credit for selection and skip rules. A classical track
// can have a complete orchestra roster where the car shows one line.
internal fun Station.artistLabel(artist: String): String {
    if (id != "klassiek" || "]," !in artist) return artist
    val credits = artist.split("],")
    if (credits.size < 3) return artist.replace("],", "], ")
    return credits.take(2).joinToString(", ", postfix = " e.a.") { credit ->
        val name = credit.substringBefore(" [").trim()
        val pair = name.split(", ")
        if (pair.size == 2) pair.asReversed().joinToString(" ") else name
    }
}

internal data class NowPlaying(
    val artist: String = "",
    val title: String = "",
    val artwork: String = "",
    val status: String = "",
    val delay: Int = 0,
    val buffered: Int = 0,
    val elapsed: Int = 0,
    val total: Int = 0,
    val librarySize: Int = 0,
    val filler: Boolean = false,
    val pendingLive: Boolean = false,
    val buffering: Boolean = true,
    val spotify: Boolean = false,
) {
    fun asExtras() = Bundle().apply {
        putString("artist", artist)
        putString("title", title)
        putString("artwork", artwork)
        putString("status", status)
        putInt("delay", delay)
        putInt("buffered", buffered)
        putInt("elapsed", elapsed)
        putInt("total", total)
        putInt("librarySize", librarySize)
        putBoolean("filler", filler)
        putBoolean("pendingLive", pendingLive)
        putBoolean("buffering", buffering)
        putBoolean("spotify", spotify)
    }

    constructor(b: Bundle) : this(
        b.getString("artist").orEmpty(), b.getString("title").orEmpty(), b.getString("artwork").orEmpty(),
        b.getString("status").orEmpty(), b.getInt("delay"), b.getInt("buffered"),
        b.getInt("elapsed"), b.getInt("total"), b.getInt("librarySize"),
        b.getBoolean("filler"), b.getBoolean("pendingLive"), b.getBoolean("buffering", true), b.getBoolean("spotify")
    )
}
