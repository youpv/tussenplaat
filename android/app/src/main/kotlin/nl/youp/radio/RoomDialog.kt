package nl.youp.radio

import android.Manifest
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult

@UnstableApi
internal class RoomDialog(
    private val activity: ComponentActivity,
    private val controller: () -> MediaController?,
) {
    private var dialog: AlertDialog? = null
    private var searching = false
    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) search() else inform(R.string.room_permission)
    }

    private val extras get() = controller()?.sessionExtras ?: Bundle.EMPTY

    fun show() {
        val name = extras.getString(RoomOutput.NAME, "")
        if (name.isEmpty()) search()
        else if (extras.getBoolean(RoomOutput.AFTER_SONG)) {
            open(AlertDialog.Builder(activity).setTitle(name).setMessage(R.string.room_waiting_hint)
                .setPositiveButton(R.string.room_now) { _, _ -> send(RoomOutput.CAST_NOW) }
                .setNegativeButton(R.string.room_cancel_cast) { _, _ -> send(RoomOutput.STOP) })
        } else open(AlertDialog.Builder(activity).setTitle(name).setMessage(R.string.room_stop_hint)
            .setPositiveButton(R.string.room_stop) { _, _ -> send(RoomOutput.STOP) }
            .setNeutralButton(R.string.room_choose) { _, _ -> search() }
            .setNegativeButton(R.string.room_cancel, null))
    }

    fun render(icon: ImageButton, state: TextView): Boolean {
        val name = extras.getString(RoomOutput.NAME, "")
        val error = extras.getString(RoomOutput.ERROR, "")
        val active = name.isNotEmpty()
        icon.isEnabled = controller() != null
        icon.isSelected = active
        icon.imageTintList = ColorStateList.valueOf(activity.getColor(if (active) R.color.accent else R.color.ink))
        val label = when {
            error.isNotEmpty() || !active -> error
            extras.getBoolean(RoomOutput.AFTER_SONG) -> activity.getString(R.string.room_after_label, name)
            controller()?.playWhenReady != true -> activity.getString(R.string.room_paused, name)
            extras.getBoolean(RoomOutput.READY) -> activity.getString(R.string.room_active, name)
            else -> activity.getString(R.string.room_connecting, name)
        }
        icon.contentDescription = if (active) label else activity.getString(R.string.room)
        state.text = label
        state.visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
        return active
    }

    private fun send(action: String, id: String = "", pin: String? = null, count: Int = 0,
                     afterSong: Boolean? = null, complete: ((Bundle) -> Unit)? = null) {
        val player = controller() ?: return
        val window = dialog
        val command = player.sendCustomCommand(roomCommand, Bundle().apply {
            putString("action", action)
            putInt("count", count)
            putString("id", id)
            putString("fingerprint", pin)
            if (afterSong != null) putBoolean(RoomOutput.AFTER_SONG, afterSong)
        })
        command.addListener({
            if (player !== controller() || activity.isFinishing || activity.isDestroyed) return@addListener
            if (complete != null && window?.isShowing != true) return@addListener
            val result = runCatching { command.get() }.getOrNull()
            when (result?.resultCode) {
                SessionResult.RESULT_SUCCESS -> if (action == RoomOutput.SELECT && result.extras.getBoolean(RoomOutput.ASK_TIMING)) {
                    chooseTiming { wait -> send(action, id, pin, afterSong = wait) }
                } else complete?.invoke(result.extras)
                SessionError.ERROR_PERMISSION_DENIED -> inform(R.string.room_permission)
                else -> inform(if (action == RoomOutput.SCAN || action == RoomOutput.MORE)
                    R.string.room_search_failed else R.string.room_failed)
            }
        }, activity.mainExecutor)
    }

    private fun search() {
        if (Build.VERSION.SDK_INT >= 37 && !activity.canUseRoom()) {
            permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            return
        }
        val adapter = android.widget.ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1)
        val info = TextView(activity).apply {
            setText(R.string.room_wait)
            setTextColor(activity.getColor(R.color.ink))
            val pad = (resources.displayMetrics.density * 20).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        var result = Bundle.EMPTY
        val list = ListView(activity).apply {
            this.adapter = adapter
            setOnItemClickListener { _, _, index, _ ->
                val id = result.getStringArrayList("ids")?.getOrNull(index) ?: return@setOnItemClickListener
                if (result.getBoolean("cast.$id")) verify(id, result.getString(id, ""))
                else { dismiss(); send(RoomOutput.SELECT, id) }
            }
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(info)
            addView(list)
        }
        open(AlertDialog.Builder(activity).setTitle(R.string.room).setView(body)
            .setNegativeButton(R.string.room_cancel, null)
            .setNeutralButton(R.string.room_again) { _, _ -> search() })
        val picker = checkNotNull(dialog)
        val retry = picker.getButton(AlertDialog.BUTTON_NEUTRAL)
        retry.isEnabled = false
        searching = true
        picker.setOnDismissListener {
            if (dialog === picker) dismiss()
        }
        fun display(data: Bundle) {
            result = data
            val ids = data.getStringArrayList("ids").orEmpty()
            adapter.addAll(ids.drop(adapter.count).map { data.getString(it, "") })
            val scanning = data.getBoolean("scanning")
            val issue = data.getInt("issue")
            searching = scanning
            retry.isEnabled = !scanning
            info.text = when {
                ids.isNotEmpty() -> activity.getString(R.string.room_intro) +
                    when {
                        scanning -> "\n" + activity.getString(R.string.room_wait)
                        issue != 0 -> "\n" + activity.getString(issue)
                        else -> ""
                    }
                issue != 0 -> activity.getString(issue)
                else -> activity.getString(if (scanning) R.string.room_wait else R.string.room_empty)
            }
            if (scanning) send(RoomOutput.MORE, count = ids.size, complete = ::display)
        }
        send(RoomOutput.SCAN, complete = ::display)
    }

    fun chooseTiming(select: (Boolean) -> Unit) {
        open(AlertDialog.Builder(activity).setTitle(R.string.room_timing).setMessage(R.string.room_busy)
            .setPositiveButton(R.string.room_now) { _, _ -> select(false) }
            .setNegativeButton(R.string.room_after) { _, _ -> select(true) })
    }

    private fun verify(id: String, name: String) {
        pending(R.string.room_check)
        send(RoomOutput.CHECK, id) { data ->
            val pin = data.getString("fingerprint") ?: return@send inform(R.string.room_failed)
            dismiss()
            if (data.getBoolean("known")) send(RoomOutput.SELECT, id, pin)
            else {
                val hint = if (data.getBoolean("changed")) R.string.room_changed else R.string.room_verify
                open(AlertDialog.Builder(activity).setTitle(R.string.room)
                    .setMessage(activity.getString(hint, name, pin))
                    .setPositiveButton(R.string.room_trust) { _, _ -> send(RoomOutput.SELECT, id, pin) }
                    .setNegativeButton(R.string.room_cancel, null))
            }
        }
    }

    private fun pending(message: Int) = open(AlertDialog.Builder(activity).setTitle(R.string.room)
        .setMessage(message).setNegativeButton(R.string.room_cancel, null))

    private fun inform(message: Int) {
        dismiss()
        if (message == R.string.room_search_failed)
            open(AlertDialog.Builder(activity).setTitle(R.string.room).setMessage(message)
                .setPositiveButton(R.string.room_again) { _, _ -> search() }
                .setNegativeButton(R.string.room_cancel, null))
        else Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }

    private fun open(builder: AlertDialog.Builder) {
        dismiss()
        dialog = builder.show()
    }

    fun dismiss() {
        if (searching) send(RoomOutput.CANCEL)
        searching = false
        dialog?.dismiss()
        dialog = null
    }
}
