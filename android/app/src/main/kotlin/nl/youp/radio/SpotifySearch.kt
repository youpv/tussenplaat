package nl.youp.radio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.service.media.MediaBrowserService
import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/**
 * Ask the installed Android music service for other songs by the artist on
 * air. Some versions only publish their queue or restrict browsing to cars.
 * Don't wait on the audio thread, impersonate a car, or start a second player.
 */
internal class SpotifySearch(
    private val context: Context,
    private val deliver: (List<SpotifyChoice>) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var last = ""
    private var disabled = false
    private var connection: ListenableFuture<MediaBrowser>? = null
    private var generation = 0
    private val timeout = Runnable { cancel() }

    fun find(artist: String) {
        val name = artist.trim().take(180)
        if (disabled || name.isEmpty() || last.equals(name, true)) return
        cancel()
        last = name
        val request = generation
        val service = component()
        if (service == null) {
            disabled = true
            return
        }
        try {
            val token = SessionToken(context, service)
            val client = MediaBrowser.Builder(context, token).setListener(object : MediaBrowser.Listener {
                override fun onSearchResultChanged(
                    browser: MediaBrowser, query: String, itemCount: Int, params: MediaLibraryService.LibraryParams?,
                ) {
                    if (generation != request || query != name) return
                    if (itemCount <= 0) { cancel(); return }
                    val result = browser.getSearchResult(query, 0, minOf(itemCount, 25), params)
                    result.addListener({
                        if (generation != request) return@addListener
                        val songs = runCatching { result.get().value.orEmpty().mapNotNull(::recording) }.getOrDefault(emptyList())
                        cancel()
                        if (songs.isNotEmpty()) deliver(songs.distinctBy { it.uri })
                    }, context.mainExecutor)
                }
            }).buildAsync()
            connection = client
            handler.postDelayed(timeout, 7_000)
            client.addListener({
                if (generation != request) return@addListener
                val browser = runCatching { client.get() }.getOrNull()
                if (browser == null || !browser.isSessionCommandAvailable(SessionCommand.COMMAND_CODE_LIBRARY_SEARCH) ||
                    !browser.isSessionCommandAvailable(SessionCommand.COMMAND_CODE_LIBRARY_GET_SEARCH_RESULT)) {
                    disabled = true
                    cancel()
                    return@addListener
                }
                val accepted = browser.search(name, null)
                accepted.addListener(checked@{
                    if (generation != request) return@checked
                    val code = runCatching { accepted.get().resultCode }.getOrNull()
                    if (code != LibraryResult.RESULT_SUCCESS) {
                        disabled = code == LibraryResult.RESULT_ERROR_NOT_SUPPORTED ||
                            code == LibraryResult.RESULT_ERROR_PERMISSION_DENIED
                        cancel()
                    }
                }, context.mainExecutor)
            }, context.mainExecutor)
        } catch (_: IllegalArgumentException) {
            disabled = true
            cancel()
        } catch (_: SecurityException) {
            disabled = true
            cancel()
        }
    }

    @Suppress("DEPRECATION")
    private fun component(): ComponentName? {
        for (intent in listOf(MediaLibraryService.SERVICE_INTERFACE, MediaBrowserService.SERVICE_INTERFACE)) {
            val query = Intent(intent).setPackage(SPOTIFY_PACKAGE)
            val info = context.packageManager.queryIntentServices(query, 0).mapNotNull { it.serviceInfo }
                .firstOrNull { it.exported && it.enabled && it.packageName == SPOTIFY_PACKAGE &&
                    (it.permission == null || context.checkSelfPermission(it.permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
            if (info != null) return ComponentName(info.packageName, info.name)
        }
        return null
    }

    private fun cancel() {
        generation++
        handler.removeCallbacks(timeout)
        connection?.let { MediaController.releaseFuture(it) }
        connection = null
    }

    fun stop() {
        cancel()
        disabled = false
        last = ""
    }

    companion object {
        internal fun recording(item: MediaItem): SpotifyChoice? {
            val info = item.mediaMetadata
            if (info.isPlayable == false || !SpotifyChoice.trackUri.matches(item.mediaId)) return null
            val artist = (info.artist ?: info.subtitle)?.toString()?.substringBefore(" • ")?.trim()?.take(180)
            val title = info.title?.toString()?.trim()?.take(240)
            if (artist.isNullOrEmpty() || title.isNullOrEmpty()) return null
            val ms = info.durationMs?.takeIf { it in 30_000L..900_000L }?.toInt() ?: 0
            return SpotifyChoice(item.mediaId, artist, title, ms, style = info.genre?.toString()?.take(50).orEmpty(),
                era = (info.recordingYear ?: info.releaseYear)?.takeIf { it in 1900..2100 } ?: 0)
        }
    }
}
