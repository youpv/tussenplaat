package nl.youp.radio

import android.app.AlertDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.util.Linkify
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** Every setting, grouped by what the listener wants to change. New options
 * only add a row to a group. The activity owns the pickers and permissions. */
internal class SettingsScreen(
    private val activity: ComponentActivity,
    private val folder: MusicFolderPicker,
    private val station: () -> Station,
    private val playing: () -> NowPlaying,
    private val linkSpotify: () -> Unit,
    private val openSpotify: () -> Unit,
    private val addSongs: () -> Unit,
    private val ownSongs: () -> Int,
    private val manageSongs: (Button) -> Unit,
) {
    private val settings = activity.settings
    private val ink = activity.getColor(R.color.ink)
    private val muted = activity.getColor(R.color.muted)
    private val accent = activity.getColor(R.color.accent)
    private var dialog: Dialog? = null
    private var update: (() -> Unit)? = null

    fun refresh() { update?.invoke() }
    fun dismiss() { dialog?.dismiss() }

    private fun dp(value: Int) = activity.dp(value)
    private fun text(id: Int, vararg values: Any) = activity.getString(id, *values)

    private fun label(value: CharSequence, size: Float = 15f, color: Int = muted) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.12f)
    }

    /** A title with a quieter explanation below it, in one accessible label. */
    private fun titled(title: String, details: String): CharSequence = SpannableStringBuilder(title).apply {
        if (details.isEmpty()) return@apply
        append("\n")
        val start = length
        append(details)
        setSpan(RelativeSizeSpan(.86f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(muted), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun group(page: LinearLayout, title: Int, fill: LinearLayout.() -> Unit) {
        page.addView(label(text(title), 15f, ink).apply {
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            ViewCompat.setAccessibilityHeading(this, true)
            setPadding(dp(4), dp(24), dp(4), dp(8))
        })
        page.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(activity.getColor(R.color.tile))
                setStroke(dp(1), activity.getColor(R.color.line))
            }
            fill()
        }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun LinearLayout.divider() = addView(View(activity).apply {
        setBackgroundColor(activity.getColor(R.color.line))
    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { setMargins(0, dp(6), 0, dp(6)) })

    private fun LinearLayout.toggle(title: Int, details: String, checked: Boolean, key: String, enabled: Boolean = true) =
        addView(Switch(activity).apply {
            text = titled(text(title), details)
            textSize = 17f
            setTextColor(ink)
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(0, dp(8), 0, dp(8))
            switchPadding = dp(16)
            isChecked = checked
            isEnabled = enabled
            alpha = if (enabled) 1f else .5f
            setOnCheckedChangeListener { _, on -> settings.edit { putBoolean(key, on) } }
        }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun link(title: CharSequence, color: Int = ink, onClick: () -> Unit) =
        Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
            isAllCaps = false
            text = title
            textSize = 17f
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setTextColor(color)
            if (color == ink) typeface = android.graphics.Typeface.DEFAULT
            minimumHeight = dp(52)
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener { onClick() }
        }

    private fun LinearLayout.action(title: CharSequence, color: Int = ink, onClick: () -> Unit): Button =
        link(title, color, onClick).also {
            addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

    private fun filled(title: CharSequence, onClick: () -> Unit) = Button(activity).apply {
        isAllCaps = false
        text = title
        textSize = 16f
        stateListAnimator = null
        setTextColor(activity.getColor(R.color.on_accent))
        background = RippleDrawable(ColorStateList.valueOf(0x33000000), GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(accent)
        }, null)
        setPadding(dp(20), 0, dp(20), 0)
        setOnClickListener { onClick() }
    }

    fun show() {
        if (dialog?.isShowing == true) return
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(32))
        }
        val updates = mutableListOf<() -> Unit>()
        group(page, R.string.settings_music) { updates += music(this) }
        group(page, R.string.settings_skip) { broadcast(this) }
        group(page, R.string.settings_artists) { artists(this) }
        group(page, R.string.settings_listen) { buffer(this) }
        page.addView(link(text(R.string.credits)) { credits() }.apply { setPadding(dp(4), dp(16), dp(4), dp(8)) })

        val bar = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(16), dp(4))
            addView(ImageButton(activity, null, android.R.attr.borderlessButtonStyle).apply {
                setImageResource(R.drawable.ic_back)
                contentDescription = text(R.string.settings_back)
                setOnClickListener { dismiss() }
            }, dp(48), dp(48))
            addView(label(text(R.string.settings), 22f, ink).apply {
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                ViewCompat.setAccessibilityHeading(this, true)
                setPadding(dp(4), 0, 0, 0)
            })
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(activity.getColor(R.color.ground))
            // A field must not open the keyboard before it is tapped.
            isFocusableInTouchMode = true
            addView(bar)
            addView(ScrollView(activity).apply {
                clipToPadding = false
                addView(page)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val space = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(space.left, space.top, space.right, space.bottom)
            insets
        }
        dialog = Dialog(activity, R.style.SettingsTheme).apply {
            setContentView(root)
            window?.apply {
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                WindowCompat.setDecorFitsSystemWindows(this, false)
            }
            setOnDismissListener {
                update = null
                folder.dismiss()
                dialog = null
            }
            show()
        }
        root.requestFocus()
        update = {
            updates.forEach { it() }
            folder.refresh()
        }
        refresh()
    }

    private fun music(group: LinearLayout): () -> Unit {
        val title = label("", 17f, ink).apply { setPadding(0, dp(8), 0, 0) }
        val details = label("").apply {
            setPadding(0, dp(2), 0, dp(10))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val connect = filled(text(R.string.spotify_link)) { linkSpotify() }
        val open = link(text(R.string.open_spotify), accent) { openSpotify() }
        val unlink = link(text(R.string.spotify_unlink), accent) {
            settings.edit { putBoolean(SPOTIFY_SOURCE, false) }
            refresh()
        }
        group.addView(title)
        group.addView(details)
        group.addView(connect, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
            bottomMargin = dp(8)
        })
        group.addView(open)
        group.addView(unlink)
        group.divider()
        group.addView(label(text(R.string.own_music), 17f, ink).apply { setPadding(0, dp(8), 0, 0) })
        folder.controls(group) { name, onClick -> group.action(name, accent, onClick) }
        val own = group.action("", accent) { addSongs() }
        return {
            val linked = settings.getBoolean(SPOTIFY_SOURCE, false) && activity.hasMusicAccess()
            title.setText(if (linked) R.string.spotify_linked else R.string.spotify)
            details.text = when {
                linked -> activity.sourceHint() + " " + text(R.string.spotify_crossfade)
                settings.getBoolean(SPOTIFY_SOURCE, false) -> text(R.string.spotify_revoked)
                else -> text(R.string.spotify_off)
            }
            connect.visibility = if (linked) View.GONE else View.VISIBLE
            open.visibility = if (linked) View.VISIBLE else View.GONE
            unlink.visibility = open.visibility
            val count = ownSongs()
            own.text = titled(text(R.string.music_folder_files),
                if (count == 0) "" else activity.resources.getQuantityString(R.plurals.own_songs, count, count))
        }
    }

    private fun broadcast(group: LinearLayout) {
        val options = Options(settings)
        val here = station()
        group.toggle(R.string.news, text(R.string.news_details), options.news, "news", here.newsAndTalk)
        group.toggle(R.string.talk, text(R.string.talk_details), options.talk, "talk", here.newsAndTalk)
        if (here.guide != null) {
            val guide = ProgrammeGuide(activity, here)
            lateinit var row: Button
            fun describe() {
                val names = guide.ignored
                row.text = titled(text(R.string.programmes), if (names.isEmpty()) text(R.string.programmes_explanation)
                    else text(R.string.skipped_programmes, names.sorted().joinToString(", ")))
            }
            row = group.action("") {
                val names = guide.choices(System.currentTimeMillis()).toTypedArray()
                val checked = BooleanArray(names.size) { i -> guide.ignored.any { it.equals(names[i], true) } }
                AlertDialog.Builder(activity).setTitle(R.string.programmes)
                    .setMultiChoiceItems(names, checked) { _, i, on -> checked[i] = on }
                    .setNegativeButton(R.string.settings_cancel, null)
                    .setPositiveButton(R.string.skip_save) { _, _ ->
                        guide.ignored = names.filterIndexed { i, _ -> checked[i] }.toSet()
                        describe()
                    }.show()
            }
            describe()
            row.setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.ic_expand, 0)
        }
        manageSongs(group.action("") {})
    }

    private fun artists(group: LinearLayout) {
        val field = EditText(activity).apply {
            hint = text(R.string.artist_name)
            textSize = 17f
            maxLines = 1
            setTextColor(ink)
            setHintTextColor(muted)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(180))
            minimumHeight = dp(48)
        }
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val now = link("", accent) {}
        fun draw() {
            val names = settings.skippedArtists()
            rows.removeAllViews()
            for (name in names.sortedBy { it.lowercase() }) rows.addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(name, 17f, ink), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ImageButton(activity, null, android.R.attr.borderlessButtonStyle).apply {
                    setImageResource(R.drawable.ic_close)
                    contentDescription = text(R.string.artist_allow, name)
                    setOnClickListener {
                        settings.saveArtists(settings.skippedArtists() - name)
                        draw()
                    }
                }, dp(48), dp(48))
            })
            val state = playing()
            val current = state.artist.takeIf { artist ->
                !state.filler && artist.isNotBlank() && stations.none { it.name == artist } &&
                    names.none { it.equals(artist, true) }
            }
            now.visibility = if (current == null) View.GONE else View.VISIBLE
            now.text = text(R.string.artist_now, current.orEmpty())
            now.setOnClickListener {
                if (current != null) settings.saveArtists(settings.skippedArtists() + current)
                draw()
            }
        }
        fun add() {
            val name = field.text.toString().trim().replace(Regex("\\s+"), " ")
            if (name.none(Char::isLetterOrDigit)) return
            settings.saveArtists(settings.skippedArtists() + name)
            field.text.clear()
            draw()
        }
        field.setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_DONE).also { if (it) add() } }
        group.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(field, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(link(text(R.string.artist_add), accent) { add() }.apply {
                setPadding(dp(12), 0, 0, 0)
                minimumWidth = 0
            }, ViewGroup.LayoutParams.WRAP_CONTENT, dp(48))
        })
        group.addView(now)
        group.addView(rows)
        draw()
        group.divider()
        group.toggle(R.string.skip_bands_il, text(R.string.skip_bands_il_details),
            settings.getBoolean(SKIP_BANDS_IL, false), SKIP_BANDS_IL)
    }

    private fun buffer(group: LinearLayout) {
        val current = Options(settings).lookahead
        val value = label(text(R.string.lookahead, current), 17f, ink).apply { setPadding(0, dp(8), 0, 0) }
        group.addView(value)
        group.addView(SeekBar(activity).apply {
            min = 10
            max = 15
            progress = current
            minimumHeight = dp(48)
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = progressTintList
            contentDescription = text(R.string.lookahead_label)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(view: SeekBar, seconds: Int, fromUser: Boolean) {
                    value.text = text(R.string.lookahead, seconds)
                    settings.edit { putInt("lookahead", seconds) }
                }
                override fun onStartTrackingTouch(view: SeekBar) = Unit
                override fun onStopTrackingTouch(view: SeekBar) = Unit
            })
        }, ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
        group.addView(label(text(R.string.lookahead_explanation)).apply { setPadding(0, 0, 0, dp(8)) })
    }

    private fun credits() {
        val body = label(activity.assets.open("CREDITS.txt").bufferedReader().use { it.readText() }, color = ink).apply {
            setPadding(dp(24), dp(16), dp(24), dp(16))
            setTextIsSelectable(true)
            Linkify.addLinks(this, Linkify.WEB_URLS)
        }
        AlertDialog.Builder(activity).setTitle(R.string.credits)
            .setView(ScrollView(activity).apply { addView(body) }).setPositiveButton(R.string.picks_close, null).show()
    }
}
