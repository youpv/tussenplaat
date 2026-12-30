package nl.youp.radio

import android.content.ContentResolver
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.net.toUri
import java.io.File
import java.io.FileNotFoundException

/** A song from its own file, or from the folder the listener chose. */
internal object SongSource {
    @Volatile var resolver: ContentResolver? = null
    fun open(path: String): ParcelFileDescriptor =
        if (path.startsWith("content:")) resolver?.openFileDescriptor(path.toUri(), "r") ?: throw FileNotFoundException(path)
        else ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
}

/** One engine per playing service. Only close after the network, library and audio workers exit. */
internal class NativeRadio(station: String) {
    private val handle = create(station)
    private external fun create(station: String): Long
    external fun configure(lookahead: Int, ads: Boolean, news: Boolean, talk: Boolean)
    external fun programmes(selected: Array<Programme>)
    external fun avoid(artistsAndTitles: Array<String>, artists: Array<String>, skipBandsIL: Boolean = false)
    external fun folder(tracks: Array<FolderTrack>)
    external fun connect(icyInterval: Int, resumed: Boolean = false)
    external fun history(data: ByteArray)
    external fun feed(data: ByteArray, length: Int)
    external fun preRoll(durationMs: Int)
    external fun streamTitle(label: String, behindMs: Int, spotMs: Int = 0, spotStartMs: Long = 0)
    external fun render(output: ShortArray): Int
    external fun metadata(artist: String, title: String, artwork: String, start: Long, end: Long)
    external fun snapshot(): NowPlaying
    external fun rank(choices: Array<SpotifyChoice>): IntArray
    external fun targetMs(): Int
    external fun lastReturnFrame(): Long
    external fun register(path: String, artist: String, title: String, style: String, year: Int,
                          bpm: Float, energy: Float, personal: Boolean,
                          frames: Long = 0, gain: Float = 1f): Boolean
    /** Paths of the local songs that were played, the last one first. */
    external fun heard(): Array<String>
    external fun remember(paths: Array<String>)
    external fun skip()
    external fun live()
    external fun useExternal(available: Boolean)
    external fun externalRequest(): Int
    external fun externalStarted(id: Int): Boolean
    external fun canReplace(id: Int): Boolean
    /** The break the listener tuned in to is over, so the song has done its work. */
    external fun externalEnough(id: Int): Boolean
    external fun externalRemaining(id: Int, ms: Int)
    external fun externalEnded(id: Int)
    external fun externalFailed(id: Int)
    external fun close()

    companion object {
        /** The native reader calls this and closes the descriptor itself. */
        @JvmStatic fun open(path: String): Int = try {
            SongSource.open(path).detachFd()
        } catch (error: Exception) {
            Log.w("Radio", "Muziekbestand niet te openen", error)
            -1
        }

        /** Frames, tempo, energy and gain, or null when the song is not suitable. */
        @JvmStatic external fun measure(path: String, artist: String, title: String, genre: String, year: Int): DoubleArray?
        init { System.loadLibrary("radio") }
    }
}
