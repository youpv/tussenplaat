package nl.youp.radio

import android.app.AlertDialog
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.roundToInt

@UnstableApi
class MainActivity : ComponentActivity() {
    private lateinit var connection: ListenableFuture<MediaController>
    private var controller: MediaController? = null
    private var requestedStation: Station? = null
    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = render()
    }
    private var playing = NowPlaying()
    private var artworkUrl = ""
    private val io = Executors.newSingleThreadExecutor()
    private val library by lazy { MusicLibrary(applicationContext) }
    private val chooseSongs = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) import(files)
    }
    private val musicFolder: MusicFolderPicker = MusicFolderPicker(this) { settingsScreen.refresh() }
    private val settingsScreen: SettingsScreen by lazy {
        SettingsScreen(this, musicFolder, ::currentStation, { playing }, ::linkSpotify, ::openSpotify,
            addSongs = { chooseSongs.launch(arrayOf("audio/mpeg", "audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav")) },
            ownSongs = library::count, manageSongs = offer::manage)
    }
    private val requestMusicAccess = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (hasMusicAccess()) spotifyLinked()
        else Toast.makeText(this, R.string.spotify_refused, Toast.LENGTH_LONG).show()
        settingsScreen.refresh()
    }
    private val sleeve by lazy { findViewById<Sleeve>(R.id.cover) }
    private val play by lazy { findViewById<ImageButton>(R.id.play) }
    private val skip by lazy { findViewById<TextView>(R.id.skip) }
    private val live by lazy { findViewById<TextView>(R.id.live) }
    private val status by lazy { findViewById<TextView>(R.id.status) }
    private val title by lazy { findViewById<TextView>(R.id.title) }
    private val artist by lazy { findViewById<TextView>(R.id.artist) }
    private val station by lazy { findViewById<TextView>(R.id.station) }
    private val position by lazy { findViewById<TextView>(R.id.position) }
    private val scale by lazy { findViewById<TuningScale>(R.id.scale) }
    private val rooms = RoomDialog(this) { controller }
    private val roomButton by lazy { findViewById<ImageButton>(R.id.room) }
    private val roomVolume by lazy { RoomVolumeBar(this) { controller } }
    private val roomStatus by lazy { findViewById<TextView>(R.id.room_status) }
    private val offer by lazy { SkipOffer(this) }
    private val picks by lazy { SpotifyPicks(this, io) }
    private val sleepTimer by lazy { SleepTimerDialog(this) { controller } }
    private val sleepButton by lazy { findViewById<ImageButton>(R.id.sleep) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.player)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.screen)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        addStationTiles()
        findViewById<View>(R.id.settings).setOnClickListener { settingsScreen.show() }
        findViewById<View>(R.id.picks).setOnClickListener {
            if (!spotifyReady()) linkSpotify()
            else controller?.let { player -> picks.show(player, currentStation()) }
        }
        roomButton.setOnClickListener { rooms.show() }
        roomStatus.setOnClickListener { rooms.show() }
        sleepButton.setOnClickListener { sleepTimer.show() }
        findViewById<Switch>(R.id.filter).apply {
            isChecked = Options(settings).ads
            setOnCheckedChangeListener { _, value ->
                settings.edit { putBoolean("ads", value) }
                render()
            }
        }
        play.setOnClickListener {
            val player = controller ?: return@setOnClickListener
            if (player.playWhenReady) player.pause() else {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
        skip.setOnClickListener {
            val session = controller ?: return@setOnClickListener
            offer.show(playing)
            session.sendCustomCommand(skipCommand, Bundle.EMPTY)
        }
        live.setOnClickListener { controller?.sendCustomCommand(liveCommand, Bundle.EMPTY) }
        if (savedInstanceState == null) playRequest(intent)
        render()
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean =
        roomVolume.handle(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean =
        roomVolume.handle(event) || super.onKeyUp(keyCode, event)

    /** One large tile per station: a single tap switches and keeps playing. */
    private fun addStationTiles() {
        val row = findViewById<LinearLayout>(R.id.stations)
        stations.forEachIndexed { i, item ->
            row.addView(LinearLayout(this).apply {
                tag = item.id
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = dp(86)
                setPadding(dp(2), dp(8), dp(2), dp(6))
                setBackgroundResource(R.drawable.station_tile)
                contentDescription = item.name
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(item.icon)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(42), dp(42)))
                addView(TextView(this@MainActivity).apply {
                    text = item.name.removePrefix("NPO ")
                    textSize = 13f
                    maxLines = 1
                    setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    gravity = Gravity.CENTER
                    setTextColor(getColor(R.color.ink))
                    setPadding(0, dp(6), 0, 0)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                setOnClickListener {
                    requestedStation = item
                    playRequestedStation()
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = dp(5)
            })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        playRequest(intent)
    }

    private fun playRequest(intent: Intent) {
        if (intent.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        requestedStation = stationForSearch(intent.getStringExtra(SearchManager.QUERY).orEmpty())
        if (requestedStation == null) {
            Toast.makeText(this, "Deze zender is niet beschikbaar", Toast.LENGTH_SHORT).show()
        }
        playRequestedStation()
    }

    private fun playRequestedStation() {
        val player = controller ?: return
        val selected = requestedStation ?: return
        requestedStation = null
        if (selected.id != player.currentMediaItem?.mediaId) player.setMediaItem(selected.item())
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    override fun onStart() {
        super.onStart()
        settingsScreen.refresh()
        val token = SessionToken(this, ComponentName(this, RadioService::class.java))
        val future = MediaController.Builder(this, token).setListener(object : MediaController.Listener {
            override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                playing = NowPlaying(extras)
                render()
            }
            override fun onDisconnected(controller: MediaController) {
                this@MainActivity.controller = null
                render()
            }
        }).buildAsync()
        connection = future
        future.addListener({
            if (future === connection && !future.isCancelled && !isDestroyed) {
                runCatching { future.get() }.onSuccess {
                    controller = it
                    it.addListener(playerListener)
                    playing = NowPlaying(it.sessionExtras)
                    playRequestedStation()
                    render()
                }.onFailure { status.setText(R.string.player_unavailable) }
            }
        }, mainExecutor)
    }

    override fun onStop() {
        offer.clear()
        rooms.dismiss()
        picks.dismiss()
        sleepTimer.dismiss()
        controller?.removeListener(playerListener)
        controller = null
        MediaController.releaseFuture(connection)
        super.onStop()
    }

    override fun onDestroy() {
        settingsScreen.dismiss()
        io.shutdown()
        super.onDestroy()
    }

    private fun render() {
        sleepTimer.render(sleepButton)
        val inRoom = rooms.render(roomButton, roomStatus)
        roomVolume.render(controller?.sessionExtras?.getBoolean(RoomOutput.DIGITAL) == true)
        val player = controller
        val active = player?.playWhenReady == true
        val selected = currentStation()
        val options = Options(settings)
        station.text = selected.name
        findViewById<LinearLayout>(R.id.stations).let { row ->
            for (i in 0 until row.childCount) row.getChildAt(i).apply { isSelected = tag == selected.id }
        }
        sleeve.stationId = selected.id
        findViewById<Switch>(R.id.filter).apply {
            isEnabled = selected.autoAds
            text = if (selected.autoAds) getString(R.string.ads) else getString(R.string.ads_unavailable, selected.name)
        }
        play.isEnabled = player != null
        play.setImageResource(if (active) R.drawable.ic_pause else R.drawable.ic_play)
        play.contentDescription = getString(if (active) R.string.pause else R.string.play)
        val state = playing
        val waiting = active && state.buffering
        title.text = state.title.ifBlank { if (waiting) "Even geduld…" else selected.name }
        artist.text = selected.artistLabel(state.artist).ifBlank {
            when {
                waiting -> "De uitzending wordt geladen"
                state.filler -> "Eigen muziek"
                active -> "Nu op de radio"
                else -> "Luister live"
            }
        }
        position.text = when {
            !active -> if (player?.playbackState == Player.STATE_READY) "Gepauzeerd" else "Klaar"
            state.filler -> if (state.pendingLive) "Daarna live" else state.status
            waiting -> "Verbinden…"
            state.delay >= 1000 -> "${duration(state.delay)} achter live"
            else -> "Live"
        }
        status.text = when {
            state.status.contains("verbinding", true) || state.status.contains("geluid", true) -> state.status
            state.filler && state.total > 0 -> "${duration(state.elapsed)} / ${duration(state.total)}"
            state.filler -> state.artist
            waiting -> "Buffer ${state.buffered / 1000} van ${options.lookahead} s"
            !active && player?.playbackState == Player.STATE_READY ->
                if (state.delay >= 1000) "${duration(state.delay)} achter live" else "Live"
            active && state.status.isNotEmpty() -> state.status
            else -> "${options.lookahead} s buffer"
        }
        sleeve.filler = state.filler
        scale.update(state, options.lookahead)
        val spotify = !inRoom && settings.getBoolean(SPOTIFY_SOURCE, false)
        findViewById<TextView>(R.id.picks).setText(if (spotifyReady()) R.string.picks else R.string.spotify_link)
        skip.setCompoundDrawablesWithIntrinsicBounds(0, if (state.spotify) R.drawable.ic_next else R.drawable.ic_music, 0, 0)
        skip.setText(when {
            state.spotify -> R.string.next_track
            spotify -> R.string.to_spotify
            else -> R.string.skip
        })
        skip.isEnabled = active && !waiting && (state.spotify || !state.filler && (spotify || state.librarySize > 0))
        live.isEnabled = active && !state.pendingLive && (state.delay >= 1000 || state.filler)
        skip.alpha = if (skip.isEnabled) 1f else .42f
        live.alpha = if (live.isEnabled) 1f else .42f
        loadCover(state.artwork)
    }

    private fun loadCover(url: String) {
        if (artworkUrl == url) return
        artworkUrl = url
        sleeve.setImageDrawable(null)
        if (url.isBlank()) return
        io.execute {
            val image = runCatching {
                contentResolver.openInputStream(url.toUri())?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
            runOnUiThread { if (!isDestroyed && artworkUrl == url) sleeve.setImageBitmap(image) }
        }
    }

    private fun spotifyReady() = settings.getBoolean(SPOTIFY_SOURCE, false) && hasMusicAccess()

    private fun currentStation(): Station {
        val id = controller?.currentMediaItem?.mediaId ?: settings.getString(STATION_KEY, null)
        return stations.find { it.id == id } ?: stations.first()
    }

    /** One tap links Spotify. Android asks for access only the first time. */
    private fun linkSpotify() {
        when {
            packageManager.getLaunchIntentForPackage(SPOTIFY_PACKAGE) == null ->
                Toast.makeText(this, R.string.spotify_missing, Toast.LENGTH_LONG).show()
            hasMusicAccess() -> spotifyLinked()
            else -> AlertDialog.Builder(this).setTitle(R.string.spotify_link)
                .setMessage(R.string.spotify_consent)
                .setNegativeButton(R.string.settings_cancel, null)
                .setPositiveButton(R.string.spotify_continue) { _, _ ->
                    val intent = musicAccessIntent()
                    if (intent.resolveActivity(packageManager) != null) requestMusicAccess.launch(intent)
                    else Toast.makeText(this, R.string.spotify_settings_missing, Toast.LENGTH_LONG).show()
                }.show()
        }
    }

    private fun spotifyLinked() {
        settings.edit { putBoolean(SPOTIFY_SOURCE, true) }
        Toast.makeText(this, R.string.spotify_linked, Toast.LENGTH_SHORT).show()
        settingsScreen.refresh()
        render()
    }

    private fun openSpotify() {
        val launch = packageManager.getLaunchIntentForPackage(SPOTIFY_PACKAGE)
        if (launch != null) startActivity(launch)
        else Toast.makeText(this, R.string.spotify_missing, Toast.LENGTH_SHORT).show()
    }

    private fun import(files: List<Uri>) {
        val context = applicationContext
        Toast.makeText(this, "Muziek wordt ingelezen…", Toast.LENGTH_SHORT).show()
        thread {
            val added = files.mapParallel { runCatching { library.importTrack(it) }.getOrDefault(false) }.count { it }
            if (added > 0) settings.edit { putInt(OWN_SONGS, library.count()) }
            runOnUiThread {
                val message = when {
                    added == 1 && files.size == 1 -> "Nummer toegevoegd"
                    added == files.size -> "$added nummers toegevoegd"
                    else -> "$added van ${files.size} toegevoegd. De rest stond er al in, of is geen mp3, FLAC of WAV van 15 seconden tot 15 minuten."
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

}
