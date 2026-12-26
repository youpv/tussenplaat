package nl.youp.radio

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

internal val skipCommand = SessionCommand("nl.youp.radio.SKIP", Bundle.EMPTY)
internal val liveCommand = SessionCommand("nl.youp.radio.LIVE", Bundle.EMPTY)
internal val sleepCommand = SessionCommand("nl.youp.radio.SLEEP", Bundle.EMPTY)
internal const val STATION_KEY = "station"

/** Big car and notification buttons. Next/previous station stay on the steering-wheel keys. */
@UnstableApi
internal fun mediaButtons(spotify: Boolean, enabled: Boolean = false): List<CommandButton> = listOf(
    CommandButton.Builder(if (spotify) CommandButton.ICON_NEXT else CommandButton.ICON_SKIP_FORWARD)
        .setDisplayName(if (spotify) "Volgend nummer" else if (enabled) "Naar Spotify" else "Naar muziek")
        .setCustomIconResId(if (spotify) R.drawable.ic_next else R.drawable.ic_music).setSessionCommand(skipCommand)
        .setSlots(CommandButton.SLOT_FORWARD, CommandButton.SLOT_OVERFLOW).build(),
    CommandButton.Builder(CommandButton.ICON_RADIO).setDisplayName("Naar live")
        .setCustomIconResId(R.drawable.ic_live).setSessionCommand(liveCommand)
        .setSlots(CommandButton.SLOT_BACK, CommandButton.SLOT_OVERFLOW).build()
)

@UnstableApi
class RadioService : MediaLibraryService() {
    private lateinit var session: MediaLibrarySession
    private lateinit var player: RadioPlayer
    private var spotifyButtons = false
    private var roomButtons = false
    private fun buttons() = mediaButtons(spotifyButtons, !player.room.active && settings.getBoolean(SPOTIFY_SOURCE, false))
    private val sourceChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SPOTIFY_SOURCE)
            session.setMediaButtonPreferences(buttons())
    }
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && !player.room.active) player.pause()
        }
    }

    override fun onCreate() {
        super.onCreate()
        player = RadioPlayer(this) {
            session.setSessionExtras(it.asExtras().also(player.sleepTimer::writeTo).also(player.room::writeTo))
            if (it.spotify != spotifyButtons || roomButtons != player.room.active) {
                roomButtons = player.room.active
                spotifyButtons = it.spotify
                session.setMediaButtonPreferences(buttons())
            }
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaLibrarySession.Builder(this, player, Browser())
            .setSessionActivity(open)
            .setMediaButtonPreferences(buttons())
            .build()
        settings.registerOnSharedPreferenceChangeListener(sourceChanged)
        ContextCompat.registerReceiver(this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Closing the app also lets go of a speaker that isn't playing.
        player.room.leaveSilent(now = true)
        super.onTaskRemoved(rootIntent)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        settings.unregisterOnSharedPreferenceChangeListener(sourceChanged)
        unregisterReceiver(noisy)
        session.release()
        player.release()
        super.onDestroy()
    }

    private inner class Browser : MediaLibrarySession.Callback {
        private fun folder(id: String, name: String) = MediaItem.Builder().setMediaId(id).setMediaMetadata(
            MediaMetadata.Builder().setTitle(name).setIsBrowsable(true).setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS).build()).build()
        private val grid = Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
        }
        private val root = folder("radio", "Tussenplaat")
        // A single tab holding every station as a large tile, so none sits behind a further page.
        private val stationsTab = folder("stations", "Zenders").let { tab ->
            tab.buildUpon().setMediaMetadata(tab.mediaMetadata.buildUpon().setExtras(grid).build()).build()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ) = Futures.immediateFuture(LibraryResult.ofItem(root,
            LibraryParams.Builder().setExtras(Bundle(grid)).setOffline(params?.isOffline == true).build()))

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo,
            parentId: String, page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val children = when (parentId) {
                root.mediaId -> listOf(stationsTab)
                stationsTab.mediaId -> stations.map { it.item() }
                else -> emptyList()
            }
            val offset = minOf(children.size.toLong(), page.toLong() * pageSize).toInt()
            return Futures.immediateFuture(LibraryResult.ofItemList(children.drop(offset).take(pageSize), params))
        }

        override fun onGetItem(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item = when (mediaId) {
                root.mediaId -> root
                stationsTab.mediaId -> stationsTab
                else -> stations.find { it.id == mediaId }?.item()
            }
            return Futures.immediateFuture(if (item != null) LibraryResult.ofItem(item, null)
                else LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            val selection = mediaItems.mapNotNull { item ->
                val query = item.requestMetadata.searchQuery
                val station = stations.find { it.id == item.mediaId } ?: query?.let(::stationForSearch)
                station?.item()
            }
            return Futures.immediateFuture(selection.take(1))
        }

        private fun inCar(session: MediaSession, controller: MediaSession.ControllerInfo) =
            session.isAutoCompanionController(controller) || session.isAutomotiveController(controller)

        override fun onPlayerCommandRequest(session: MediaSession, controller: MediaSession.ControllerInfo, command: Int): Int {
            if (inCar(session, controller)) when (command) {
                // The same key pauses. That stays possible for the speaker too.
                Player.COMMAND_PLAY_PAUSE -> if (!player.playWhenReady) player.moveToCar()
                Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS -> player.moveToCar()
            }
            return super.onPlayerCommandRequest(session, controller, command)
        }

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (controller.uid != android.os.Process.myUid() && !controller.isTrusted &&
                !session.isMediaNotificationController(controller) && !session.isAutomotiveController(controller) &&
                !session.isAutoCompanionController(controller)) {
                return MediaSession.ConnectionResult.reject()
            }
            player.room.leaveSilent(now = inCar(session, controller))
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon().add(skipCommand).add(liveCommand)
            if (controller.uid == android.os.Process.myUid()) commands.add(sleepCommand).add(picksCommand).add(roomCommand)
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(commands.build())
                .setMediaButtonPreferences(buttons())
                .build()
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = Futures.immediateFuture(
            MediaSession.MediaItemsWithStartPosition(listOf(player.station.item()), 0, 0))

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (command.customAction == roomCommand.customAction && controller.uid == android.os.Process.myUid())
                return player.route(args)
            if (command.customAction == picksCommand.customAction && controller.uid == android.os.Process.myUid())
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, player.suggestions()))
            val result = when (command.customAction) {
                skipCommand.customAction -> { player.fill(); SessionResult.RESULT_SUCCESS }
                liveCommand.customAction -> { player.goLive(); SessionResult.RESULT_SUCCESS }
                sleepCommand.customAction -> if (player.setSleep(args.getInt(SleepTimer.MINUTES, Int.MIN_VALUE)))
                    SessionResult.RESULT_SUCCESS else SessionError.ERROR_BAD_VALUE
                else -> SessionError.ERROR_NOT_SUPPORTED
            }
            return Futures.immediateFuture(SessionResult(result))
        }
    }
}

internal fun playbackFocus(
    duck: (Boolean) -> Unit, pause: () -> Unit, resume: () -> Unit, stop: () -> Unit,
): AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
    .setAudioAttributes(Stream.audioAttributes)
    // Let Android attenuate media for notifications. Some routes delegate
    // this to the focus listener, in which case only this AudioTrack changes.
    .setWillPauseWhenDucked(false)
    .setOnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> duck(true)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
            AudioManager.AUDIOFOCUS_LOSS -> stop()
            AudioManager.AUDIOFOCUS_GAIN -> {
                duck(false)
                resume()
            }
        }
    }.build()

@UnstableApi
private class RadioPlayer(
    private val context: Context,
    private val publish: (NowPlaying) -> Unit,
) : SimpleBasePlayer(Looper.getMainLooper()), SharedPreferences.OnSharedPreferenceChangeListener {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val wake = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Radio:playback").apply { setReferenceCounted(false) }
    // Without this, Wi-Fi sleeps between packets as soon as the screen is off.
    // That holds up the sound for a speaker in the room.
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        .createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Radio:room")
        .apply { setReferenceCounted(false) }
    private var resumeAfterFocus = false
    // Only the controlled session owns audio focus while it plays. Keep the
    // radio service, decoder and listener's buffered position alive throughout.
    private var externalFocus = false
    private var playing = false
    private var prepared = false
    // Android Auto shows the player that started last. After a Spotify song
    // that is Spotify, because the radio never seemed to stop. Report a moment
    // of silence once the radio is back, so it counts as the one that started.
    private val handler = Handler(Looper.getMainLooper())
    private var returning = false
    private val returned = Runnable {
        returning = false
        invalidateState()
    }
    private val comeBack = Runnable {
        if (playing && !externalFocus && !room.active) {
            returning = true
            invalidateState()
            handler.postDelayed(returned, 300)
        }
    }
    private var stream: Stream? = null
    var station = context.settings.getString(STATION_KEY, null)
        .let { id -> stations.find { it.id == id } } ?: stations.first()
        private set
    private var current = NowPlaying()
    val room = RoomOutput(context,
        changed = {
            stream?.configure()
            holdWifi()
            publish(current)
            invalidateState()
        },
        failure = { handleSetPlayWhenReady(false) },
        levelChanged = { publish(current); invalidateState() },
    )
    val sleepTimer = SleepTimer(
        volume = { stream?.sleepVolume(it) },
        expire = {
            // Also clear resumeAfterFocus when a call has already silenced the player.
            handleSetPlayWhenReady(false)
            publish(current)
            invalidateState()
        }
    )
    private val focus = playbackFocus(
        duck = { stream?.duck(it) },
        pause = {
            if (playing && !externalFocus) {
                resumeAfterFocus = true
                setPlaying(false)
                invalidateState()
            }
        },
        resume = {
            if (resumeAfterFocus) sleepTimer.run()
            if (resumeAfterFocus && !externalFocus) {
                resumeAfterFocus = false
                setPlaying(true)
                invalidateState()
            }
        },
        stop = {
            resumeAfterFocus = false
            if (!externalFocus) pause()
        }
    )

    init { context.settings.registerOnSharedPreferenceChangeListener(this) }

    private val supported = Player.Commands.Builder().addAll(
        Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_METADATA, Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS,
        Player.COMMAND_GET_AUDIO_ATTRIBUTES, Player.COMMAND_RELEASE
    ).build()
    // Steering-wheel keys. During Spotify, next means the next Spotify song.
    // Own music keeps playing: no station key can cut it off by accident.
    private val stationKeys = Player.Commands.Builder().addAll(
        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
    ).build()
    private val spotifyKeys = Player.Commands.Builder().addAll(
        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
    ).build()

    override fun getState(): State {
        val filter = when {
            !station.autoAds -> "Zonder reclamefilter"
            context.settings.getBoolean("ads", true) -> "Filter aan"
            else -> "Filter uit"
        }
        val status = when {
            current.pendingLive -> "Na dit nummer live"
            current.filler -> current.status.ifEmpty { "Eigen muziek" }
            current.buffering && playing -> "Verbinden…"
            current.delay >= 1000 -> "${duration(current.delay)} achter live"
            else -> "Live"
        }
        val title = current.title.ifBlank { station.name }
        val subtitle = buildList {
            if (current.artist.isNotBlank() && current.artist != station.name) add(station.artistLabel(current.artist))
            if (!current.filler || current.pendingLive) add(station.name)
            add(status)
            if (!current.filler) add(filter)
        }.joinToString(" · ")
        val info = station.item().mediaMetadata.buildUpon()
            .setTitle(title).setArtist(subtitle).setAlbumTitle(filter).setSubtitle(subtitle)
            .setDescription(filter)
        if (!current.filler && current.artwork.isNotEmpty()) info.setArtworkUri(current.artwork.toUri())
        val metadata = info.build()
        val item = station.item().buildUpon().setMediaMetadata(metadata).build()
        // Every station sits in the playlist so next/previous move through them, wrapping around.
        val playlist = stations.map {
            val entry = if (it == station) item else it.item()
            MediaItemData.Builder(it.id).setMediaItem(entry).setMediaMetadata(entry.mediaMetadata)
                .setIsDynamic(true).setIsSeekable(false)
                .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().build()).build()
        }
        val keys = when {
            current.spotify -> spotifyKeys
            current.filler -> Player.Commands.EMPTY
            else -> stationKeys
        }
        val commands = supported.buildUpon().addAll(keys)
        val state = State.Builder()
        if (room.active && !room.waitingForSpotify) {
            val level = room.volume.level
            state.setDeviceInfo(DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMaxVolume(100).build())
            if (level != null) {
                commands.addAll(Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
                    Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS)
                state.setDeviceVolume(level.value).setIsDeviceMuted(level.muted)
            }
        }
        return state.setAvailableCommands(commands.build())
            .setRepeatMode(Player.REPEAT_MODE_ALL)
            .setPlayWhenReady(playing && !returning, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(when {
                !prepared -> Player.STATE_IDLE
                playing && current.buffering -> Player.STATE_BUFFERING
                else -> Player.STATE_READY
            })
            .setPlaylist(playlist).setCurrentMediaItemIndex(stations.indexOf(station))
            .setContentPositionMs(0).build()
    }

    override fun handleSetDeviceVolume(volume: Int, flags: Int): ListenableFuture<*> {
        room.volume.set(RoomLevel(volume.coerceIn(0, 100)))
        return Futures.immediateVoidFuture()
    }

    override fun handleSetDeviceMuted(muted: Boolean, flags: Int): ListenableFuture<*> {
        room.volume.level?.let { room.volume.set(it.copy(muted = muted)) }
        return Futures.immediateVoidFuture()
    }

    private fun audibleLevel() = room.volume.level?.takeUnless { it.muted }?.value ?: 0

    override fun handleIncreaseDeviceVolume(flags: Int) =
        handleSetDeviceVolume(audibleLevel() + 2, flags)

    override fun handleDecreaseDeviceVolume(flags: Int) =
        handleSetDeviceVolume(audibleLevel() - 2, flags)

    override fun handlePrepare(): ListenableFuture<*> {
        prepared = true
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(items: List<MediaItem>, index: Int, positionMs: Long): ListenableFuture<*> {
        val next = stations.find { it.id == items.getOrNull(index.coerceAtLeast(0))?.mediaId }
        if (next != null) switchTo(next)
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val next = stations.getOrNull(mediaItemIndex)
        when {
            current.spotify -> fill()
            next != null -> switchTo(next)
        }
        return Futures.immediateVoidFuture()
    }

    /** Changes station and keeps playing when the previous one was audible. */
    private fun switchTo(next: Station) {
        if (next == station) return
        val resume = playing
        // The relay belongs to the receiver, not to an individual station.
        // Never race the old STOP against a new LOAD on the same Cast app.
        stopStream(keepRoom = resume && room.active)
        station = next
        context.settings.edit { putString(STATION_KEY, next.id) }
        publish(current)
        if (resume) handleSetPlayWhenReady(true)
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady && playing) return Futures.immediateVoidFuture()
        resumeAfterFocus = false
        if (playWhenReady) {
            room.leaveSilent()
            sleepTimer.run()
            if (room.active || externalFocus || requestRadioFocus()) {
                setPlaying(true)
            } else {
                publish(current.copy(status = "Een andere app gebruikt het geluid. Probeer het opnieuw."))
            }
        } else {
            setPlaying(false)
            audioManager.abandonAudioFocusRequest(focus)
        }
        return Futures.immediateVoidFuture()
    }

    private fun requestRadioFocus() =
        audioManager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

    private fun transferFocus(external: Boolean) {
        if (externalFocus == external) return
        externalFocus = external
        resumeAfterFocus = false
        handler.removeCallbacks(comeBack)
        // A next Spotify song follows within a second, or not at all.
        if (!external) handler.postDelayed(comeBack, 1_000)
        if (external) {
            stream?.duck(false)
            audioManager.abandonAudioFocusRequest(focus)
        } else if (room.active) {
            if (playing) room.resume()
        } else if (playing && !requestRadioFocus()) {
            setPlaying(false)
            publish(current.copy(status = "Een andere app gebruikt het geluid. Probeer het opnieuw."))
            invalidateState()
        }
    }

    @SuppressLint("WakelockTimeout") // Released on pause, focus loss and service shutdown.
    private fun setPlaying(value: Boolean) {
        playing = value
        if (value) {
            prepared = true
            if (stream == null) {
                stream = Stream(context, station, room, ::transferFocus, { if (playing) pause() }) { update ->
                    if (current != update) {
                        current = update
                        if (playing) sleepTimer.observe(update)
                        publish(update)
                        invalidateState()
                    }
                }
            }
            if (!wake.isHeld) wake.acquire()
            if (!externalFocus) room.resume()
            stream?.play()
        } else {
            stream?.pause()
            room.pause()
            stream?.duck(false)
            if (wake.isHeld) wake.release()
        }
        holdWifi()
    }

    private fun holdWifi() {
        val needed = playing && room.active
        if (needed != wifi.isHeld) if (needed) wifi.acquire() else wifi.release()
    }

    // Radio song → music, or Spotify song → next Spotify song. Own music is never cut short.
    fun suggestions() = stream?.suggestions(current) ?: Bundle.EMPTY
    fun fill() { if (playing && (!current.filler || current.spotify)) stream?.skip() }
    fun goLive() { stream?.live() }

    /** Someone picks up the radio in the car. A speaker at home cannot be
     * stopped from there, so the sound moves along. */
    fun moveToCar() {
        if (!room.active) return
        val audible = playing && !externalFocus
        room.disconnect()
        if (audible && !requestRadioFocus()) pause()
    }

    fun route(args: Bundle): ListenableFuture<SessionResult> {
        val id = args.getString("id", "")
        fun result(code: Int) = Futures.immediateFuture(SessionResult(code))
        return when (args.getString("action")) {
            RoomOutput.SCAN -> room.scan()
            RoomOutput.MORE -> room.more(args.getInt("count"))
            RoomOutput.CANCEL -> {
                room.cancelSearch()
                result(SessionResult.RESULT_SUCCESS)
            }
            RoomOutput.CHECK -> room.check(id)
            RoomOutput.STOP -> {
                if (room.active) {
                    if (!room.waitingForSpotify) handleSetPlayWhenReady(false)
                    room.disconnect()
                }
                result(SessionResult.RESULT_SUCCESS)
            }
            RoomOutput.CAST_NOW -> {
                if (room.waitingForSpotify) {
                    stream?.castNow()
                    if (!playing) handleSetPlayWhenReady(true)
                }
                result(SessionResult.RESULT_SUCCESS)
            }
            RoomOutput.SELECT -> {
                val busy = stream?.externalBusy == true || externalFocus
                if (busy && !args.containsKey(RoomOutput.AFTER_SONG)) {
                    val choice = Bundle().apply { putBoolean(RoomOutput.ASK_TIMING, true) }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, choice))
                }
                val wait = busy && args.getBoolean(RoomOutput.AFTER_SONG)
                if (!room.select(id, args.getString("fingerprint"), wait)) return result(SessionError.ERROR_BAD_VALUE)
                // select() disables new Spotify requests before the old one
                // finishes, so another ad cannot race the selected speaker.
                audioManager.abandonAudioFocusRequest(focus)
                if (busy && !wait) stream?.castNow()
                if (!playing) handleSetPlayWhenReady(true)
                else if (!externalFocus) room.resume()
                invalidateState()
                result(SessionResult.RESULT_SUCCESS)
            }
            else -> result(SessionError.ERROR_BAD_VALUE)
        }
    }

    fun setSleep(minutes: Int): Boolean {
        if (!sleepTimer.set(minutes, current)) return false
        publish(current)
        return true
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (key == STATION_KEY) return
        if (key == OWN_SONGS) stream?.reload() else stream?.configure()
        invalidateState()
    }

    private fun stopStream(keepRoom: Boolean = false) {
        resumeAfterFocus = false
        if (keepRoom) {
            playing = false
            stream?.pause()
        } else setPlaying(false)
        audioManager.abandonAudioFocusRequest(focus)
        stream?.close()
        stream = null
        externalFocus = false
        current = NowPlaying()
        prepared = false
    }

    override fun handleStop(): ListenableFuture<*> {
        sleepTimer.clear()
        stopStream()
        room.disconnect()
        publish(current)
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        sleepTimer.clear()
        handler.removeCallbacksAndMessages(null)
        context.settings.unregisterOnSharedPreferenceChangeListener(this)
        stopStream()
        room.release()
        return Futures.immediateVoidFuture()
    }
}
