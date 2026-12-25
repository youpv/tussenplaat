package nl.youp.radio

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.view.View
import android.widget.Button
import androidx.core.view.allViews
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MusicFolderTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val authority = "nl.youp.radio.test.documents"
    private val tree = DocumentsContract.buildTreeDocumentUri(authority, "Muziek")
    private data class Entry(val id: String, val type: String = "audio/mpeg", val name: String = "$id.mp3")
    private val folders = mutableMapOf<String, List<Entry>>()
    private lateinit var library: MusicLibrary
    private val inspected = java.util.concurrent.atomic.AtomicInteger()
    private fun inspect(file: File, label: String?): FolderTrack? {
        inspected.incrementAndGet()
        return if (file.readText() == "broken") null
            else FolderTrack(file.path, "Band", label.orEmpty(), "", 2026, 48_000L * 200, 120.5f, .5f, .9f)
    }

    @Before fun documents() {
        // Simulate only the document provider and the device-only MP3 inspection.
        // Copies, hashes, grants, the index and its lifetime are the production code.
        ShadowContentResolver.registerProviderInternal(authority, object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = "audio/mpeg"
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                               selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
                val id = DocumentsContract.getDocumentId(uri)
                if (id == "geweigerd") throw SecurityException()
                val rows = MatrixCursor(requireNotNull(projection))
                if (uri.lastPathSegment == "children") {
                    for (item in folders[id].orEmpty()) rows.addRow(arrayOf(item.id, item.name, item.type, null))
                } else rows.addRow(arrayOf(id))
                return rows
            }
            override fun insert(uri: Uri, values: ContentValues?): Uri = error("read only")
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = error("read only")
            override fun update(uri: Uri, values: ContentValues?, selection: String?,
                                selectionArgs: Array<out String>?): Int = error("read only")
        })
        library = MusicLibrary(app) { file, label, _ -> inspect(file, label) }
    }

    @After fun cleanup() {
        library.folder.disconnect()
        library.close()
    }

    private fun song(id: String, data: String = id): Uri {
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { data.byteInputStream() }
        return uri
    }

    @Test fun onlyTheSystemPickerCanSupplyANewTree() {
        val screen = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val activity = screen.get()
            activity.findViewById<View>(R.id.settings).performClick()
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val buttons = dialog.window!!.decorView.allViews.filterIsInstance<Button>()
            buttons.single { it.text == "Muziekmap kiezen" }.performClick()
            assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, shadowOf(activity).nextStartedActivityForResult.intent.action)
            assertNull(library.folder.selected)
            dialog.dismiss()
        } finally { screen.destroy() }
    }

    @Test fun subfoldersAndDuplicateFilesSurviveRefreshWithoutTouchingSeparateImports() {
        app.settings.edit().putBoolean(SPOTIFY_SOURCE, true).apply()
        assertTrue(library.importTrack(song("one")))
        folders["Muziek"] = listOf(Entry("one"), Entry("album", Document.MIME_TYPE_DIR), Entry("notes", "text/plain", "notes"))
        folders["album"] = listOf(Entry("two", "application/octet-stream", "two.MP3"), Entry("again", name = "two.flac"),
            Entry("broken"), Entry("Muziek", Document.MIME_TYPE_DIR))
        song("two")
        song("again", "two")
        song("broken")
        val folder = library.folder
        val result = folder.update(tree)
        assertEquals(2, result.count)
        assertFalse(result.limited)
        assertFalse(app.settings.getBoolean(SPOTIFY_SOURCE, true))
        val access = app.contentResolver.persistedUriPermissions.single()
        assertTrue(access.isReadPermission)
        assertFalse(access.isWritePermission)
        val player = MusicLibrary(app)
        try {
            assertEquals(result, player.folder.selected)
            var playlist = emptyList<FolderTrack>()
            fun load() = player.folder.load { playlist = it.toList() }
            load()
            val first = File(playlist.single { it.title == "one" }.path)
            val second = File(playlist.single { it.title == "two" }.path)
            assertEquals("library", first.parentFile!!.name)
            assertEquals("two", second.readText())
            app.settings.edit().putBoolean(SPOTIFY_SOURCE, true).apply()
            folders["Muziek"] = listOf(Entry("three"))
            song("three")
            second.inputStream().use { playing ->
                assertEquals(1, folder.update().count)
                assertTrue(app.settings.getBoolean(SPOTIFY_SOURCE, false))
                assertTrue(second.exists())
                load()
                assertFalse(second.exists())
                assertEquals("two", playing.readBytes().decodeToString())
            }
            val last = File(playlist.single().path)
            assertEquals("three", last.readText())
            folder.disconnect()
            load()
            assertTrue(playlist.isEmpty())
            assertFalse(last.exists())
            assertTrue(first.exists())
            assertEquals(1, library.count())
            assertTrue(app.contentResolver.persistedUriPermissions.isEmpty())
        } finally { player.close() }
    }

    @Test fun failedReplacementKeepsThePreviousMapAndReleasesTheNewGrant() {
        folders["Muziek"] = listOf(Entry("one"))
        song("one")
        val folder = library.folder
        val previous = folder.update(tree)
        val denied = DocumentsContract.buildTreeDocumentUri(authority, "geweigerd")
        assertThrows(SecurityException::class.java) { folder.update(denied) }
        assertEquals(previous, folder.selected)
        assertFalse(folder.hasAccess(denied))
        assertTrue(folder.hasAccess(tree))
        val empty = DocumentsContract.buildTreeDocumentUri(authority, "Leeg")
        assertFalse(folder.update(empty).found)
        assertFalse(folder.hasAccess(tree))
        assertTrue(folder.hasAccess(empty))
        app.contentResolver.releasePersistableUriPermission(empty, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertThrows(SecurityException::class.java) { folder.update() }
    }

    @Test fun songsAreMeasuredOnlyOnce() {
        folders["Muziek"] = List(9) { i -> song("song$i"); Entry("song$i") } + Entry("broken")
        song("broken")
        val progress = java.util.Collections.synchronizedList(mutableListOf<Int>())
        assertEquals(9, library.folder.update(tree, progress::add).count)
        assertEquals((1..9).toList(), progress)
        assertEquals(10, inspected.get())
        folders["Muziek"] = folders.getValue("Muziek") + Entry("new")
        song("new")
        assertEquals(10, library.folder.update().count)
        assertEquals("only the new and the broken file", 12, inspected.get())
        var playlist = emptyList<FolderTrack>()
        val player = MusicLibrary(app) { file, label, _ -> inspect(file, label) }
        try {
            player.folder.load { playlist = it.toList() }
            assertEquals(12, inspected.get())
            assertTrue(playlist.size == 10 && playlist.all { it.frames == 48_000L * 200 && it.bpm == 120.5f && it.gain == .9f })
        } finally { player.close() }
        // An index from before 0.11.0 is measured at the next start, and kept.
        for (track in playlist) File(track.path.replace(".mp3", ".json")).run {
            writeText(org.json.JSONObject(readText()).apply { for (key in listOf("label", "frames", "bpm", "energy", "gain")) remove(key) }.toString())
        }
        for (measured in listOf(22, 22)) {
            val again = MusicLibrary(app) { file, label, _ -> inspect(file, label) }
            try {
                var songs = emptyList<FolderTrack>()
                again.folder.load { songs = it.toList() }
                assertEquals(playlist, songs)
                assertEquals(measured, inspected.get())
            } finally { again.close() }
        }
    }

    @Test fun largeFoldersAndUnknownFileSizesStayBounded() {
        folders["Muziek"] = List(65) { i -> song("song$i"); Entry("song$i") }
        val result = library.folder.update(tree)
        assertEquals(64, result.count)
        assertTrue(result.limited)
        val budget = FolderBudget(8)
        assertTrue(budget.consume(6))
        assertFalse(budget.consume(3))
        assertTrue(budget.full)
        assertTrue("the others still fit", budget.consume(2))
        budget.release(8)
        assertTrue(budget.consume(8))
    }
}
