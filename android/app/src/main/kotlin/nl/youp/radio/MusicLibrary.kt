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

// Fifteen minutes of 16-bit WAV plus space for album art.
internal const val MAX_TRACK_BYTES = 200 * 1024 * 1024

internal class MusicLibrary(
    private val context: Context,
    private val inspect: (File, String?, Boolean) -> FolderTrack? = ::inspectTrack,
) {
    private val personal = File(context.noBackupFilesDir, "library")
    private val bundled = File(context.noBackupFilesDir, "music")
    private val registered = mutableSetOf<String>()
    val folder = MusicFolder(context, ::cacheTrack)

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
        personal.listFiles()?.filter { it.extension == "json" }?.forEach { info ->
            if (Thread.currentThread().isInterrupted) return
            if (info.name in registered) return@forEach
            runCatching {
                val song = FolderTrack.read(info)
                if (radio.register(song.path, song.artist, song.title, song.genre, song.year, 0f, -1f, true))
                    registered.add(info.name)
            }.onFailure { Log.w("Radio", "Muziekbestand overgeslagen", it) }
        }
        if (!Thread.currentThread().isInterrupted) folder.load(radio::folder)
    }

    fun close() = folder.close()

    fun importTrack(uri: Uri): Boolean {
        personal.mkdirs()
        val resolver = context.contentResolver
        val label = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null }
        return cacheTrack(uri, label, personal)
    }

    private fun cacheTrack(uri: Uri, label: String?, directory: File, budget: FolderBudget? = null): Boolean {
        val tmp = File.createTempFile("in-", ".mp3", directory)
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
                    val buffer = ByteArray(16384)
                    var total = 0L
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
            if (info.exists()) return false
            val existing = File(personal, "$name.json")
            if (budget != null && existing.isFile && File(personal, "$name.mp3").isFile) {
                existing.copyTo(info)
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
            info.writeText(JSONObject().put("artist", track.artist).put("title", track.title)
                .put("genre", track.genre).put("year", track.year).toString())
            return true
        } finally {
            tmp.delete()
        }
    }

    fun count() = personal.listFiles()?.count { it.extension == "json" } ?: 0
}

internal data class FolderTrack(val path: String, val artist: String, val title: String, val genre: String, val year: Int) {
    companion object {
        fun read(info: File): FolderTrack {
            val meta = JSONObject(info.readText())
            val file = File(info.parentFile, info.nameWithoutExtension + ".mp3")
            return FolderTrack(file.path, meta.getString("artist"), meta.getString("title"),
                meta.getString("genre"), meta.getInt("year"))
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
        val playable = if (folder) NativeRadio.folderPlayable(file.path, artist, title, genre)
            else NativeRadio.playable(file.path, artist, title, genre)
        return if (playable) FolderTrack(file.path, artist, title, genre, year) else null
    } finally {
        tags.release()
    }
}
