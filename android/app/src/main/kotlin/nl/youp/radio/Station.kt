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
) {
    fun item() = MediaItem.Builder().setMediaId(id).setUri(stream).setMediaMetadata(
        MediaMetadata.Builder().setTitle(name).setIsBrowsable(false).setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            .setArtworkUri("android.resource://nl.youp.radio/$icon".toUri()).build()
    ).build()
}

internal data class BroadcastTrack(
    val artist: String, val title: String, val artwork: String,
    val startMs: Long, val endMs: Long,
)

internal val stations = listOf(
    Station("npo2", "NPO Radio 2", "https://icecast.omroep.nl/radio2-bb-mp3",
        "https://www.nporadio2.nl/api/tracks", ::npoTracks,
        R.drawable.ic_station,
        setOf("radio 2", "radio twee", "npo radio twee", "npo 2"),
        historyStream = "https://icecast.omroep.nl/radio2-sb-mp3",
        guide = Guide("https://www.nporadio2.nl/programmering", R.array.npo2_programmes, ::npoSchedule))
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
        for (i in 0 until minOf(12, data.length())) {
            val row = data.optJSONObject(i) ?: continue
            val artist = row.optString("artist").trim().take(180)
            val title = row.optString("title").trim().take(240)
            val start = timestamp(row.optString("startdatetime"))
            if (start == 0L || artist.isBlank() || title.isBlank()) continue
            val url = row.optString("image_url_400x400")
            add(BroadcastTrack(artist, title,
                url.takeIf { it.startsWith("https://npo-artistdb.b-cdn.net/") } ?: "",
                start, timestamp(row.optString("enddatetime"))))
        }
    }.sortedBy { it.startMs }
}

internal fun connection(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = 8_000
    readTimeout = 12_000
    useCaches = false
    setRequestProperty("User-Agent", "Radio/0.1 (Android)")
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
    }

    constructor(b: Bundle) : this(
        b.getString("artist").orEmpty(), b.getString("title").orEmpty(), b.getString("artwork").orEmpty(),
        b.getString("status").orEmpty(), b.getInt("delay"), b.getInt("buffered"),
        b.getInt("elapsed"), b.getInt("total"), b.getInt("librarySize"),
        b.getBoolean("filler"), b.getBoolean("pendingLive"), b.getBoolean("buffering", true)
    )
}
