package nl.youp.radio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.content.edit
import androidx.core.net.toUri
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

internal const val MUSIC_FOLDER = "music_folder"
private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
private const val MAX_TRACKS = 64
private const val MAX_ENTRIES = 4096
private const val MAX_FOLDER_BYTES = 1024L * 1024 * 1024
private val extensions = setOf("mp3", "flac", "wav")
private val types = setOf("audio/mpeg", "audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/vnd.wave")

// Count actual bytes, including files with a missing or inaccurate SIZE.
internal class FolderBudget(private var remaining: Int) {
    val full get() = remaining == 0
    fun consume(bytes: Int): Boolean {
        val fits = bytes <= remaining
        remaining = if (fits) remaining - bytes else 0
        return fits
    }
}

internal data class FolderSelection(
    val tree: Uri, val name: String, val id: String, val count: Int,
    val found: Boolean, val limited: Boolean,
) {
    fun encode(): String = JSONObject().put("tree", tree.toString()).put("name", name).put("id", id)
        .put("count", count).put("found", found).put("limited", limited).toString()

    companion object {
        fun read(raw: String?): FolderSelection? = raw?.let {
            runCatching {
                val data = JSONObject(it)
                val tree = data.getString("tree").toUri()
                require(tree.scheme == "content" && DocumentsContract.isTreeUri(tree))
                val id = UUID.fromString(data.getString("id")).toString()
                FolderSelection(tree, data.getString("name"), id, data.getInt("count"),
                    data.getBoolean("found"), data.getBoolean("limited"))
            }.getOrNull()
        }
    }
}

internal class MusicFolder(
    private val context: Context,
    private val cacheTrack: (Uri, String, File, FolderBudget) -> Boolean,
) {
    private val resolver = context.contentResolver
    private val root = File(context.noBackupFilesDir, "music-folder")
    private var loaded: File? = null
    private var tracks = emptyList<FolderTrack>()
    val selected get() = FolderSelection.read(context.settings.getString(MUSIC_FOLDER, null))

    fun hasAccess(tree: Uri) = resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }

    // Keep an old cache until every player has switched. An already playing
    // SongReader owns its open file descriptor until the end of the song.
    private companion object {
        val readers = mutableMapOf<File, Int>()
        val writer = Any()
    }

    private fun retain(dir: File) = synchronized(readers) {
        readers[dir] = readers.getOrDefault(dir, 0) + 1
        dir
    }

    private fun release(dir: File?) = synchronized(readers) {
        if (dir != null) {
            val remaining = readers.getValue(dir) - 1
            if (remaining == 0) readers.remove(dir) else readers[dir] = remaining
        }
        val current = selected?.id
        root.listFiles()?.forEach { if (it.name != current && it !in readers) it.deleteRecursively() }
    }

    fun load(replace: (Array<FolderTrack>) -> Unit) {
        val next = synchronized(readers) {
            selected?.takeIf { hasAccess(it.tree) }?.let { retain(File(root, it.id)) }
        }
        try {
            val personal = File(context.noBackupFilesDir, "library")
            val entries = next?.listFiles().orEmpty().filter { it.extension == "json" }.sortedBy { it.name }
            val songs = entries.mapNotNull { info ->
                // A separately imported copy remains available after disconnect.
                val copy = File(personal, info.name)
                val file = if (copy.isFile && File(personal, copy.nameWithoutExtension + ".mp3").isFile) copy else info
                runCatching { FolderTrack.read(file) }.getOrNull()?.takeIf { File(it.path).isFile }
            }
            if (tracks != songs) replace(songs.toTypedArray())
            tracks = songs
        } catch (error: Throwable) {
            release(next)
            throw error
        }
        val previous = loaded
        loaded = next
        release(previous)
    }

    fun close() {
        release(loaded)
        loaded = null
        tracks = emptyList()
    }

    private fun forget(tree: Uri) {
        try {
            resolver.releasePersistableUriPermission(tree, READ)
        } catch (_: SecurityException) {
            // The grant may already have been revoked in Android's settings.
        }
    }

    fun disconnect() = synchronized(writer) {
        val old = selected
        context.settings.edit(commit = true) { remove(MUSIC_FOLDER) }
        old?.let { forget(it.tree) }
        release(null)
    }

    // Only the system picker can supply a new tree. Re-indexing an existing
    // choice never asks for new permissions or changes the music source.
    fun update(choice: Uri? = null): FolderSelection = synchronized(writer) {
        val old = selected
        val tree = choice ?: old?.tree ?: throw FileNotFoundException()
        if (tree.scheme != "content" || !DocumentsContract.isTreeUri(tree)) throw SecurityException()
        if (choice != null) resolver.takePersistableUriPermission(tree, READ)
        val directory = retain(File(root, UUID.randomUUID().toString()))
        var saved = false
        try {
            if (!hasAccess(tree)) throw SecurityException()
            if (!directory.mkdirs()) throw IOException()
            val current = scan(tree, directory)
            context.settings.edit(commit = true) {
                putString(MUSIC_FOLDER, current.encode())
                if (choice != null && current.count > 0) putBoolean(SPOTIFY_SOURCE, false)
            }
            saved = true
            if (old != null && old.tree != tree) forget(old.tree)
            current
        } finally {
            if (!saved && old?.tree != tree) forget(tree)
            release(directory)
        }
    }

    private fun scan(tree: Uri, directory: File): FolderSelection {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val name = resolver.query(rootUri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (!it.moveToFirst()) throw FileNotFoundException()
            it.getString(0)?.trim()?.take(100)
        } ?: throw FileNotFoundException()
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        val pending = ArrayDeque<String>()
        pending.add(rootId)
        val seen = mutableSetOf(rootId)
        // Lossless files are large. Leave most of the free space alone.
        val budget = FolderBudget(minOf(MAX_FOLDER_BYTES, directory.usableSpace / 4).toInt())
        val songs = mutableListOf<Pair<String, String>>()
        var entries = 0
        var limited = false
        var count = 0
        var found = false
        while (pending.isNotEmpty() && !limited) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, pending.removeFirst())
            val rows = resolver.query(children, columns, null, null, null) ?: throw FileNotFoundException()
            rows.use {
                val document = it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
                val mime = it.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
                val display = it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
                val size = it.getColumnIndex(Document.COLUMN_SIZE)
                while (it.moveToNext()) {
                    if (++entries > MAX_ENTRIES) {
                        limited = true
                        break
                    }
                    val id = it.getString(document) ?: continue
                    if (!seen.add(id)) continue
                    val type = it.getString(mime)
                    if (type == Document.MIME_TYPE_DIR) {
                        pending.add(id)
                        continue
                    }
                    val label = it.getString(display).orEmpty()
                    if (type !in types && label.substringAfterLast('.', "").lowercase() !in extensions) continue
                    found = true
                    if (size >= 0 && !it.isNull(size) && it.getLong(size) > MAX_TRACK_BYTES) continue
                    songs.add(id to label.substringBeforeLast('.'))
                }
            }
        }
        // A large collection gives another selection every time it is read,
        // instead of the first 64 songs in the alphabet for ever.
        for ((id, label) in songs.shuffled()) {
            if (count >= MAX_TRACKS || budget.full) {
                limited = true
                break
            }
            if (cacheTrack(DocumentsContract.buildDocumentUriUsingTree(tree, id), label, directory, budget)) count++
        }
        return FolderSelection(tree, name, directory.name, count, found, limited || budget.full)
    }
}
