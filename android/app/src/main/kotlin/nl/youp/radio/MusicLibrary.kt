package nl.youp.radio

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest

internal class MusicLibrary(private val context: Context) {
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
        personal.listFiles()?.filter { it.extension == "json" }?.forEach { info ->
            if (Thread.currentThread().isInterrupted) return
            if (info.name in registered) return@forEach
            runCatching {
                val meta = JSONObject(info.readText())
                val file = File(personal, info.nameWithoutExtension + ".mp3")
                if (radio.register(file.path, meta.getString("artist"), meta.getString("title"),
                        meta.getString("genre"), meta.getInt("year"), 0f, -1f, true)) registered.add(info.name)
            }.onFailure { Log.w("Radio", "Muziekbestand overgeslagen", it) }
        }
    }

    fun importTrack(uri: Uri): Boolean {
        personal.mkdirs()
        val resolver = context.contentResolver
        val label = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null }
        val tmp = File.createTempFile("in-", ".mp3", personal)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = resolver.openInputStream(uri) ?: return false
            DigestInputStream(input, digest).use { stream ->
                tmp.outputStream().use { file ->
                    val buffer = ByteArray(16384)
                    var total = 0L
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        total += read
                        // Fifteen minutes at 320 kbit/s plus space for album art.
                        if (total > 40 * 1024 * 1024) return false
                        file.write(buffer, 0, read)
                    }
                }
            }
            val name = digest.digest().joinToString("") { "%02x".format(it) }
            val info = File(personal, "$name.json")
            if (info.exists()) return false
            val tags = MediaMetadataRetriever()
            val meta = try {
                tags.setDataSource(tmp.path)
                if (tags.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) != "audio/mpeg") return false
                fun tag(id: Int) = tags.extractMetadata(id)?.trim()?.take(240).orEmpty()
                val artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                val title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE).ifBlank { label?.take(240) ?: "Eigen muziek" }
                val genre = tag(MediaMetadataRetriever.METADATA_KEY_GENRE)
                val year = tag(MediaMetadataRetriever.METADATA_KEY_YEAR).take(4).toIntOrNull()
                    ?.takeIf { it in 1900..2100 } ?: 0
                if (!NativeRadio.playable(tmp.path, artist, title, genre)) return false
                JSONObject().put("artist", artist).put("title", title).put("genre", genre).put("year", year)
            } finally {
                tags.release()
            }
            if (!tmp.renameTo(File(personal, "$name.mp3"))) return false
            info.writeText(meta.toString())
            return true
        } finally {
            tmp.delete()
        }
    }

    fun count() = personal.listFiles()?.count { it.extension == "json" } ?: 0
}
