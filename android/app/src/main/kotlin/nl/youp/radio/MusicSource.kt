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
        null -> "Spotify staat klaar. Radio kiest op stijl en speelduur. Als Spotify een directe keuze weigert, zoekt Radio verder in je wachtrij."
        ExternalReason.NO_ACCESS -> getString(R.string.spotify_revoked)
        ExternalReason.REMOTE -> "Kies in Spotify deze telefoon als afspeelapparaat."
        ExternalReason.ALREADY_PLAYING -> "Spotify speelt al. Pauzeer Spotify om Radio een nummer te laten kiezen."
        else -> getString(R.string.spotify_on)
    }
}
