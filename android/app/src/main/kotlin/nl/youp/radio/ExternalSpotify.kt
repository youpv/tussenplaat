package nl.youp.radio

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService

/**
 * Exists only so the user can grant this app access to active media sessions
 * (MediaSessionManager.getActiveSessions requires an enabled listener component).
 * It overrides nothing: notifications are neither read nor processed. Register it in the
 * manifest with an empty `default_filter_types`.
 */
class ExternalSessionAccess : NotificationListenerService() {
    companion object {
        fun component(context: Context) = ComponentName(context, ExternalSessionAccess::class.java)

        fun isGranted(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java)
                ?.isNotificationListenerAccessGranted(component(context)) == true

        /** Opens the per-app toggle on Android 11+, the listener list before that. Use resolveActivity as fallback check. */
        fun settingsIntent(context: Context): Intent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(context).flattenToString())
            } else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
}

internal class ExternalSpotifySource(private val context: Context) : ExternalSource {
    private val handler = Handler(Looper.getMainLooper())
    override val allowedPackage = ExternalPlayer.SPOTIFY_PACKAGE

    override fun hasAccess() = ExternalSessionAccess.isGranted(context)

    override fun session(): ExternalPort? {
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return null
        val access = ExternalSessionAccess.component(context)
        val controller = if (Build.VERSION.SDK_INT >= 37) {
            // From Android 17 we can ask the OS for just the selected app.
            manager.getActiveSessionsForPackage(allowedPackage, access).firstOrNull()
                ?.let { MediaController(context, it) }
        } else manager.getActiveSessions(access).firstOrNull { it.packageName == allowedPackage }
        return controller?.let { ExternalControllerPort(it, handler) }
    }
}

/** Test source: only a controller of a session owned by this app's own package. */
internal class ExternalOwnSource(ownPackage: String, private val controller: MediaController) : ExternalSource {
    private val handler = Handler(Looper.getMainLooper())
    override val allowedPackage = ownPackage
    override fun hasAccess() = true
    override fun session(): ExternalPort? =
        controller.takeIf { it.packageName == allowedPackage }?.let { ExternalControllerPort(it, handler) }
}

internal class ExternalControllerPort(private val controller: MediaController, private val handler: Handler) : ExternalPort {
    private var callback: MediaController.Callback? = null

    override val packageName: String get() = controller.packageName

    override fun snapshot(): ExternalSnapshot? {
        val playback = controller.playbackState ?: return null
        val actions = playback.actions
        fun has(action: Long) = actions and action != 0L
        val position = playback.position.takeIf { it != PlaybackState.PLAYBACK_POSITION_UNKNOWN && it >= 0 }
        return ExternalSnapshot(
            state = state(playback.state),
            local = controller.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL,
            positionMs = position,
            updatedAtMs = playback.lastPositionUpdateTime,
            speed = playback.playbackSpeed,
            canPlay = has(PlaybackState.ACTION_PLAY) || has(PlaybackState.ACTION_PLAY_PAUSE),
            canPause = has(PlaybackState.ACTION_PAUSE) || has(PlaybackState.ACTION_PLAY_PAUSE),
            canSeek = has(PlaybackState.ACTION_SEEK_TO),
            canNext = has(PlaybackState.ACTION_SKIP_TO_NEXT),
            canPlayId = has(PlaybackState.ACTION_PLAY_FROM_MEDIA_ID),
            track = track(controller.metadata),
        )
    }

    override fun play() = controller.transportControls.play()
    override fun queue(): List<SpotifyChoice> {
        val active = controller.playbackState?.activeQueueItemId
        val entries = controller.queue.orEmpty()
        val from = entries.indexOfFirst { it.queueId == active } + 1
        return entries.asSequence().drop(from).take(32).mapNotNull { item ->
            val info = item.description
            val uri = info.mediaId?.takeIf(SpotifyChoice.trackUri::matches) ?: return@mapNotNull null
            val title = info.title?.toString()?.trim()?.take(240).orEmpty()
            val artist = info.subtitle?.toString()?.substringBefore(" • ")?.trim()?.take(180).orEmpty()
            if (item.queueId < 0 || title.isBlank() || artist.isBlank()) return@mapNotNull null
            val duration = info.extras?.getLong(MediaMetadata.METADATA_KEY_DURATION)
                ?.takeIf { it in 30_000L..900_000L }?.toInt() ?: 0
            SpotifyChoice(uri, artist, title, duration, queueId = item.queueId)
        }.distinctBy { it.uri }.toList()
    }

    override fun playTrack(choice: SpotifyChoice) {
        if (choice.queueId >= 0) controller.transportControls.skipToQueueItem(choice.queueId)
        else controller.transportControls.playFromMediaId(choice.uri, null)
    }
    override fun next() = controller.transportControls.skipToNext()
    override fun pause() = controller.transportControls.pause()
    override fun seekTo(positionMs: Long) = controller.transportControls.seekTo(positionMs)

    override fun observe(observer: ExternalObserver) {
        unobserve()
        val next = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = observer.changed()
            override fun onMetadataChanged(metadata: MediaMetadata?) = observer.changed()
            override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = observer.changed()
            override fun onSessionDestroyed() = observer.gone()
        }
        controller.registerCallback(next, handler)
        callback = next
    }

    override fun unobserve() {
        callback?.let(controller::unregisterCallback)
        callback = null
    }

    private fun state(state: Int) = when (state) {
        PlaybackState.STATE_PLAYING -> ExternalState.PLAYING
        PlaybackState.STATE_PAUSED -> ExternalState.PAUSED
        PlaybackState.STATE_STOPPED -> ExternalState.STOPPED
        PlaybackState.STATE_ERROR -> ExternalState.ERROR
        PlaybackState.STATE_NONE -> ExternalState.NONE
        // Buffering, connecting, skipping, seeking: transitional, never a decision on its own.
        else -> ExternalState.TRANSITION
    }

    private fun track(metadata: MediaMetadata?): ExternalTrack? {
        metadata ?: return null
        val id = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        if (id == null && title == null) return null
        val artist = (metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))?.substringBefore(" • ")
        val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0 }
        // Without a media id: title/artist/album only. Duration often arrives later and must not look like a new track.
        val key = id ?: listOf(title, artist, album).joinToString("\u0000")
        return ExternalTrack(key, title, artist, album, duration)
    }
}

internal class ExternalMainClock : ExternalClock {
    private val handler = Handler(Looper.getMainLooper())
    override fun now() = SystemClock.elapsedRealtime()
    override fun isMainThread() = Looper.myLooper() == Looper.getMainLooper()
    override fun after(delayMs: Long, block: () -> Unit): () -> Unit {
        val runnable = Runnable(block)
        handler.postDelayed(runnable, delayMs)
        return { handler.removeCallbacks(runnable) }
    }
}
