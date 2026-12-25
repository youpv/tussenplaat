package nl.youp.radio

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
    external fun skip()
    external fun live()
    external fun useExternal(available: Boolean)
    external fun externalRequest(): Int
    external fun externalStarted(id: Int): Boolean
    external fun canReplace(id: Int): Boolean
    external fun externalRemaining(id: Int, ms: Int)
    external fun externalEnded(id: Int)
    external fun externalFailed(id: Int)
    external fun close()

    companion object {
        /** Frames, tempo, energy and gain, or null when the song is not suitable. */
        @JvmStatic external fun measure(path: String, artist: String, title: String, genre: String,
                                        year: Int, folder: Boolean): DoubleArray?
        init { System.loadLibrary("radio") }
    }
}
