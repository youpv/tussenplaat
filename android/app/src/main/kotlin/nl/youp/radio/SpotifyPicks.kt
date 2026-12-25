package nl.youp.radio

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import java.util.concurrent.Executor
import kotlin.math.roundToInt

internal val picksCommand = SessionCommand("nl.youp.radio.PICKS", Bundle.EMPTY)

/** Only the app's own controller gets this answer. Never send the listener's queue. */
internal fun SpotifySelection.suggestions(artist: String, title: String): Bundle {
    val now = ExternalTrack("", title, artist, null, null)
    val entries = ranked(now, discover()).take(160)
    return Bundle().apply {
        putInt("count", entries.size)
        entries.forEachIndexed { index, song ->
            putBundle(index.toString(), Bundle().apply {
                putString("title", song.title)
                putString("artist", song.artist)
                putString("uri", song.uri)
                putInt("length", song.durationMs)
                putInt("era", song.era)
                putInt("tempo", song.bpm)
            })
        }
    }
}

internal class SpotifyPicks(private val activity: Activity, private val io: Executor) {
    private var dialog: AlertDialog? = null

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    fun show(controller: MediaController, station: Station) {
        dismiss()
        fun dp(n: Int) = (n * activity.resources.displayMetrics.density).roundToInt()
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), 0)
        }
        val hint = TextView(activity).apply {
            setText(R.string.picks_loading)
            setTextColor(activity.getColor(R.color.muted))
            textSize = 15f
        }
        val search = EditText(activity).apply {
            setSingleLine()
            setHint(R.string.picks_search)
            textSize = 16f
        }
        val list = ListView(activity)
        column.addView(hint)
        column.addView(search, ViewGroup.LayoutParams.MATCH_PARENT, dp(54))
        column.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(350)))
        val window = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.picks_station, station.name))
            .setView(column)
            .setNegativeButton(R.string.picks_close, null)
            .create()
        dialog = window
        window.show()

        fun display(data: Bundle) {
            if (dialog !== window || !window.isShowing) return
            val entries = List(data.getInt("count")) { data.getBundle(it.toString())!! }
            hint.setText(if (entries.isEmpty()) R.string.picks_missing else R.string.picks_hint)
            val adapter = Choices(entries)
            list.adapter = adapter
            search.doAfterTextChanged { adapter.filter(it?.toString().orEmpty().trim()) }
            list.onItemClickListener = AdapterView.OnItemClickListener { _, _, index, _ ->
                val uri = adapter.getItem(index).getString("uri") ?: return@OnItemClickListener
                val open = Intent(Intent.ACTION_VIEW, uri.toUri()).setPackage(SPOTIFY_PACKAGE)
                try {
                    if (open.resolveActivity(activity.packageManager) == null) throw ActivityNotFoundException()
                    if (controller.playWhenReady) controller.pause()
                    activity.startActivity(open)
                    dismiss()
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(activity, R.string.spotify_missing, Toast.LENGTH_SHORT).show()
                }
            }
        }

        val result = controller.sendCustomCommand(picksCommand, Bundle.EMPTY)
        result.addListener({
            if (dialog !== window || !window.isShowing) return@addListener
            val data = runCatching { result.get().extras }.getOrNull()
            if (data != null && data.getInt("count") > 0) display(data)
            else io.execute {
                // A station can be selected before the streaming engine exists.
                // Rank the built-in choices with its default music profile.
                val defaults = runCatching {
                    val radio = NativeRadio(station.id)
                    try {
                        radio.skippedSongs(activity.settings)
                        val selection = SpotifySelection(station.id == "klassiek", rank = radio::rank)
                        selection.load(activity.assets.open("spotify.tsv").reader())
                        selection.suggestions("", "")
                    } finally { radio.close() }
                }.getOrElse { Bundle.EMPTY }
                activity.runOnUiThread { display(defaults) }
            }
        }, activity.mainExecutor)
    }

    private inner class Choices(private val entries: List<Bundle>) : BaseAdapter() {
        private var shown = entries

        fun filter(query: String) {
            shown = entries.filter {
                it.getString("title", "").contains(query, true) ||
                    it.getString("artist", "").contains(query, true)
            }
            notifyDataSetChanged()
        }

        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val row = getItem(position)
            val seconds = duration(row.getInt("length"))
            val tempo = row.getInt("tempo")
            val era = row.getInt("era")
            val details = listOfNotNull(row.getString("artist"), if (tempo == 0) "± $seconds" else seconds,
                era.takeIf { it > 0 }?.toString(), tempo.takeIf { it > 0 }?.let { "$it BPM" }).joinToString(" · ")
            val view = recycled ?: activity.layoutInflater.inflate(android.R.layout.simple_list_item_2, parent, false)
            view.findViewById<TextView>(android.R.id.text1).apply {
                gravity = Gravity.CENTER_VERTICAL
                text = row.getString("title")
            }
            view.findViewById<TextView>(android.R.id.text2).text = details
            return view
        }
    }
}
