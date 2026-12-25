package nl.youp.radio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The socket keeps advancing independently of the phone screen and the audible playhead. */
internal class Stream(
    private val context: Context,
    private val station: Station,
    private val room: RoomOutput,
    private val transferFocus: (Boolean) -> Unit,
    private val pauseFromSource: () -> Unit,
    private val publish: (NowPlaying) -> Unit,
) {
    private val radio = NativeRadio(station.id)
    private val selection = SpotifySelection(station.id == "klassiek", SpotifyHistory.shared, radio::rank)
    private val suggestions = SpotifySearch(context) { selection.addResults(it) }
    private val source = MusicHandoff(radio, transferFocus, pauseFromSource) {
        ExternalPlayer.spotify(context, it, selection::discover) { current, available ->
            selection.choose(current, available).also { prepareSpotify(available.filter { it.queueId >= 0 }) }
        }
    }
    private val main = Handler(Looper.getMainLooper())
    // Audio output, stream and playlist occupy three workers. The history
    // socket must open alongside the initial MP3 scan, within the same burst.
    private val workers = object : ThreadPoolExecutor(5, 5, 5, TimeUnit.SECONDS, LinkedBlockingQueue()) {
        init { allowCoreThreadTimeOut(true) }
        override fun terminated() { radio.close() }
    }
    @Volatile private var closed = false
    @Volatile private var paused = true
    /** After a pause, until sound arrives again. */
    @Volatile private var resumed = false
    @Volatile private var outputGain = 1f
    @Volatile private var sleepGain = 1f
    @Volatile private var reconnecting = false
    @Volatile private var audioError = false
    @Volatile private var libraryError = false
    @Volatile private var firstPacketAt = 0L
    private val library = MusicLibrary(context)
    private val folder = MusicFolder.of(context)
    private var fromFolder = emptyList<FolderTrack>()
    private val folderChanged: () -> Unit = {
        try {
            if (!closed) workers.execute(::loadFolder)
        } catch (_: RejectedExecutionException) {
            // The station was changed at this moment.
        }
    }
    private var spotifyEnabled = false
    val externalBusy: Boolean get() = source.busy
    fun castNow() = source.castNow()
    private val guide = ProgrammeGuide(context, station)
    private var selected = emptyList<Programme>()
    @Volatile private var awaitingGuide = guide.ignored.isNotEmpty() &&
        guide.schedule().none { System.currentTimeMillis() in it.startMs until it.endMs }

    // The next station and the next start continue where this one stopped.
    private var filler = ""
    private fun remember(state: NowPlaying) {
        val song = if (state.filler && !state.spotify) state.artist + "\n" + state.title else ""
        if (song == filler) return
        filler = song
        if (song.isNotEmpty()) context.settings.edit { putString(HEARD, radio.heard().joinToString("\n")) }
    }

    init {
        context.settings.getString(HEARD, null)?.let { radio.remember(it.lines().toTypedArray()) }
        configure()
        workers.execute {
            try {
                selection.load(context.assets.open("spotify.tsv").reader())
            } catch (error: IOException) {
                Log.w("Radio", "Spotify-lijst niet beschikbaar", error)
            }
        }
        reload()
        folder.listen(folderChanged)
        folderChanged()
        folder.refresh()
        workers.execute { background { readStream() } }
        workers.execute { background { readPlaylist() } }
        workers.execute { background { playAudio() } }
        main.post(object : Runnable {
            override fun run() {
                if (closed) return
                val state = source.describe(radio.snapshot())
                remember(state)
                val message = when {
                    audioError -> "Geen geluidsuitvoer. Opnieuw verbinden…"
                    reconnecting -> "Verbinding verbroken. Opnieuw verbinden…"
                    libraryError && state.librarySize == 0 -> "Geen muziek beschikbaar. Controleer de opslagruimte."
                    else -> state.status
                }
                publish(state.copy(status = message))
                main.postDelayed(this, 500)
            }
        })
    }

    private fun browseSpotify() {
        if (spotifyEnabled && !closed && !paused && context.hasMusicAccess())
            selection.seed?.let(suggestions::find)
    }

    private fun prepareSpotify(queue: List<SpotifyChoice>? = null) {
        if (!spotifyEnabled || closed) return
        workers.execute {
            try {
                val upcoming = queue ?: ExternalSpotifySource(context).run {
                    if (!hasAccess()) return@execute
                    val port = session() ?: return@execute
                    if (port.snapshot()?.local != true) return@execute
                    port.queue()
                }
                selection.prepare(upcoming) { !closed && context.settings.getBoolean(SPOTIFY_SOURCE, false) }
            } catch (_: SecurityException) {
                // Access was revoked between getting the session and reading its queue.
            }
        }
    }

    private fun background(work: () -> Unit) {
        try {
            work()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    // Icecast sends a fixed-size burst. The lower bitrate contains more of
    // the recent past, so the detector can hear an earlier ad separator.
    private fun history(url: String): ByteArray? {
        val socket = connection(url)
        return try {
            socket.connectTimeout = 1_000
            socket.readTimeout = 1_000
            socket.setRequestProperty("Accept-Encoding", "identity")
            socket.inputStream.use { input ->
                if (socket.responseCode != 200 || socket.contentType?.startsWith("audio/mpeg") != true ||
                    socket.getHeaderFieldInt("icy-metaint", 0) != 0) return null
                ByteArray(384 * 1024).also { DataInputStream(input).readFully(it) }
            }
        } catch (_: IOException) {
            null
        } finally {
            socket.disconnect()
        }
    }

    private fun readStream() {
        val buffer = ByteArray(8192)
        // Icecast repeats the last seconds on a new connection and the engine
        // removes the overlap. A quick reconnect is therefore inaudible.
        var retry = FIRST_RETRY
        var fallback = false
        while (!closed) {
            while (paused && !closed) Thread.sleep(100)
            if (closed) return
            val earlier = if (firstPacketAt == 0L && Options(context.settings).ads)
                station.historyStream?.let { url -> workers.submit<ByteArray?> { history(url) } }
            else null
            val mount = station.tritonMount
            val triton = if (mount != null && !fallback) Triton(mount, radio::streamTitle, radio::preRoll) { track ->
                radio.metadata(track.artist, track.title, "", track.startMs, track.endMs)
            } else null
            fallback = false
            val socket = connection(if (triton == null) station.stream else "${station.stream}?sbmid=${triton.session}")
            socket.readTimeout = STALL
            var received = false
            try {
                if (triton == null) socket.setRequestProperty("Icy-MetaData", "1")
                else socket.setRequestProperty("Range", "bytes=0-")
                socket.setRequestProperty("Accept-Encoding", "identity")
                socket.inputStream.use { input ->
                    if ((socket.responseCode != 200 && socket.responseCode != 206) ||
                        socket.contentType?.startsWith("audio/") != true)
                        throw IOException("Geen audiostream")
                    val interval = socket.getHeaderFieldInt("icy-metaint", 0).coerceIn(0, 1_048_576)
                    radio.connect(interval, resumed)
                    if (interval == 0) triton?.start(socket.url, workers)
                    while (!closed && !paused && triton?.unsupported != true) {
                        val n = input.read(buffer)
                        if (n < 0) throw EOFException()
                        received = true
                        if (firstPacketAt == 0L) {
                            // Receiving the prefix took up to 818 ms in the live test.
                            // Start the primary burst timer only when decoding can begin.
                            try {
                                earlier?.get(1, TimeUnit.SECONDS)?.let(radio::history)
                            } catch (_: TimeoutException) {
                                earlier?.cancel(true)
                            } catch (error: ExecutionException) {
                                Log.w("Radio", "Eerdere audio niet beschikbaar", error.cause)
                            }
                            firstPacketAt = SystemClock.elapsedRealtime()
                        }
                        if (triton == null) radio.feed(buffer, n)
                        else triton.audio(n) { radio.feed(buffer, n) }
                        resumed = false
                        reconnecting = false
                        retry = FIRST_RETRY
                    }
                    fallback = triton?.unsupported == true
                }
            } catch (error: IOException) {
                if (triton != null && !received) {
                    fallback = true
                    continue
                }
                if (!closed) {
                    reconnecting = true
                    Log.w("Radio", "Stream onderbroken", error)
                }
            } finally {
                earlier?.cancel(true)
                triton?.close()
                socket.disconnect()
            }
            if (!closed && reconnecting) {
                Thread.sleep(retry)
                retry = minOf(retry * 2, 15_000L)
            }
        }
    }

    private fun readPlaylist() {
        var previous: List<BroadcastTrack> = emptyList()
        while (!closed) {
            while (paused && !closed) Thread.sleep(250)
            if (closed) return
            try {
                guide.refresh(System.currentTimeMillis())
                updateProgrammes()
            } catch (error: Exception) {
                if (!closed) Log.w("Radio", "Programmagids tijdelijk niet beschikbaar", error)
            } finally {
                awaitingGuide = false
            }
            val request = connection(station.playlist)
            try {
                val tracks = request.inputStream.bufferedReader().use { station.parse(it.readText()) }
                if (tracks != previous) {
                    selection.onAir(tracks)
                    main.post(::browseSpotify)
                    for (track in tracks.takeLast(12)) {
                        val local = CoverProvider.local(context, track.artwork, load = false)
                        radio.metadata(track.artist, track.title, local, track.startMs, track.endMs)
                    }
                    previous = tracks
                }
                tracks.lastOrNull()?.let { track ->
                    val local = CoverProvider.local(context, track.artwork, load = true)
                    if (local.isNotEmpty())
                        radio.metadata(track.artist, track.title, local, track.startMs, track.endMs)
                }
            } catch (error: Exception) {
                if (!closed) Log.w("Radio", "Afspeellijst tijdelijk niet beschikbaar", error)
            } finally {
                request.disconnect()
            }
            Thread.sleep(if (station.id == "radio10" || station.id == "sky") 60_000 else 20_000)
        }
    }

    private fun playAudio() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val pcm = ShortArray(960 * 2)
        val stereo = AudioFormat.CHANNEL_OUT_STEREO
        val pcm16 = AudioFormat.ENCODING_PCM_16BIT
        var position = 0
        var count = 0
        while (!closed) {
            var output: AudioTrack? = null
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setEncoding(pcm16)
                        .setChannelMask(stereo).build())
                    .setBufferSizeInBytes(maxOf(96_000, 2 * AudioTrack.getMinBufferSize(48000, stereo, pcm16)))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                output = track
                audioError = false
                var appliedGain = 1f
                while (!closed) {
                    if (paused) {
                        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                        Thread.sleep(30)
                        continue
                    }
                    val remote = room.active
                    val link = room.link
                    if (remote) {
                        if (track.playState != AudioTrack.PLAYSTATE_STOPPED) {
                            track.pause()
                            track.flush()
                            track.stop()
                        }
                        if (link?.canWrite != true) {
                            Thread.sleep(20)
                            continue
                        }
                    }
                    if (position == count) {
                        // Wait for the initial Icecast burst. Choosing a cursor halfway
                        // through those ~21 seconds added a second, unwanted buffer.
                        val startup = SystemClock.elapsedRealtime() - firstPacketAt
                        if (firstPacketAt == 0L || startup < 850 || (awaitingGuide && startup < 2_500)) {
                            Thread.sleep(20)
                            continue
                        }
                        count = radio.render(pcm) * 2
                        position = 0
                        if (count == 0) {
                            Thread.sleep(10)
                            continue
                        }
                    }
                    val gain = outputGain * sleepGain
                    if (remote && link != null) {
                        // AudioTrack normally provides the clock. The room link
                        // does so while the receiver owns the sound.
                        if (paused || closed || link !== room.link) continue
                        link.write(pcm, position, count, gain * room.volume.gain)
                        position = count
                        continue
                    }
                    if (paused || closed || room.active) continue
                    if (gain != appliedGain) {
                        track.setVolume(gain)
                        appliedGain = gain
                    }
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                    val written = track.write(pcm, position, count - position, AudioTrack.WRITE_BLOCKING)
                    if (written < 0) throw IllegalStateException("AudioTrack $written")
                    position += written
                }
            } catch (error: IllegalStateException) {
                audioError = true
                Log.w("Radio", "Geluidsuitvoer onderbroken", error)
                Thread.sleep(1_000)
            } finally {
                output?.release()
            }
        }
    }

    fun configure() {
        val o = Options(context.settings)
        // The receiver holds the first seconds of the buffer. Look that much
        // further ahead, or an ad could leave the phone before it is recognised.
        val lookahead = o.lookahead + if (room.active) RoomLink.LEAD_SECONDS else 0
        radio.configure(lookahead, o.ads && station.autoAds, o.news && station.newsAndTalk, o.talk && station.newsAndTalk)
        radio.skippedSongs(context.settings)
        val requested = !room.active && context.settings.getBoolean(SPOTIFY_SOURCE, false)
        source.configure(requested)
        if (spotifyEnabled != requested) {
            spotifyEnabled = requested
            if (requested && !paused) {
                prepareSpotify()
                browseSpotify()
            } else if (!requested) {
                suggestions.stop()
                selection.clearResults()
            }
        }
        updateProgrammes()
    }

    @Synchronized private fun updateProgrammes() {
        val next = guide.selected()
        if (next != selected) {
            radio.programmes(next.toTypedArray())
            selected = next
        }
    }
    fun reload() = workers.execute(::loadLibrary)
    private fun loadLibrary() {
        try {
            library.load(radio)
            libraryError = false
        } catch (error: IOException) {
            libraryError = true
            Log.w("Radio", "Muziekbibliotheek niet beschikbaar", error)
        }
    }

    // Every batch of new songs arrives here, also while music plays.
    @Synchronized private fun loadFolder() {
        val songs = folder.songs
        if (closed || songs === fromFolder) return
        fromFolder = songs
        radio.folder(songs.toTypedArray())
    }

    fun play() {
        source.play()
        if (paused && firstPacketAt != 0L) resumed = true
        paused = false
        prepareSpotify()
        browseSpotify()
    }
    fun pause() {
        paused = true
        suggestions.stop()
        source.pause()
    }
    fun duck(quiet: Boolean) { outputGain = if (quiet) .2f else 1f }
    fun sleepVolume(gain: Float) { sleepGain = gain }
    fun suggestions(current: NowPlaying) = selection.suggestions(current.artist, current.title)
    fun skip() {
        if (!paused && !source.next()) radio.skip()
    }
    fun live() = radio.live()
    fun close() {
        closed = true
        folder.ignore(folderChanged)
        suggestions.stop()
        source.close()
        workers.shutdownNow()
    }

    companion object {
        private const val HEARD = "heard_songs"
        private const val FIRST_RETRY = 250L
        // A stream sends several packets a second. Waiting 12 s for a dead
        // connection used up the entire 12 s buffer and then fell silent.
        private const val STALL = 4_000
        val audioAttributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    }
}
