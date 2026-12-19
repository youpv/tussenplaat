package nl.youp.radio

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

/** Car hosts read a local image URI. Only cached public covers can be requested here. */
class CoverProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val key = uri.pathSegments.singleOrNull()
        if (mode != "r" || key == null || !filename.matches(key)) throw FileNotFoundException()
        return ParcelFileDescriptor.open(File(directory(requireNotNull(context)), key), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private val filename = Regex("[a-f0-9-]{36}\\.jpg")
        private fun directory(context: Context) = File(context.cacheDir, "covers")

        // Called only on the playlist worker. An artwork failure must not stop audio or title updates.
        fun local(context: Context, url: String, load: Boolean): String {
            if (url.isBlank()) return ""
            val directory = directory(context)
            val file = File(directory, "${UUID.nameUUIDFromBytes(url.toByteArray())}.jpg")
            if (!file.isFile && load) {
                val request = connection(url)
                val image = try {
                    request.inputStream.use { BitmapFactory.decodeStream(it) } ?: return ""
                } finally {
                    request.disconnect()
                }
                directory.mkdirs()
                val tmp = File.createTempFile("cover-", ".tmp", directory)
                try {
                    if (!tmp.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 92, it) }) return ""
                    if (!tmp.renameTo(file)) return ""
                } finally {
                    tmp.delete()
                    image.recycle()
                }
                directory.listFiles()?.sortedByDescending { it.lastModified() }?.drop(32)?.forEach { it.delete() }
            }
            return if (file.isFile) "content://${context.packageName}.covers/${file.name}" else ""
        }
    }
}
