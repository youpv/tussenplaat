package nl.youp.radio

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import kotlin.math.roundToInt

@UnstableApi
internal class SleepTimerDialog(
    private val activity: Activity,
    private val controller: () -> MediaController?,
) {
    private var button: View? = null
    private var dialog: AlertDialog? = null
    private var update: ((Int, String?) -> Unit)? = null
    private val tick = Runnable { button?.let(::render) }

    fun render(view: View) {
        button = view
        view.removeCallbacks(tick)
        val player = controller()
        val extras = player?.sessionExtras ?: Bundle.EMPTY
        val minutes = extras.getInt(SleepTimer.MINUTES)
        val left = extras.getLong(SleepTimer.DEADLINE) - SystemClock.elapsedRealtime()
        val active = left > 0
        val time = if (active) duration((left + 999).toInt()) else null
        val label = time?.let {
            val id = if (minutes == SleepTimer.AFTER_TRACK) R.string.sleep_track_left else R.string.sleep_left
            activity.getString(id, it)
        }
        val title = activity.getString(R.string.sleep_timer)
        val color = activity.getColor(if (active) R.color.accent else R.color.ink)
        view.isEnabled = player != null
        view.isSelected = active
        view.contentDescription = if (label == null) title else activity.getString(R.string.sleep_active, label)
        if (view is ImageButton) view.imageTintList = ColorStateList.valueOf(color)
        if (view is TextView) {
            view.text = time ?: title
            view.setTextColor(color)
            view.compoundDrawableTintList = ColorStateList.valueOf(color)
        }
        if (player == null) dismiss() else update?.invoke(minutes, label)
        if (active) view.postDelayed(tick, (left - 1) % 1000 + 1)
    }

    fun dismiss() {
        button?.removeCallbacks(tick)
        dialog?.dismiss()
    }

    private fun select(minutes: Int) {
        val args = Bundle().apply { putInt(SleepTimer.MINUTES, minutes) }
        controller()?.sendCustomCommand(sleepCommand, args)
        dialog?.dismiss()
    }

    fun show() = with(activity) {
        if (controller() == null || dialog != null) return@with
        fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val status = TextView(this).apply {
            textSize = 17f
            fontFeatureSettings = "tnum"
            setPadding(dp(4), 0, dp(4), dp(12))
        }
        column.addView(status)
        fun action(label: String, click: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = label
            isAllCaps = false
            textSize = 16f
            minimumHeight = dp(52)
            setPadding(dp(4), dp(6), dp(4), dp(6))
            setTextColor(getColor(R.color.ink))
            setBackgroundResource(R.drawable.station_tile)
            setOnClickListener { click() }
        }
        val custom = LinearLayout(this).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            imeOptions = EditorInfo.IME_ACTION_DONE
            hint = getString(R.string.sleep_minutes)
            minimumHeight = dp(52)
        }
        fun start() {
            val value = input.text.toString().toIntOrNull()
            if (value != null && value in 1..SleepTimer.MAX_MINUTES) select(value)
            else input.error = getString(R.string.sleep_range, SleepTimer.MAX_MINUTES)
        }
        input.setOnEditorActionListener { _, _, _ -> start(); true }
        custom.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        custom.addView(action(getString(R.string.sleep_start), ::start), dp(80), WRAP_CONTENT)

        val presets = listOf(15, 30, 45, 60, 90)
        val choices = presets.associateWith { value ->
            action(getString(R.string.sleep_preset, value)) { select(value) }
        }
        val other = action(getString(R.string.sleep_custom)) {
            custom.visibility = View.VISIBLE
            input.requestFocus()
            input.post { getSystemService(InputMethodManager::class.java).showSoftInput(input, 0) }
        }
        for (buttons in (choices.values + other).chunked(3)) {
            val row = LinearLayout(this)
            for (choice in buttons) {
                row.addView(choice, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            column.addView(row)
        }
        column.addView(custom)
        val track = action(getString(R.string.sleep_track)) { select(SleepTimer.AFTER_TRACK) }
        column.addView(track, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(4), dp(12), dp(4), dp(6))
        })
        column.addView(TextView(this).apply {
            text = getString(R.string.sleep_limit, getString(R.string.sleep_preset, SleepTimer.TRACK_LIMIT_MINUTES))
            textSize = 14f
            setTextColor(getColor(R.color.muted))
            setPadding(dp(4), 0, dp(4), 0)
        })

        val panel = AlertDialog.Builder(this).setTitle(R.string.sleep_timer)
            .setView(ScrollView(this).apply { addView(column) })
            .setNeutralButton(R.string.sleep_off) { _, _ -> select(SleepTimer.OFF) }
            .setNegativeButton(R.string.sleep_close, null).create()
        panel.setOnDismissListener { dialog = null; update = null }
        dialog = panel
        panel.show()
        update = { minutes, label ->
            status.text = label ?: getString(R.string.sleep_prompt)
            status.setTextColor(getColor(if (label == null) R.color.ink else R.color.accent))
            panel.getButton(AlertDialog.BUTTON_NEUTRAL).visibility = if (label == null) View.GONE else View.VISIBLE
            choices.forEach { (value, choice) -> choice.isSelected = label != null && minutes == value }
            other.isSelected = label != null && minutes > 0 && minutes !in presets
            track.isSelected = label != null && minutes == SleepTimer.AFTER_TRACK
        }
        button?.let(::render)
    }
}
