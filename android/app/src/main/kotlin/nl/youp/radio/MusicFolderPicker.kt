package nl.youp.radio

import android.content.ActivityNotFoundException
import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import kotlin.math.roundToInt

/** The folder part of the settings. The work itself outlives this screen. */
internal class MusicFolderPicker(private val activity: ComponentActivity, private val sourceChanged: () -> Unit) {
    private val folder by lazy { MusicFolder.of(activity) }
    private var show: (() -> Unit)? = null
    private val changed: () -> Unit = { activity.runOnUiThread { if (show != null && !activity.isDestroyed) sourceChanged() } }
    private val choose = activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) folder.choose(tree)
    }

    fun controls(column: LinearLayout, action: (String, () -> Unit) -> Button) {
        val gap = (8 * activity.resources.displayMetrics.density).roundToInt()
        val status = TextView(activity).apply {
            setPadding(0, gap, 0, gap)
            textSize = 15f
            setTextColor(activity.getColor(R.color.muted))
        }
        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = ColorStateList.valueOf(activity.getColor(R.color.accent))
            indeterminateTintList = progressTintList
        }
        column.addView(status)
        column.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val pick = action(activity.getString(R.string.music_folder_choose)) {
            try {
                choose.launch(MusicFolder.startAt(folder.selected?.tree?.takeIf(folder::hasAccess)))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(activity, R.string.music_folder_picker_missing, Toast.LENGTH_LONG).show()
            }
        }
        val remove = action(activity.getString(R.string.music_folder_disconnect)) { folder.disconnect() }
        show = {
            val selected = folder.selected
            val state = folder.state
            status.text = summary(selected, state)
            // Announce the start and the result, not every song in between.
            status.accessibilityLiveRegion = if (state.busy && state.done > 0) View.ACCESSIBILITY_LIVE_REGION_NONE
                else View.ACCESSIBILITY_LIVE_REGION_POLITE
            progress.visibility = if (state.busy) View.VISIBLE else View.GONE
            progress.isIndeterminate = state.found == 0
            progress.max = state.found
            progress.progress = state.done
            pick.setText(if (selected == null) R.string.music_folder_choose else R.string.music_folder_replace)
            remove.visibility = if (selected == null) View.GONE else View.VISIBLE
        }
        folder.listen(changed)
        folder.refresh()
        refresh()
    }

    fun refresh() { show?.invoke() }
    fun dismiss() {
        show = null
        folder.ignore(changed)
    }

    private fun summary(selection: FolderSelection?, state: FolderState): String = with(activity) {
        val spotify = settings.getBoolean(SPOTIFY_SOURCE, false) && hasMusicAccess()
        val messages = mutableListOf<String>()
        when {
            state.noAccess -> messages.add(getString(R.string.music_folder_access))
            state.failed -> messages.add(getString(R.string.music_folder_error))
            state.busy && state.found == 0 -> messages.add(getString(R.string.music_folder_searching))
            state.busy -> messages.add(getString(R.string.music_folder_progress, state.done, state.found))
            selection == null -> {
                messages.add(getString(R.string.music_folder_intro))
                if (spotify) messages.add(getString(R.string.music_folder_source))
            }
            state.ready > 0 -> {
                // Without the copies of the same song that the files can include.
                val count = folder.songs.size
                messages.add(resources.getQuantityString(R.plurals.music_folder_ready, count, selection.name, count))
                messages.add(getString(if (state.limited) R.string.music_folder_limit else R.string.music_folder_new))
                if (state.unsuitable > 0)
                    messages.add(resources.getQuantityString(R.plurals.music_folder_skipped, state.unsuitable, state.unsuitable))
                if (spotify) messages.add(getString(R.string.music_folder_spotify))
            }
            state.unsuitable > 0 -> messages.add(getString(R.string.music_folder_unsuitable, selection.name))
            else -> messages.add(getString(R.string.music_folder_empty, selection.name))
        }
        messages.joinToString(" ")
    }
}
