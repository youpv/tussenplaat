package nl.youp.radio

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

internal data class Programme(val name: String, val startMs: Long = 0, val endMs: Long = 0)

internal data class Guide(
    val url: String,
    val catalogue: Int?,
    val parse: (String) -> List<Programme>,
)

internal fun nextPageProps(page: String): JSONObject {
    val json = page.substringAfter("id=\"__NEXT_DATA__\"", "").substringAfter('>').substringBefore("</script>")
    return JSONObject(json).getJSONObject("props").getJSONObject("pageProps")
}

internal fun npoSchedule(page: String): List<Programme> {
    val props = nextPageProps(page)
    val date = LocalDate.parse(props.getString("todayString"),
        DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT))
    val zone = ZoneId.of("Europe/Amsterdam")
    val slots = props.getJSONArray("programmes")
    require(slots.length() in 1..96)
    return List(slots.length()) { index ->
        val row = slots.getJSONObject(index)
        val name = row.getString("name").trim()
        require(name.length in 1..128)
        val times = row.getString("fromToTime").split(" - ")
        require(times.size == 2)
        val start = LocalTime.parse(times[0])
        val end = LocalTime.parse(times[1])
        require(end != start)
        val until = if (end < start) date.plusDays(1) else date
        Programme(name, date.atTime(start).atZone(zone).toInstant().toEpochMilli(),
            until.atTime(end).atZone(zone).toInstant().toEpochMilli())
    }.also { slots ->
        require(slots.zipWithNext().all { (left, right) -> left.endMs <= right.startMs })
    }
}

internal class ProgrammeGuide(context: Context, private val station: Station) {
    private val cache = context.getSharedPreferences("guide", Context.MODE_PRIVATE)
    private val settings = context.settings
    private val key = "skip.${station.id}"
    private val catalogue = station.guide?.catalogue?.let { context.resources.getStringArray(it).toList() }.orEmpty()
    var ignored: Set<String>
        get() = settings.getStringSet(key, emptySet()).orEmpty()
        set(value) { settings.edit { putStringSet(key, value.toSet()) } }

    fun schedule(): List<Programme> {
        val data = JSONArray(cache.getString(station.id, "[]"))
        return List(data.length()) { i ->
            val row = data.getJSONArray(i)
            Programme(row.getString(0), row.getLong(1), row.getLong(2))
        }
    }

    fun choices(now: Long): List<String> {
        val slots = schedule()
        val playing = slots.firstOrNull { now in it.startMs until it.endMs }?.name
        return (listOfNotNull(playing) + ignored.sorted() + catalogue + slots.map { it.name })
            .distinctBy { it.lowercase(Locale.ROOT) }
    }

    fun selected(now: Long = System.currentTimeMillis()): List<Programme> {
        val slots = schedule().takeIf { data -> data.any { now in it.startMs until it.endMs } }.orEmpty()
        return ignored.flatMap { name ->
            slots.filter { it.name.equals(name, ignoreCase = true) }.ifEmpty { listOf(Programme(name)) }
        }
    }

    fun refresh(now: Long) {
        val spec = station.guide ?: return
        val updated = cache.getLong("updated.${station.id}", 0)
        if (now - updated in 0 until 1_800_000 && schedule().any { now in it.startMs until it.endMs }) return
        val request = connection(spec.url)
        val slots = try {
            request.connectTimeout = 2_000
            request.readTimeout = 2_000
            request.inputStream.bufferedReader().use { spec.parse(it.readText()) }
        } finally {
            request.disconnect()
        }
        cacheDay(slots, now)
    }

    fun cacheDay(slots: List<Programme>, now: Long) {
        require(slots.any { now in it.startMs until it.endMs })
        val data = JSONArray()
        for (slot in slots) data.put(JSONArray().put(slot.name).put(slot.startMs).put(slot.endMs))
        cache.edit {
            putString(station.id, data.toString())
            putLong("updated.${station.id}", now)
        }
    }
}
