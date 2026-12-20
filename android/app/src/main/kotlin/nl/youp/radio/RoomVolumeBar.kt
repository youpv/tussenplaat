package nl.youp.radio

import android.app.Activity
import android.view.KeyEvent
import android.view.View
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/** Use the same Media3 commands as the remote volume provider on the lock screen. */
@UnstableApi
internal class RoomVolumeBar(private val activity: Activity, private val player: () -> Player?) {
    private val bar = activity.findViewById<View>(R.id.room_volume)
    private val level = activity.findViewById<SeekBar>(R.id.room_level)
    private val speaker = activity.findViewById<ImageButton>(R.id.room_mute)
    private val percent = activity.findViewById<TextView>(R.id.room_percent)
    private var dragging = false

    init {
        speaker.setOnClickListener {
            player()?.let { it.setDeviceMuted(!it.isDeviceMuted, 0) }
        }
        level.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) {
                    percent.text = activity.getString(R.string.room_level, value)
                    player()?.setDeviceVolume(value, 0)
                }
            }
            override fun onStopTrackingTouch(bar: SeekBar) { dragging = false }
        })
    }

    fun render(software: Boolean) {
        val session = player()
        if (session == null || session.deviceInfo.playbackType != DeviceInfo.PLAYBACK_TYPE_REMOTE ||
            !session.isCommandAvailable(Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS)) {
            bar.visibility = View.GONE
            dragging = false
            return
        }
        bar.visibility = View.VISIBLE
        val muted = session.isDeviceMuted
        level.contentDescription = activity.getString(if (software) R.string.room_stream_volume else R.string.room_volume)
        speaker.setImageResource(if (muted) R.drawable.ic_muted else R.drawable.ic_volume)
        speaker.contentDescription = activity.getString(if (muted) R.string.room_unmute else R.string.room_mute)
        if (!dragging) {
            level.progress = if (muted) 0 else session.deviceVolume
            percent.text = activity.getString(R.string.room_level, level.progress)
        }
    }

    fun handle(event: KeyEvent): Boolean {
        val session = player() ?: return false
        if (session.deviceInfo.playbackType != DeviceInfo.PLAYBACK_TYPE_REMOTE ||
            !session.isCommandAvailable(Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS)) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> if (down) session.increaseDeviceVolume(0)
            KeyEvent.KEYCODE_VOLUME_DOWN -> if (down) session.decreaseDeviceVolume(0)
            KeyEvent.KEYCODE_VOLUME_MUTE -> if (down && event.repeatCount == 0) session.setDeviceMuted(!session.isDeviceMuted, 0)
            else -> return false
        }
        return true
    }
}
