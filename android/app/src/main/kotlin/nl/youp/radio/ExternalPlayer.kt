package nl.youp.radio

import android.content.Context
import android.media.session.MediaController

/**
 * Main-thread transport controls for one user-prepared Android MediaSession.
 * A request first reports Rejected or Started. Only a started request can report
 * Finished. The remote app owns all audio, gain, playback and queue management.
 */
interface ExternalPlayer {
    /** Actuele beschikbaarheid, voor UI en voor de keuze vóór [start]. Doet geen commando's. */
    fun status(): ExternalStatus

    /** Vraag een passende opname aan, of gebruik het klaargezette nummer bij een eenvoudige speler. */
    fun start(requestId: Long): ExternalReason?

    /** Vervang het Spotify-nummer binnen hetzelfde radioblok. */
    fun next(requestId: Long): Boolean

    /** Pauzeert alleen als dit verzoek door ons speelt. Event: Paused(REQUESTED). */
    fun pause(requestId: Long): Boolean

    /** Hervat alleen dit verzoek als de sessie gepauzeerd is. Event: Resumed. */
    fun resume(requestId: Long): Boolean

    /**
     * Laat het verzoek los zonder Spotify aan te raken (behalve een nog onbevestigde start, die wordt
     * gepauzeerd). Event: Finished(CALLER) of Rejected(CALLER).
     */
    fun finish(requestId: Long)

    /** Resterende tijd van het huidige nummer, alleen als duur en positie bekend zijn en het speelt. */
    fun remainingMs(requestId: Long): Long?

    /** Als [finish] voor het lopende verzoek; daarna geen events meer. */
    fun release()

    companion object {
        const val SPOTIFY_PACKAGE = "com.spotify.music"
        const val SPOTIFY_TAIL_MS = 3_000L

        /** Productie: alleen [SPOTIFY_PACKAGE], gevonden via [ExternalSessionAccess]. */
        fun spotify(context: Context, listener: ExternalListener): ExternalPlayer = spotify(context, listener, null, null)

        internal fun spotify(context: Context, listener: ExternalListener, discover: (() -> List<SpotifyChoice>)?,
                             select: ((ExternalTrack?, List<SpotifyChoice>) -> SpotifyChoice?)?): ExternalPlayer =
            ExternalSession(ExternalSpotifySource(context.applicationContext), ExternalMainClock(), listener,
                endLeadMs = SPOTIFY_TAIL_MS, select = select, discover = discover)

        /**
         * Debug/test vanuit eigen code: bedient alleen een controller van een eigen [android.media.session.MediaSession]
         * in dit package (bijv. `session.controller`). Een controller van een ander package wordt
         * nooit bediend; status geeft dan NO_SESSION. Geen runtime-schakelaar: alleen via code.
         */
        fun ownSession(context: Context, controller: MediaController, listener: ExternalListener): ExternalPlayer =
            ExternalSession(ExternalOwnSource(context.packageName, controller), ExternalMainClock(), listener)
    }
}

fun interface ExternalListener {
    fun onEvent(event: ExternalEvent)
}

/** Nummer zoals de sessie het publiceert. [key] is media-id of anders een samenstelling van de velden. */
data class ExternalTrack(
    val key: String,
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long?,
)

/** [reason] null betekent: klaar om te starten. [requestId] is het verzoek dat de sessie nu vasthoudt. */
data class ExternalStatus(val reason: ExternalReason?, val track: ExternalTrack?, val requestId: Long?) {
    val ready: Boolean get() = reason == null
}

enum class ExternalReason {
    /** Gebruiker heeft [ExternalSessionAccess] (nog) niet aangezet, of de toegang is ingetrokken. */
    NO_ACCESS,
    /** Geen actieve mediasessie van het gekozen package (app dicht, sessie verlopen). */
    NO_SESSION,
    /** De sessie speelt op een ander apparaat (bijv. Spotify Connect/Cast), niet lokaal. */
    REMOTE,
    /** Speelt al of is aan het laden: we nemen niets over. */
    ALREADY_PLAYING,
    /** Niet gepauzeerd (gestopt, fout of geen toestand). */
    NOT_PAUSED,
    /** Geen metadata: er is geen nummer klaargezet. */
    NO_TRACK,
    /** Sessie biedt geen play of pause aan. */
    NO_CONTROLS,
    /** Play verstuurd, maar binnen de termijn geen PLAYING. Ons play is weer gepauzeerd. */
    NO_CONFIRMATION,
    /** Sessie verdween tijdens het starten. */
    SESSION_GONE,
    /** Beëindigd door de aanroeper: [ExternalPlayer.finish], nieuw [ExternalPlayer.start] of release. */
    CALLER,
}

enum class ExternalEnd {
    /** Geplande terugkeer, drie seconden voor het einde van een Spotify-nummer. */
    TAIL,
    /** Nummer liep tot het eind; het volgende nummer of de herhaling is gepauzeerd, of de queue stopte. */
    NATURAL,
    /** Volgende nummer begon maar de duur was onbekend, dus einde niet zeker; wel gepauzeerd. */
    TRACK_CHANGED,
    /** Gebruiker wisselde van nummer vóór het einde; Spotify speelt door, wij laten los. */
    SKIPPED,
    /** Sessie gestopt (niet aan het eind van het nummer). */
    STOPPED,
    /** Sessie meldt een fout. */
    FAILED,
    /** Sessie verdween (app gesloten of gecrasht). */
    SESSION_GONE,
    /** Afspelen verhuisde naar een ander apparaat. */
    REMOTE,
    /** Losgelaten door de aanroeper. */
    CALLER,
}

enum class ExternalPauseCause {
    /** Via [ExternalPlayer.pause] / [ExternalPlayer.resume]. */
    REQUESTED,
    /** Gebruiker, audiofocus of andere app; Android maakt dat onderscheid niet zichtbaar. */
    EXTERNAL,
}

enum class ExternalPick { DISCOVERY, QUEUE }

sealed interface ExternalEvent {
    val requestId: Long

    /** PLAYING bevestigd. [fromStart]: positie stond bij bevestiging binnen de eerste seconden. */
    data class Started(override val requestId: Long, val track: ExternalTrack, val fromStart: Boolean,
                       val pick: ExternalPick? = null) : ExternalEvent

    /** Andere metadata, ook bij een volgende keuze binnen hetzelfde verzoek. */
    data class Metadata(override val requestId: Long, val track: ExternalTrack,
                        val pick: ExternalPick? = null) : ExternalEvent

    data class Paused(override val requestId: Long, val cause: ExternalPauseCause) : ExternalEvent

    data class Resumed(override val requestId: Long, val cause: ExternalPauseCause) : ExternalEvent

    /** Laden/haperen tijdens afspelen begint (true) of is voorbij (false). Geen einde. */
    data class Stalled(override val requestId: Long, val stalled: Boolean) : ExternalEvent

    /** Terminaal vóór start: er speelt niets door dit verzoek. */
    data class Rejected(override val requestId: Long, val reason: ExternalReason) : ExternalEvent

    /** Terminaal na [Started]. [track] is het nummer dat speelde. */
    data class Finished(override val requestId: Long, val end: ExternalEnd, val track: ExternalTrack?) : ExternalEvent
}
