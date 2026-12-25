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
import androidx.core.content.edit
import androidx.core.view.allViews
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
import java.io.File
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MusicFolderTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val phone = "com.android.externalstorage.documents"
    private val cloud = "nl.youp.radio.test.cloud"
    private data class Entry(val id: String, val name: String = "$id.mp3", val type: String = "audio/mpeg",
                             val size: Long = 100, val modified: Long = 1)
    private val folders = Collections.synchronizedMap(mutableMapOf<String, List<Entry>>())
    private val inspected = Collections.synchronizedList(mutableListOf<String>())
    private val made = mutableListOf<MusicFolder>()

    private fun tree(id: String = "Muziek", authority: String = phone) = DocumentsContract.buildTreeDocumentUri(authority, id)

    // Simulate only the document provider and the device-only inspection. The
    // listing, grants, index and its lifetime are the production code.
    private fun folder() = MusicFolder(app, 0) { path, label ->
        inspected.add(label)
        when {
            label == "locked" && label !in unlocked -> throw SecurityException()
            label == "broken" -> null
            else -> FolderTrack(path, "Band", label, "", 2026, 48_000L * 200, 120.5f, .5f, .9f)
        }
    }.also(made::add)
    private val unlocked = mutableSetOf<String>()

    @Before fun documents() {
        for (authority in listOf(phone, cloud)) ShadowContentResolver.registerProviderInternal(authority, object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = "audio/mpeg"
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                               selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
                val id = DocumentsContract.getDocumentId(uri)
                if (id == "geweigerd") throw SecurityException()
                val rows = MatrixCursor(requireNotNull(projection))
                if (uri.lastPathSegment == "children") {
                    val children = folders[id] ?: throw IllegalArgumentException("Missing $id")
                    for (item in children) rows.addRow(arrayOf(item.id, item.name, item.type, item.size, item.modified))
                } else rows.addRow(arrayOf(id))
                return rows
            }
            override fun insert(uri: Uri, values: ContentValues?): Uri = error("read only")
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = error("read only")
            override fun update(uri: Uri, values: ContentValues?, selection: String?,
                                selectionArgs: Array<out String>?): Int = error("read only")
        })
    }

    @After fun cleanup() {
        for (folder in made) {
            folder.disconnect()
            folder.settle { folder.selected == null && folder.state == FolderState() }
        }
    }

    /** The work happens on the folder's own thread. */
    private fun MusicFolder.settle(ready: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (state.busy || !ready()) {
            assertTrue("$state $songs", System.nanoTime() < end)
            Thread.sleep(2)
        }
    }
    private val MusicFolder.titles get() = songs.map { it.title }.sorted()

    @Test fun theSystemPickerSuppliesTheTree() {
        val screen = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val activity = screen.get()
            activity.findViewById<View>(R.id.settings).performClick()
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val buttons = dialog.window!!.decorView.allViews.filterIsInstance<Button>()
            buttons.single { it.text == "Muziekmap kiezen" }.performClick()
            val request = shadowOf(activity).nextStartedActivityForResult.intent
            assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, request.action)
            assertEquals("primary:Music", DocumentsContract.getDocumentId(MusicFolder.startAt(null)))
            assertEquals("Muziek", DocumentsContract.getDocumentId(MusicFolder.startAt(tree())))
            dialog.dismiss()
        } finally { screen.destroy() }
    }

    @Test fun songsPlayFromTheirOwnPlaceAndAreMeasuredOnce() {
        app.settings.edit { putBoolean(SPOTIFY_SOURCE, true) }
        folders["Muziek"] = listOf(Entry("one"), Entry("album", "album", Document.MIME_TYPE_DIR), Entry("notes", "notes", "text/plain"))
        folders["album"] = listOf(Entry("two", "two.FLAC", "application/octet-stream"), Entry("broken"),
            Entry("copy", "one.mp3"), Entry("Muziek", "Muziek", Document.MIME_TYPE_DIR))
        val folder = folder()
        folder.choose(tree())
        folder.settle { folder.state.done == 4 }
        assertEquals(FolderState(false, 4, 3, 1), folder.state)
        assertEquals("the same song twice plays once", listOf("one", "two"), folder.titles)
        assertTrue(folder.songs.all { it.path.startsWith("content://$phone/tree/") })
        assertEquals(listOf("index.json"), File(app.noBackupFilesDir, "music-folder").list()!!.toList())
        assertFalse(app.settings.getBoolean(SPOTIFY_SOURCE, true))
        val access = app.contentResolver.persistedUriPermissions.single()
        assertTrue(access.isReadPermission)
        assertFalse(access.isWritePermission)

        // After a restart: only the new and the changed file take time.
        app.settings.edit { putBoolean(SPOTIFY_SOURCE, true) }
        inspected.clear()
        folders["Muziek"] = listOf(Entry("one", modified = 2), Entry("album", "album", Document.MIME_TYPE_DIR), Entry("three"))
        folders["album"] = listOf(Entry("two", "two.FLAC", "application/octet-stream"), Entry("broken"))
        val next = folder()
        val seen = Collections.synchronizedList(mutableListOf<List<String>>())
        next.listen { seen.add(next.titles) }
        next.refresh()
        next.settle { "three" in next.titles }
        assertEquals("known songs play at once", listOf("one", "two"), seen.first())
        assertEquals(listOf("one", "three"), inspected.sorted())
        assertEquals(listOf("one", "three", "two"), next.titles)
        assertTrue("only a new choice replaces Spotify", app.settings.getBoolean(SPOTIFY_SOURCE, false))

        next.disconnect()
        next.settle { next.selected == null && next.songs.isEmpty() && next.state == FolderState() }
        assertTrue(next.songs.isEmpty() && app.contentResolver.persistedUriPermissions.isEmpty())
    }

    @Test fun anUnreadableFileIsTriedAgainAndAMissingFolderReturns() {
        folders["Muziek"] = listOf(Entry("one"), Entry("locked"))
        val folder = folder()
        folder.choose(tree())
        folder.settle { folder.titles == listOf("one") }
        assertEquals(0, folder.state.unsuitable)
        unlocked.add("locked")
        folder.refresh()
        folder.settle { folder.titles == listOf("locked", "one") }
        // A card that is taken out, and put back.
        val content = folders.remove("Muziek")!!
        folder.refresh()
        folder.settle { folder.state.noAccess }
        assertTrue(folder.songs.isEmpty())
        inspected.clear()
        folders["Muziek"] = content
        folder.refresh()
        folder.settle { folder.songs.size == 2 }
        assertTrue(inspected.isEmpty() && !folder.state.noAccess)
    }

    @Test fun aRefusedFolderKeepsThePreviousOne() {
        folders["Muziek"] = listOf(Entry("one"))
        val folder = folder()
        folder.choose(tree())
        folder.settle { folder.songs.size == 1 }
        val previous = folder.selected
        folder.choose(tree("geweigerd"))
        folder.settle { folder.state.noAccess }
        assertEquals(previous, folder.selected)
        assertEquals(1, folder.songs.size)
        assertFalse(folder.hasAccess(tree("geweigerd")))
        assertTrue(folder.hasAccess(tree()))
        folders["Leeg"] = emptyList()
        folder.choose(tree("Leeg"))
        folder.settle { folder.selected?.name == "Leeg" && folder.songs.isEmpty() }
        assertEquals(FolderState(), folder.state)
        assertFalse(folder.hasAccess(tree()))
    }

    @Test fun filesFromTheNetworkAreCopiedFirst() {
        folders["Muziek"] = listOf(Entry("one"), Entry("broken"))
        for (id in listOf("one", "broken")) shadowOf(app.contentResolver).registerInputStreamSupplier(
            DocumentsContract.buildDocumentUriUsingTree(tree(authority = cloud), id)) { id.byteInputStream() }
        val folder = folder()
        folder.choose(tree(authority = cloud))
        folder.settle { folder.state.done == 2 }
        val copy = File(folder.songs.single().path)
        assertEquals("one", copy.readText())
        assertEquals(setOf("index.json", copy.name), copy.parentFile!!.list()!!.toSet())
        folders["Muziek"] = emptyList()
        folder.refresh()
        folder.settle { folder.songs.isEmpty() }
        assertFalse(copy.exists())
    }

    @Test fun aLargeFolderPlaysWhileItIsRead() {
        folders["Muziek"] = List(300) { Entry("song$it") }
        val folder = folder()
        val sizes = Collections.synchronizedList(mutableListOf<Int>())
        folder.listen { sizes.add(folder.songs.size) }
        folder.choose(tree())
        folder.settle { folder.songs.size == 300 }
        assertTrue(sizes.any { it in 1..299 } && sizes == sizes.sorted())
        assertEquals(300, inspected.size)
    }

    @Test fun separateFilesAreCopiedOnceAndKeepTheirMeasurement() {
        val library = MusicLibrary(app) { path, label ->
            inspected.add(label)
            if (File(path).readText() == "broken") null else FolderTrack(path, "Band", label, "", 2026, 48_000L * 200)
        }
        fun file(id: String) = Uri.parse("content://$cloud/document/$id").also {
            shadowOf(app.contentResolver).registerInputStreamSupplier(it) { id.byteInputStream() }
        }
        assertTrue(library.importTrack(file("one")))
        assertFalse("already there", library.importTrack(file("one")))
        assertFalse(library.importTrack(file("broken")))
        assertEquals(1, library.count())
        assertEquals(2, File(app.noBackupFilesDir, "library").list()!!.size)
    }
}
