package nl.youp.radio

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

// Fifteen minutes of 16-bit WAV plus space for album art.
internal const val MAX_TRACK_BYTES = 200 * 1024 * 1024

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

internal class MusicLibrary(
    private val context: Context,
    private val inspect: (File, String?, Boolean) -> FolderTrack? = ::inspectTrack,
) {
    private val personal = File(context.noBackupFilesDir, "library")
    private val bundled = File(context.noBackupFilesDir, "music")
    private val registered = mutableSetOf<String>()
    private val writing = ConcurrentHashMap.newKeySet<File>()
    val folder = MusicFolder(context, { info, track -> measured(info, track, true) }, ::cacheTrack)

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
            personal.listFiles().orEmpty().filter { it.extension == "json" && it.name !in registered }.mapParallel { info ->
                info.name to runCatching { measured(info, FolderTrack.read(info), false) }
                    .onFailure { Log.w("Radio", "Muziekbestand overgeslagen", it) }.getOrNull()
            }.forEach { (name, song) ->
                if (song != null && radio.register(song.path, song.artist, song.title, song.genre, song.year, song.bpm,
                        song.energy, true, song.frames, song.gain)) registered.add(name)
            }
            if (!Thread.currentThread().isInterrupted) folder.load(radio::folder)
        } catch (_: InterruptedException) {
            // The station was changed. The next one loads the library itself.
            Thread.currentThread().interrupt()
        }
    }

    // Songs from before the measurements were kept are measured once more.
    private fun measured(info: File, track: FolderTrack, forFolder: Boolean): FolderTrack? {
        if (track.frames > 0) return track
        val scan = inspect(File(track.path), track.title, forFolder) ?: return null
        return track.copy(frames = scan.frames, bpm = scan.bpm, energy = scan.energy, gain = scan.gain)
            .also { it.write(info, JSONObject(info.readText()).optString("label")) }
    }

    fun close() = folder.close()

    fun importTrack(uri: Uri): Boolean {
        personal.mkdirs()
        val resolver = context.contentResolver
        val label = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null }
        return cacheTrack(uri, label, personal)
    }

    private fun cacheTrack(uri: Uri, label: String?, directory: File, budget: FolderBudget? = null,
                           earlier: File? = null): Boolean {
        val tmp = File.createTempFile("in-", ".mp3", directory)
        var total = 0
        var kept = false
        var claim: File? = null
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
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        if (budget != null && !budget.consume(read)) return false
                        total += read
                        if (total > MAX_TRACK_BYTES) return false
                        file.write(buffer, 0, read)
                    }
                }
            }
            val name = digest.digest().joinToString("") { "%02x".format(it) }
            val info = File(directory, "$name.json")
            // The same song can be in the folder twice, and be copied twice at once.
            if (!writing.add(info)) return false
            claim = info
            if (info.exists()) return false
            val existing = File(personal, "$name.json")
            if (budget != null && existing.isFile && File(personal, "$name.mp3").isFile) {
                existing.copyTo(info)
                return true
            }
            val known = earlier?.let { File(it, info.name) }?.takeIf { it.isFile }
                ?.let { runCatching { it.readText().takeIf { text -> FolderTrack.isMeasured(text, label) } }.getOrNull() }
            if (known != null) {
                if (!tmp.renameTo(File(directory, "$name.mp3"))) throw IOException()
                info.writeText(known)
                kept = true
                return true
            }
            val track = try {
                inspect(tmp, label, budget != null) ?: return false
            } catch (error: RuntimeException) {
                // The name says nothing about the contents or the tags.
                if (error is SecurityException) throw error
                return false
            }
            if (!tmp.renameTo(File(directory, "$name.mp3"))) throw IOException()
            track.write(info, label.orEmpty())
            kept = true
            return true
        } finally {
            claim?.let(writing::remove)
            if (!kept) budget?.release(total)
            tmp.delete()
        }
    }

    fun count() = personal.listFiles()?.count { it.extension == "json" } ?: 0
}

internal data class FolderTrack(
    val path: String, val artist: String, val title: String, val genre: String, val year: Int,
    /** Measured once, because that takes decoding the whole song. */
    val frames: Long = 0, val bpm: Float = 0f, val energy: Float = -1f, val gain: Float = 1f,
) {
    /** The label is the file name a missing title was taken from. */
    fun write(info: File, label: String) {
        val tmp = File.createTempFile("info-", ".tmp", info.parentFile)
        tmp.writeText(JSONObject().put("artist", artist).put("title", title).put("genre", genre).put("year", year)
            .put("label", label).put("frames", frames).put("bpm", bpm.toDouble()).put("energy", energy.toDouble())
            .put("gain", gain.toDouble()).toString())
        if (!tmp.renameTo(info)) {
            tmp.delete()
            throw IOException()
        }
    }

    companion object {
        fun isMeasured(info: String, label: String?) =
            JSONObject(info).run { optLong("frames") > 0 && optString("label") == label.orEmpty() }

        fun read(info: File): FolderTrack {
            val meta = JSONObject(info.readText())
            val file = File(info.parentFile, info.nameWithoutExtension + ".mp3")
            return FolderTrack(file.path, meta.getString("artist"), meta.getString("title"),
                meta.getString("genre"), meta.getInt("year"), meta.optLong("frames"),
                meta.optDouble("bpm", 0.0).toFloat(), meta.optDouble("energy", -1.0).toFloat(),
                meta.optDouble("gain", 1.0).toFloat())
        }
    }
}

/** FLAC and WAV by their first bytes, like the player itself. The copies in
 * the app's own storage are all named .mp3, whatever they contain. */
internal fun File.isLossless(): Boolean {
    val head = ByteArray(12)
    if (inputStream().use { it.read(head) } < head.size) return false
    fun at(from: Int) = String(head, from, 4, Charsets.ISO_8859_1)
    return at(0) == "fLaC" || (at(0) == "RIFF" || at(0) == "RF64") && at(8) == "WAVE"
}

private fun inspectTrack(file: File, label: String?, folder: Boolean): FolderTrack? {
    val tags = MediaMetadataRetriever()
    try {
        tags.setDataSource(file.path)
        if (!file.isLossless() && tags.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) != "audio/mpeg") return null
        fun tag(id: Int) = tags.extractMetadata(id)?.trim()?.take(240).orEmpty()
        val stem = label.orEmpty().take(240).trim()
        val artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST).ifBlank {
            if (folder) stem.substringBefore(" - ", "").trim() else ""
        }
        val title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE).ifBlank {
            if (folder) stem.substringAfter(" - ").ifBlank { "Eigen muziek" } else label?.take(240) ?: "Eigen muziek"
        }
        val genre = tag(MediaMetadataRetriever.METADATA_KEY_GENRE)
        val year = tag(MediaMetadataRetriever.METADATA_KEY_YEAR).take(4).toIntOrNull()
            ?.takeIf { it in 1900..2100 } ?: 0
        val (frames, bpm, energy, gain) = NativeRadio.measure(file.path, artist, title, genre, year, folder) ?: return null
        return FolderTrack(file.path, artist, title, genre, year, frames.toLong(), bpm.toFloat(), energy.toFloat(), gain.toFloat())
    } finally {
        tags.release()
    }
}
