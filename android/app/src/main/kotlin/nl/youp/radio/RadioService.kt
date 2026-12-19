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
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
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

@UnstableApi
class RadioService : MediaLibraryService() {
    private lateinit var session: MediaLibrarySession
    private lateinit var player: RadioPlayer
    private val controls = listOf(
        CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD).setDisplayName("Naar muziek")
            .setCustomIconResId(R.drawable.ic_music).setSessionCommand(skipCommand).build(),
        CommandButton.Builder(CommandButton.ICON_RADIO).setDisplayName("Naar live")
            .setCustomIconResId(R.drawable.ic_live).setSessionCommand(liveCommand).build()
    )
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) player.pause()
        }
    }

    override fun onCreate() {
        super.onCreate()
        player = RadioPlayer(this) { session.setSessionExtras(it.asExtras()) }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaLibrarySession.Builder(this, player, Browser())
            .setSessionActivity(open)
            .setMediaButtonPreferences(controls)
            .build()
        ContextCompat.registerReceiver(this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        unregisterReceiver(noisy)
        session.release()
        player.release()
        super.onDestroy()
    }

    private inner class Browser : MediaLibrarySession.Callback {
        private fun folder(id: String, name: String) = MediaItem.Builder().setMediaId(id).setMediaMetadata(
            MediaMetadata.Builder().setTitle(name).setIsBrowsable(true).setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS).build()).build()
        private val root = folder("radio", "Radio")
        private val stationsTab = folder("stations", "Zenders")

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ) = Futures.immediateFuture(LibraryResult.ofItem(root, params))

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

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (controller.uid != android.os.Process.myUid() && !controller.isTrusted &&
                !session.isMediaNotificationController(controller) && !session.isAutomotiveController(controller) &&
                !session.isAutoCompanionController(controller)) {
                return MediaSession.ConnectionResult.reject()
            }
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon().add(skipCommand).add(liveCommand).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(commands)
                .setMediaButtonPreferences(controls)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            val result = when (command.customAction) {
                skipCommand.customAction -> { player.fill(); SessionResult.RESULT_SUCCESS }
                liveCommand.customAction -> { player.goLive(); SessionResult.RESULT_SUCCESS }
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
    private var resumeAfterFocus = false
    // Only the controlled session owns audio focus while it plays. Keep the
    // radio service, decoder and listener's buffered position alive throughout.
    private var externalFocus = false
    private var playing = false
    private var prepared = false
    private var stream: Stream? = null
    private var station = stations.first()
    private var current = NowPlaying()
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

    override fun getState(): State {
        val filter = if (context.settings.getBoolean("ads", true)) "Filter aan" else "Filter uit"
        val status = when {
            current.pendingLive -> "Na dit nummer live"
            current.filler -> current.status.ifEmpty { "Eigen muziek" }
            current.buffering && playing -> "Verbinden…"
            current.delay >= 1000 -> "${duration(current.delay)} achter live"
            else -> "Live"
        }
        val title = current.title.ifBlank { station.name }
        val subtitle = buildList {
            if (current.artist.isNotBlank() && current.artist != station.name) add(current.artist)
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
        val data = MediaItemData.Builder(station.id).setMediaItem(item).setMediaMetadata(metadata)
            .setIsDynamic(true).setIsSeekable(false)
            .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().build()).build()
        return State.Builder().setAvailableCommands(supported)
            .setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(when {
                !prepared -> Player.STATE_IDLE
                playing && current.buffering -> Player.STATE_BUFFERING
                else -> Player.STATE_READY
            })
            .setPlaylist(listOf(data)).setCurrentMediaItemIndex(0)
            .setContentPositionMs(0).build()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        prepared = true
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(items: List<MediaItem>, index: Int, positionMs: Long): ListenableFuture<*> {
        val next = stations.find { it.id == items.getOrNull(index.coerceAtLeast(0))?.mediaId }
        if (next != null && next != station) {
            stopStream()
            station = next
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        resumeAfterFocus = false
        if (playWhenReady) {
            if (externalFocus || requestRadioFocus()) {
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
        if (external) {
            stream?.duck(false)
            audioManager.abandonAudioFocusRequest(focus)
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
                stream = Stream(context, station, ::transferFocus, { if (playing) pause() }) { update ->
                    if (current != update) {
                        current = update
                        publish(update)
                        invalidateState()
                    }
                }
            }
            if (!wake.isHeld) wake.acquire()
            stream?.play()
        } else {
            stream?.pause()
            stream?.duck(false)
            if (wake.isHeld) wake.release()
        }
    }

    fun fill() { if (playing && !current.filler) stream?.skip() }
    fun goLive() { stream?.live() }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (key == "library") stream?.reload() else stream?.configure()
        invalidateState()
    }

    private fun stopStream() {
        resumeAfterFocus = false
        setPlaying(false)
        audioManager.abandonAudioFocusRequest(focus)
        stream?.close()
        stream = null
        externalFocus = false
        current = NowPlaying()
        prepared = false
    }

    override fun handleStop(): ListenableFuture<*> {
        stopStream()
        publish(current)
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        context.settings.unregisterOnSharedPreferenceChangeListener(this)
        stopStream()
        return Futures.immediateVoidFuture()
    }
}
