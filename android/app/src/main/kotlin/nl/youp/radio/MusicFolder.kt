package nl.youp.radio

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

internal const val MUSIC_FOLDER = "music_folder"
private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
private const val MAX_SONGS = 5_000
private const val MAX_COPIES = 1024L * 1024 * 1024
/** Raise when the measurement or the choice of suitable songs changes. */
private const val INDEX_VERSION = 1
private val extensions = setOf("mp3", "flac", "wav")
private val types = setOf("audio/mpeg", "audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/vnd.wave")

internal data class FolderSelection(val tree: Uri, val name: String) {
    fun encode(): String = JSONObject().put("tree", tree.toString()).put("name", name).toString()

    companion object {
        fun read(raw: String?): FolderSelection? = raw?.let {
            runCatching {
                val data = JSONObject(it)
                val tree = data.getString("tree").toUri()
                require(tree.scheme == "content" && DocumentsContract.isTreeUri(tree))
                FolderSelection(tree, data.getString("name"))
            }.getOrNull()
        }
    }
}

/** What the settings show. The songs that are ready already play meanwhile. */
internal data class FolderState(
    val busy: Boolean = false, val found: Int = 0, val ready: Int = 0, val unsuitable: Int = 0,
    val limited: Boolean = false, val noAccess: Boolean = false, val failed: Boolean = false,
) {
    val done get() = ready + unsuitable
}

/**
 * The songs of one folder on the phone, played from where they are. Every song
 * is measured once. The index survives a restart, so only new files take time.
 * One instance serves the settings and every station, on its own thread.
 */
internal class MusicFolder(
    context: Context,
    private val pause: Long = 2_000,
    private val inspect: (String, String) -> FolderTrack? = { path, label -> inspectTrack(path, label) },
) {
    companion object {
        @SuppressLint("StaticFieldLeak") // The application context.
        private var shared: MusicFolder? = null
        fun of(context: Context): MusicFolder = synchronized(this) {
            shared?.takeIf { it.app === context.applicationContext } ?: MusicFolder(context).also { shared = it }
        }
        /** The picker needs a document to open at, not a tree. */
        fun startAt(tree: Uri?): Uri = if (tree != null)
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            else DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music")
    }

    private data class Item(val id: String, val label: String, val size: Long, val modified: Long)
    /** Without a track: a file that cannot be used, so it isn't tried again. */
    private data class Entry(val item: Item, val track: FolderTrack?)

    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val directory = File(app.noBackupFilesDir, "music-folder")
    private val index = File(directory, "index.json")
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Muziekmap").apply { isDaemon = true } }
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    /** A newer choice ends the work on an older one. */
    private val turn = AtomicInteger()
    private var entries = emptyMap<String, Entry>()
    private var loaded: Uri? = null
    @Volatile private var queued = false

    @Volatile var songs = emptyList<FolderTrack>()
        private set
    @Volatile var state = FolderState()
        private set
    val selected get() = FolderSelection.read(app.settings.getString(MUSIC_FOLDER, null))

    init { SongSource.resolver = resolver }

    fun listen(changed: () -> Unit) { listeners.add(changed) }
    fun ignore(changed: () -> Unit) { listeners.remove(changed) }

    fun hasAccess(tree: Uri) = resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }

    /** Keeps the previous folder when the new one cannot be opened. */
    fun choose(tree: Uri) {
        val mine = turn.incrementAndGet()
        update(FolderState(busy = true))
        worker.execute {
            val old = selected
            try {
                if (tree.scheme != "content" || !DocumentsContract.isTreeUri(tree)) throw SecurityException()
                resolver.takePersistableUriPermission(tree, READ)
                val name = name(tree)
                app.settings.edit(commit = true) { putString(MUSIC_FOLDER, FolderSelection(tree, name).encode()) }
                if (old != null && old.tree != tree) forget(old.tree)
            } catch (error: Exception) {
                Log.w("Radio", "Muziekmap niet geopend", error)
                if (tree != old?.tree) forget(tree)
                update(FolderState(noAccess = true))
                return@execute
            }
            read(mine, chosen = true)
        }
    }

    /** Finds new, changed and removed files. Cheap when nothing changed. */
    fun refresh() {
        if (queued || selected == null) return
        queued = true
        worker.execute {
            queued = false
            read(turn.get(), chosen = false)
        }
    }

    fun disconnect() {
        turn.incrementAndGet()
        worker.execute {
            val old = selected
            app.settings.edit(commit = true) { remove(MUSIC_FOLDER) }
            old?.let { forget(it.tree) }
            entries = emptyMap()
            loaded = null
            directory.deleteRecursively()
            publish()
            update(FolderState())
        }
    }

    private fun forget(tree: Uri) {
        try {
            resolver.releasePersistableUriPermission(tree, READ)
        } catch (_: SecurityException) {
            // The grant may already have been revoked in Android's settings.
        }
    }

    private fun update(next: FolderState) {
        if (state == next) return
        state = next
        listeners.forEach { it() }
    }

    // The same song in two folders counts once.
    private fun publish() {
        val next = entries.values.mapNotNull { it.track }.sortedBy { it.path }
            .distinctBy { Triple(it.artist.lowercase(), it.title.lowercase(), it.frames) }
        if (next == songs) return
        songs = next
        listeners.forEach { it() }
    }

    private fun settled(limited: Boolean) = entries.values.count { it.track != null }.let { ready ->
        FolderState(false, entries.size, ready, entries.size - ready, limited)
    }

    private fun read(mine: Int, chosen: Boolean) {
        val folder = selected ?: return
        val tree = folder.tree
        try {
            if (loaded != tree) {
                entries = load(tree)
                loaded = tree
            }
            if (!hasAccess(tree)) throw SecurityException()
            publish()
            if (!chosen) update(settled(false))
            var limited = false
            val files = list(tree, mine) { limited = true }
            if (turn.get() != mine) return
            entries = files.mapNotNull { file -> entries[file.id]?.takeIf { it.item == file } }.associateBy { it.item.id }
            directory.listFiles()?.forEach { file ->
                if (file != index && entries.values.none { it.track?.path == file.path }) file.deleteRecursively()
            }
            // In a random order, so the first songs of a large folder vary too.
            measure(tree, files.filter { it.id !in entries }.shuffled(), files.size, mine, chosen, limited)
        } catch (error: Exception) {
            Log.w("Radio", "Muziekmap niet gelezen", error)
            if (turn.get() != mine) return
            // A missing card or revoked access. The index stays for its return.
            songs = emptyList()
            loaded = null
            listeners.forEach { it() }
            val gone = error is SecurityException || error is FileNotFoundException || error is IllegalArgumentException
            update(FolderState(noAccess = gone, failed = !gone))
        }
    }

    private fun measure(tree: Uri, files: List<Item>, total: Int, mine: Int, chosen: Boolean, listLimited: Boolean) {
        var limited = listLimited
        var takeOver = chosen
        val measured = entries.toMutableMap()
        val queue = ArrayDeque(files)
        val copies = AtomicCopies(minOf(MAX_COPIES, app.noBackupFilesDir.usableSpace / 4) -
            directory.listFiles().orEmpty().filter { it != index }.sumOf { it.length() })
        var shown = 0L
        fun show(last: Boolean) = synchronized(queue) {
            if (turn.get() != mine) return@synchronized
            entries = measured.toMap()
            val now = System.nanoTime() / 1_000_000
            // Songs reach the radio in batches. Each one replaces its whole list.
            if (last || now - shown >= pause) {
                shown = now
                publish()
                if (files.isNotEmpty() || !index.exists()) save(tree)
                // Once. The listener can link Spotify again while the rest is read.
                if (takeOver && songs.isNotEmpty()) {
                    takeOver = false
                    app.settings.edit { putBoolean(SPOTIFY_SOURCE, false) }
                }
            }
            update(settled(limited).copy(busy = !last, found = total))
        }
        show(files.isEmpty())
        if (files.isEmpty()) return
        List(IMPORT_THREADS) { it }.mapParallel {
            while (turn.get() == mine) {
                val file = synchronized(queue) { queue.removeFirstOrNull() } ?: break
                try {
                    val entry = Entry(file, measure(tree, file, copies))
                    synchronized(queue) { measured[file.id] = entry }
                } catch (error: Exception) {
                    // Not read at all, so this says nothing about the file. Next time again.
                    if (error is FullException) limited = true
                    else Log.w("Radio", "Muziekbestand niet gelezen", error)
                }
                show(false)
            }
        }
        show(true)
    }

    private fun measure(tree: Uri, file: Item, copies: AtomicCopies): FolderTrack? {
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, file.id)
        // Files on the phone, a card or a USB drive play from their own place. Any
        // other provider may need the network, in the middle of a song.
        if (tree.authority == "com.android.externalstorage.documents") return inspect(uri.toString(), file.label)
        directory.mkdirs()
        val key = "${file.id}\n${file.size}\n${file.modified}"
        val copy = File(directory, MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) })
        var track: FolderTrack? = null
        try {
            val input = resolver.openInputStream(uri) ?: throw FileNotFoundException()
            input.use { from ->
                copy.outputStream().use { to ->
                    val buffer = ByteArray(262_144)
                    while (true) {
                        val read = from.read(buffer)
                        if (read < 0) break
                        copies.take(read)
                        to.write(buffer, 0, read)
                    }
                }
            }
            track = inspect(copy.path, file.label)
            return track
        } finally {
            if (track == null) {
                copies.give(copy.length())
                copy.delete()
            }
        }
    }

    private class FullException : IOException("Geen ruimte voor meer nummers")
    private class AtomicCopies(private var left: Long) {
        @Synchronized fun take(bytes: Int) {
            if (bytes > left) throw FullException()
            left -= bytes
        }
        @Synchronized fun give(bytes: Long) { left += bytes }
    }

    private fun name(tree: Uri): String {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return resolver.query(root, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (!it.moveToFirst()) throw FileNotFoundException()
            it.getString(0)?.trim()?.take(100)
        } ?: throw FileNotFoundException()
    }

    private fun list(tree: Uri, mine: Int, limit: () -> Unit): List<Item> {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        val pending = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree)))
        val seen = pending.toMutableSet()
        val songs = mutableListOf<Item>()
        while (pending.isNotEmpty() && turn.get() == mine) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, pending.removeFirst())
            val rows = resolver.query(children, columns, null, null, null) ?: throw FileNotFoundException()
            rows.use {
                val document = it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
                val mime = it.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
                val display = it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
                val size = it.getColumnIndex(Document.COLUMN_SIZE)
                val modified = it.getColumnIndex(Document.COLUMN_LAST_MODIFIED)
                fun number(column: Int) = if (column >= 0 && !it.isNull(column)) it.getLong(column) else 0L
                while (it.moveToNext()) {
                    val id = it.getString(document) ?: continue
                    if (!seen.add(id)) continue
                    val type = it.getString(mime)
                    val label = it.getString(display).orEmpty()
                    if (type == Document.MIME_TYPE_DIR) pending.add(id)
                    else if (type in types || label.substringAfterLast('.', "").lowercase() in extensions) {
                        if (songs.size == MAX_SONGS) {
                            limit()
                            return songs
                        }
                        songs.add(Item(id, label.substringBeforeLast('.'), number(size), number(modified)))
                    }
                }
            }
        }
        return songs
    }

    private fun save(tree: Uri) {
        directory.mkdirs()
        val rows = JSONArray()
        for ((item, track) in entries.values) rows.put(JSONObject().put("id", item.id).put("label", item.label)
            .put("size", item.size).put("modified", item.modified).apply { if (track != null) put("track", track.encode()) })
        index.replaceWith(JSONObject().put("version", INDEX_VERSION).put("tree", tree.toString()).put("songs", rows).toString())
    }

    private fun load(tree: Uri): Map<String, Entry> = runCatching {
        val data = JSONObject(index.readText())
        if (data.getInt("version") != INDEX_VERSION || data.getString("tree") != tree.toString()) return emptyMap()
        val rows = data.getJSONArray("songs")
        List(rows.length()) { rows.getJSONObject(it) }.associate { row ->
            val item = Item(row.getString("id"), row.getString("label"), row.getLong("size"), row.getLong("modified"))
            item.id to Entry(item, row.optJSONObject("track")?.let(FolderTrack::decode))
        }
    }.getOrDefault(emptyMap())
}
