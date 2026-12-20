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
    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) search() else inform(R.string.room_permission)
    }

    private val extras get() = controller()?.sessionExtras ?: Bundle.EMPTY

    fun show() {
        val name = extras.getString(RoomOutput.NAME, "")
        if (name.isEmpty()) search()
        else open(AlertDialog.Builder(activity).setTitle(name).setMessage(R.string.room_stop_hint)
            .setPositiveButton(R.string.room_stop) { _, _ -> send(RoomOutput.STOP) }
            .setNeutralButton(R.string.room_choose) { _, _ -> search() }
            .setNegativeButton(android.R.string.cancel, null))
    }

    fun render(icon: ImageButton, state: TextView): Boolean {
        val name = extras.getString(RoomOutput.NAME, "")
        val error = extras.getString(RoomOutput.ERROR, "")
        val active = name.isNotEmpty()
        icon.isEnabled = controller() != null
        icon.isSelected = active
        icon.imageTintList = ColorStateList.valueOf(activity.getColor(if (active) R.color.accent else R.color.ink))
        val label = when {
            !active -> error
            controller()?.playWhenReady != true -> activity.getString(R.string.room_paused, name)
            extras.getBoolean(RoomOutput.READY) -> activity.getString(R.string.room_active, name)
            else -> activity.getString(R.string.room_connecting, name)
        }
        icon.contentDescription = if (active) label else activity.getString(R.string.room)
        state.text = label
        state.visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
        return active
    }

    private fun send(action: String, id: String = "", pin: String? = null,
                     complete: ((Bundle) -> Unit)? = null) {
        val player = controller() ?: return
        val window = dialog
        val command = player.sendCustomCommand(roomCommand, Bundle().apply {
            putString("action", action)
            putString("id", id)
            putString("fingerprint", pin)
        })
        command.addListener({
            if (player !== controller() || activity.isFinishing || activity.isDestroyed) return@addListener
            if (complete != null && window?.isShowing != true) return@addListener
            val result = runCatching { command.get() }.getOrNull()
            when (result?.resultCode) {
                SessionResult.RESULT_SUCCESS -> complete?.invoke(result.extras)
                SessionError.ERROR_PERMISSION_DENIED -> inform(R.string.room_permission)
                SessionError.ERROR_INVALID_STATE -> inform(R.string.room_busy)
                else -> inform(if (action == RoomOutput.SCAN) R.string.room_empty else R.string.room_failed)
            }
        }, activity.mainExecutor)
    }

    private fun search() {
        if (Build.VERSION.SDK_INT >= 37 && !activity.canUseRoom()) {
            permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            return
        }
        pending(R.string.room_wait)
        send(RoomOutput.SCAN) { data ->
            val ids = data.getStringArrayList("ids").orEmpty()
            if (ids.isEmpty()) { inform(R.string.room_empty); return@send }
            val names = ids.map { data.getString(it, "") }.toTypedArray()
            val list = ListView(activity).apply {
                adapter = android.widget.ArrayAdapter(activity, android.R.layout.simple_list_item_1, names)
                setOnItemClickListener { _, _, index, _ ->
                    val id = ids[index]
                    if (data.getBoolean("cast.$id")) verify(id, names[index])
                    else { dismiss(); send(RoomOutput.SELECT, id) }
                }
            }
            val info = TextView(activity).apply {
                setText(R.string.room_intro)
                setTextColor(activity.getColor(R.color.muted))
                val pad = (resources.displayMetrics.density * 20).toInt()
                setPadding(pad, pad / 2, pad, pad / 2)
            }
            val body = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(info)
                addView(list)
            }
            open(AlertDialog.Builder(activity).setTitle(R.string.room).setView(body)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.room_again) { _, _ -> search() })
        }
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
                    .setNegativeButton(android.R.string.cancel, null))
            }
        }
    }

    private fun pending(message: Int) = open(AlertDialog.Builder(activity).setTitle(R.string.room)
        .setMessage(message).setNegativeButton(android.R.string.cancel, null))

    private fun inform(message: Int) {
        dismiss()
        if (message == R.string.room_empty)
            open(AlertDialog.Builder(activity).setTitle(R.string.room).setMessage(message)
                .setPositiveButton(R.string.room_again) { _, _ -> search() }
                .setNegativeButton(android.R.string.cancel, null))
        else Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }

    private fun open(builder: AlertDialog.Builder) {
        dismiss()
        dialog = builder.show()
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }
}
