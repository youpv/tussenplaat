package nl.youp.radio

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/** Changes when songs were added, so a playing station takes them along. */
internal const val OWN_SONGS = "library"
// Fifteen minutes of 16-bit WAV plus space for album art.
private const val MAX_TRACK_BYTES = 200 * 1024 * 1024

// Half of the cores: the radio usually plays meanwhile. 37 FLAC files, mostly
// 96 kHz, took a Galaxy S25 Ultra 69 s one by one and 13 s four at a time.
internal val IMPORT_THREADS = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)

/** Rethrows the first failure, after every other call has ended. */
internal fun <T, R> List<T>.mapParallel(work: (T) -> R): List<R> {
    if (size < 2) return map(work)
    val pool = Executors.newFixedThreadPool(minOf(size, IMPORT_THREADS))
    try {
        return pool.invokeAll(map { Callable { work(it) } }).map { it.get() }
    } catch (error: ExecutionException) {
        throw error.cause ?: error
    } finally {
        pool.shutdownNow()
    }
}

/** The bundled songs and the ones added one by one. See MusicFolder for a folder. */
internal class MusicLibrary(
    private val context: Context,
    private val inspect: (String, String) -> FolderTrack? = { path, label -> inspectTrack(path, label) },
) {
    private val personal = File(context.noBackupFilesDir, "library")
    private val bundled = File(context.noBackupFilesDir, "music")
    private val registered = mutableSetOf<String>()

    @Synchronized
    fun load(radio: NativeRadio) {
        bundled.mkdirs()
        context.assets.open("catalog.tsv").bufferedReader().useLines { rows ->
            rows.drop(1).forEach { row ->
                if (Thread.currentThread().isInterrupted) return
                val columns = row.split('\t')
                val (name, artist, title, style, year) = columns
                if (name in registered) return@forEach
                val file = File(bundled, name)
                if (!file.exists()) {
                    val tmp = File(bundled, "$name.tmp")
                    context.assets.open(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    if (!tmp.renameTo(file)) throw IOException("Kan muziek niet opslaan")
                }
                if (radio.register(file.path, artist, title, style, year.toInt(), columns[5].toFloat(),
                        columns[6].toFloat(), false)) registered.add(name)
            }
        }
        try {
            infos().filter { it.name !in registered }.mapParallel { info ->
                info.name to runCatching { read(info) }
                    .onFailure { Log.w("Radio", "Muziekbestand overgeslagen", it) }.getOrNull()
            }.forEach { (name, song) ->
                if (song != null && radio.register(song.path, song.artist, song.title, song.genre, song.year, song.bpm,
                        song.energy, true, song.frames, song.gain)) registered.add(name)
            }
        } catch (_: InterruptedException) {
            // The station was changed. The next one loads the library itself.
            Thread.currentThread().interrupt()
        }
    }

    private fun infos() = personal.listFiles().orEmpty().filter { it.extension == "json" }

    // Songs from before the measurements were kept are measured once more.
    private fun read(info: File): FolderTrack? {
        val track = FolderTrack.decode(JSONObject(info.readText())).copy(path = File(personal, info.nameWithoutExtension + ".mp3").path)
        if (track.frames > 0) return track
        val scan = inspect(track.path, track.title) ?: return null
        return track.copy(frames = scan.frames, bpm = scan.bpm, energy = scan.energy, gain = scan.gain)
            .also { info.replaceWith(it.encode().toString()) }
    }

    /** False for a song that was already there or cannot be used. */
    fun importTrack(uri: Uri): Boolean {
        personal.mkdirs()
        val label = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null }
        val tmp = File.createTempFile("in-", ".mp3", personal)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = try {
                context.contentResolver.openInputStream(uri) ?: return false
            } catch (_: FileNotFoundException) {
                // A document can disappear between listing and opening.
                return false
            }
            DigestInputStream(input, digest).use { stream ->
                tmp.outputStream().use { file ->
                    val buffer = ByteArray(262_144)
                    var total = 0L
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_TRACK_BYTES) return false
                        file.write(buffer, 0, read)
                    }
                }
            }
            val name = digest.digest().joinToString("") { "%02x".format(it) }
            val info = File(personal, "$name.json")
            if (info.exists()) return false
            val track = inspect(tmp.path, label.orEmpty()) ?: return false
            if (!tmp.renameTo(File(personal, "$name.mp3"))) throw IOException()
            info.replaceWith(track.encode().toString())
            return true
        } finally {
            tmp.delete()
        }
    }

    fun count() = infos().size
}

internal fun File.replaceWith(text: String) {
    val tmp = File.createTempFile("new-", ".tmp", parentFile)
    try {
        tmp.writeText(text)
        if (!tmp.renameTo(this)) throw IOException()
    } finally {
        tmp.delete()
    }
}

/** The path is a file, or a content URI for a song in the listener's folder. */
internal data class FolderTrack(
    val path: String, val artist: String, val title: String, val genre: String, val year: Int,
    /** Measured once, because that takes decoding the whole song. */
    val frames: Long = 0, val bpm: Float = 0f, val energy: Float = -1f, val gain: Float = 1f,
) {
    fun encode(): JSONObject = JSONObject().put("path", path).put("artist", artist).put("title", title)
        .put("genre", genre).put("year", year).put("frames", frames).put("bpm", bpm.toDouble())
        .put("energy", energy.toDouble()).put("gain", gain.toDouble())

    companion object {
        fun decode(data: JSONObject) = FolderTrack(data.optString("path"), data.getString("artist"),
            data.getString("title"), data.getString("genre"), data.getInt("year"), data.optLong("frames"),
            data.optDouble("bpm", 0.0).toFloat(), data.optDouble("energy", -1.0).toFloat(),
            data.optDouble("gain", 1.0).toFloat())
    }
}

/** FLAC and WAV by their first bytes, like the player itself. The copies in
 * the app's own storage are all named .mp3, whatever they contain. */
internal fun isLossless(head: ByteArray): Boolean {
    if (head.size < 12) return false
    fun at(from: Int) = String(head, from, 4, Charsets.ISO_8859_1)
    return at(0) == "fLaC" || (at(0) == "RIFF" || at(0) == "RF64") && at(8) == "WAVE"
}

/** Null for a file that is not suitable. Throws when it could not be opened. */
internal fun inspectTrack(path: String, label: String): FolderTrack? {
    val tags = MediaMetadataRetriever()
    try {
        SongSource.open(path).use { file ->
            val head = ByteArray(12)
            if (FileInputStream(file.fileDescriptor).read(head) < head.size) return null
            Os.lseek(file.fileDescriptor, 0, OsConstants.SEEK_SET)
            try {
                tags.setDataSource(file.fileDescriptor)
            } catch (_: RuntimeException) {
                // The name says nothing about the contents.
                return null
            }
            if (!isLossless(head) && tags.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) != "audio/mpeg") return null
        }
        fun tag(id: Int) = tags.extractMetadata(id)?.trim()?.take(240).orEmpty()
        val stem = label.take(240).trim()
        val artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST).ifBlank { stem.substringBefore(" - ", "").trim() }
        val title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE).ifBlank {
            stem.substringAfter(" - ").ifBlank { "Eigen muziek" }
        }
        val genre = tag(MediaMetadataRetriever.METADATA_KEY_GENRE)
        val year = tag(MediaMetadataRetriever.METADATA_KEY_YEAR).take(4).toIntOrNull()
            ?.takeIf { it in 1900..2100 } ?: 0
        val (frames, bpm, energy, gain) = NativeRadio.measure(path, artist, title, genre, year) ?: return null
        return FolderTrack(path, artist, title, genre, year, frames.toLong(), bpm.toFloat(), energy.toFloat(), gain.toFloat())
    } finally {
        tags.release()
    }
}
