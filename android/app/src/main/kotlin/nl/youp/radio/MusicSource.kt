package nl.youp.radio

import android.content.Context
import android.content.Intent
import android.provider.Settings

internal const val SPOTIFY_SOURCE = "spotify"
internal const val SPOTIFY_PACKAGE = ExternalPlayer.SPOTIFY_PACKAGE

internal fun Context.hasMusicAccess() = ExternalSessionAccess.isGranted(this)

internal fun Context.musicAccessIntent(): Intent =
    ExternalSessionAccess.settingsIntent(this).takeIf { it.resolveActivity(packageManager) != null }
        ?: Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

internal fun Context.sourceHint(): String {
    val player = ExternalPlayer.spotify(this) {}
    val status = try { player.status() } finally { player.release() }
    return when (status.reason) {
        null -> status.track?.title?.let { "Klaar voor het volgende blok\n$it" } ?: "Spotify staat klaar."
        ExternalReason.NO_ACCESS -> getString(R.string.spotify_revoked)
        ExternalReason.REMOTE -> "Kies in Spotify deze telefoon als afspeelapparaat."
        ExternalReason.ALREADY_PLAYING -> "Spotify speelt al. Pauzeer het nummer om het klaar te zetten."
        else -> getString(R.string.spotify_on)
    }
}
