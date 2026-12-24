package nl.youp.radio

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.view.View
import android.widget.Button
import androidx.core.content.edit

internal const val SKIPPED_SONGS = "skipped_songs"

internal const val SKIP_BANDS_IL = "skip_bands_il"
private const val SKIPPED_ARTISTS = "skipped_artists"
// The starting list. Versions up to 0.8.3 kept one switch for each of these.
private val firstArtists = mapOf(
    "skip_ella_langley" to "Ella Langley",
    "skip_ed_sheeran" to "Ed Sheeran",
    "skip_taylor_swift" to "Taylor Swift",
    "skip_alex_warren" to "Alex Warren",
    "skip_stella_lefty" to "Stella Lefty",
)

internal fun SharedPreferences.skippedArtists(): List<String> =
    getString(SKIPPED_ARTISTS, null)?.lines()?.filter(String::isNotBlank)
        ?: firstArtists.filterKeys { getBoolean(it, true) }.values.toList()

internal fun SharedPreferences.saveArtists(names: List<String>) = edit {
    putString(SKIPPED_ARTISTS, names.map { it.replace('\n', ' ').trim() }.distinctBy { it.lowercase() }.take(100).joinToString("\n"))
}

// A skip is always one-off until the listener explicitly saves the artist and title.
internal data class SkippedSong(val artist: String, val title: String) {
    companion object {
        fun from(artist: String, title: String): SkippedSong? {
            val a = artist.trim()
            val t = title.trim()
            if (a.length !in 1..180 || t.length !in 1..240 || '\n' in a || '\n' in t) return null
            return SkippedSong(a, t)
        }
    }
}

internal fun SharedPreferences.skippedSongs(): List<SkippedSong> =
    getStringSet(SKIPPED_SONGS, null).orEmpty().mapNotNull { item ->
        SkippedSong.from(item.substringBefore('\n'), item.substringAfter('\n', ""))
    }.sortedBy { it.artist.lowercase() }

internal fun SharedPreferences.saveSkipped(songs: List<SkippedSong>) {
    edit { putStringSet(SKIPPED_SONGS, songs.map { it.artist + "\n" + it.title }.toSet()) }
}

internal fun NativeRadio.skippedSongs(settings: SharedPreferences) {
    val songs = settings.skippedSongs().flatMap { listOf(it.artist, it.title) }.toTypedArray()
    avoid(songs, settings.skippedArtists().toTypedArray(), settings.getBoolean(SKIP_BANDS_IL, true))
}

internal class SkipOffer(private val activity: Activity) {
    private val action = activity.findViewById<Button>(R.id.remember_skip)
    private val discover = activity.findViewById<Button>(R.id.picks)
    private val hide = Runnable {
        action.visibility = View.GONE
        discover.visibility = View.VISIBLE
    }

    fun show(playing: NowPlaying) {
        clear()
        if (playing.buffering || playing.filler && !playing.spotify || stations.any { it.name == playing.artist }) return
        val song = SkippedSong.from(playing.artist, playing.title) ?: return
        fun display(saved: Boolean) {
            action.removeCallbacks(hide)
            action.text = activity.getString(if (saved) R.string.undo_skip else R.string.remember_skip, song.title)
            action.setOnClickListener {
                val list = activity.settings.skippedSongs()
                activity.settings.saveSkipped(if (saved) list - song else list + song)
                display(!saved)
            }
            discover.visibility = View.GONE
            action.visibility = View.VISIBLE
            action.postDelayed(hide, 10_000)
        }
        display(song in activity.settings.skippedSongs())
    }

    fun clear() {
        action.removeCallbacks(hide)
        hide.run()
    }

    fun manage(button: Button) {
        fun update() {
            val count = activity.settings.skippedSongs().size
            button.text = activity.getString(R.string.skipped_songs, count)
            button.visibility = if (count == 0) View.GONE else View.VISIBLE
        }
        update()
        button.setOnClickListener {
            val songs = activity.settings.skippedSongs()
            val keep = BooleanArray(songs.size) { true }
            val names = songs.map { it.artist + " · " + it.title }.toTypedArray()
            AlertDialog.Builder(activity)
                .setTitle(R.string.skip_selection)
                .setMultiChoiceItems(names, keep) { _, i, checked -> keep[i] = checked }
                .setPositiveButton(R.string.skip_save) { _, _ ->
                    clear()
                    activity.settings.saveSkipped(songs.filterIndexed { i, _ -> keep[i] })
                    update()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }
}
