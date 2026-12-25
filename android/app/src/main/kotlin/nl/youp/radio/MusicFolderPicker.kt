package nl.youp.radio

import android.content.ActivityNotFoundException
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.FileNotFoundException
import java.util.concurrent.Executor
import kotlin.math.roundToInt

internal class MusicFolderPicker(
    private val activity: ComponentActivity,
    private val io: Executor,
    private val folder: () -> MusicFolder,
    private val changed: () -> Unit,
) {
    private var busy = false
    private var ready = 0
    private var show: (() -> Unit)? = null
    private val choose = activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) process { update(tree, ::added) }
    }

    fun controls(column: LinearLayout, action: (String, () -> Unit) -> Button) {
        val status = TextView(activity).apply {
            val gap = (8 * resources.displayMetrics.density).roundToInt()
            setPadding(0, gap, 0, gap)
            textSize = 15f
            setTextColor(activity.getColor(R.color.muted))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        column.addView(status)
        val pick = action(activity.getString(R.string.music_folder_choose)) {
            try {
                choose.launch(folder().selected?.tree?.takeIf { folder().hasAccess(it) })
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(activity, R.string.music_folder_picker_missing, Toast.LENGTH_LONG).show()
            }
        }
        val refreshButton = action(activity.getString(R.string.music_folder_refresh)) { process { update(progress = ::added) } }
        val remove = action(activity.getString(R.string.music_folder_disconnect)) { process { disconnect() } }
        show = {
            val selected = folder().selected
            status.text = if (busy) reading() else summary(selected)
            pick.setText(if (selected == null) R.string.music_folder_choose else R.string.music_folder_replace)
            refreshButton.visibility = if (selected == null) View.GONE else View.VISIBLE
            remove.visibility = refreshButton.visibility
            pick.isEnabled = !busy
            refreshButton.isEnabled = !busy && selected != null && folder().hasAccess(selected.tree)
            remove.isEnabled = !busy
        }
        refresh()
    }

    private fun reading() = if (ready == 0) activity.getString(R.string.music_folder_reading)
        else activity.resources.getQuantityString(R.plurals.music_folder_progress, ready, ready)

    private fun added(count: Int) = activity.runOnUiThread {
        if (busy) {
            ready = count
            refresh()
        }
    }

    fun refresh() { show?.invoke() }
    fun dismiss() { show = null }

    private fun summary(selection: FolderSelection?): String = with(activity) {
        val spotify = settings.getBoolean(SPOTIFY_SOURCE, false) && hasMusicAccess()
        val messages = mutableListOf<String>()
        when {
            selection == null -> {
                messages.add(getString(R.string.music_folder_intro))
                if (spotify) messages.add(getString(R.string.music_folder_source))
            }
            !folder().hasAccess(selection.tree) -> messages.add(getString(R.string.music_folder_access))
            else -> {
                val count = selection.count
                messages.add(when {
                    count > 0 -> resources.getQuantityString(R.plurals.music_folder_ready, count, selection.name, count)
                    selection.found -> getString(R.string.music_folder_unplayable, selection.name)
                    else -> getString(R.string.music_folder_empty, selection.name)
                })
                if (selection.limited) messages.add(getString(R.string.music_folder_limit))
                if (spotify && count > 0) messages.add(getString(R.string.music_folder_spotify))
            }
        }
        messages.joinToString(" ")
    }

    private fun process(work: MusicFolder.() -> Unit) {
        if (busy) return
        busy = true
        ready = 0
        refresh()
        val source = folder()
        io.execute {
            val error = try {
                source.work()
                null
            } catch (_: SecurityException) {
                R.string.music_folder_access
            } catch (_: FileNotFoundException) {
                R.string.music_folder_access
            } catch (_: Exception) {
                R.string.music_folder_error
            }
            activity.runOnUiThread {
                busy = false
                if (!activity.isDestroyed) changed()
                if (error != null || show == null || source.selected == null) {
                    val text = when {
                        error != null -> activity.getString(error)
                        source.selected == null -> activity.getString(R.string.music_folder_disconnected)
                        else -> summary(source.selected)
                    }
                    Toast.makeText(activity.applicationContext, text, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
