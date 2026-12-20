package nl.youp.radio

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomCastSessionTest {
    private val url = "http://10.0.0.2:8080/unique/live.aac"
    private val title = "Café \"été\" & live"
    private val receiver = "urn:x-cast:com.google.cast.receiver"
    private val media = "urn:x-cast:com.google.cast.media"
    private val heartbeat = "urn:x-cast:com.google.cast.tp.heartbeat"
    private val app = """{"appId":"CC1AD845","sessionId":"app-session","transportId":"screen"}"""

    // The control channel is an in-memory pipe. Only the audio probe
    // uses a real socket, bound to IPv4 loopback on both ends.
    private inner class Screen(
        private val url: String = this@RoomCastSessionTest.url,
        private val load: (String) -> Unit = {},
    ) : Socket() {
        private val incoming = PipedInputStream(16 * 1024)
        private val replies = PipedOutputStream(incoming)
        private val outgoing = object : ByteArrayOutputStream() {
            override fun flush() {
                val packet = RoomCastWire.read(DataInputStream(toByteArray().inputStream()))!!
                reset()
                accept(packet)
            }
        }
        val commands = mutableListOf<RoomCastWire>()
        val errors = LinkedBlockingQueue<String>()
        var ended = false
        var running = false
        var failLoad = false
        var onStatus = status("PLAYING", url)

        override fun setSoTimeout(timeout: Int) = Unit
        override fun getInputStream() = incoming
        override fun getOutputStream(): ByteArrayOutputStream = outgoing
        override fun close() {
            ended = true
            replies.close()
            incoming.close()
        }

        fun start() = RoomCastSession.play(this, url, title) { errors.add(it) }
        fun sent(type: String) = commands.filter { JSONObject(it.payload).getString("type") == type }
        fun reply(from: String, channel: String, body: JSONObject, to: String = "*") =
            RoomCastWire(from, to, channel, body.toString()).writeTo(replies)

        private fun accept(packet: RoomCastWire) {
            commands += packet
            val body = JSONObject(packet.payload)
            val id = body.optInt("requestId")
            when (body.getString("type")) {
                "PING" -> reply("receiver-0", heartbeat, JSONObject().put("type", "PONG"))
                "GET_STATUS" -> if (packet.namespace == receiver) {
                    reply("receiver-0", receiver, apps(if (running) app else """{"appId":"ambient"}"""), packet.source)
                } else {
                    reply("screen", media, onStatus.put("requestId", id), packet.source)
                }
                "LAUNCH" -> {
                    reply("receiver-0", receiver, apps(app.dropLast(1) + ""","namespaces":[]}"""))
                    reply("receiver-0", receiver, apps(app).put("requestId", id), packet.source)
                }
                "LOAD" -> {
                    load(body.getJSONObject("media").getString("contentId"))
                    reply("old-screen", media, status("PLAYING", url))
                    reply("screen", media, status("PLAYING", url), "another-sender")
                    reply("screen", media, status("PLAYING", "other", 22))
                    reply("screen", media, status("BUFFERING", url).put("requestId", id))
                    reply("receiver-0", heartbeat, JSONObject().put("type", "PING"))
                    if (failLoad) {
                        reply("screen", media, JSONObject().put("type", "LOAD_FAILED").put("requestId", id))
                    } else {
                        // The unchanged media description can be absent on spontaneous state changes.
                        reply("screen", media, status("PLAYING", null))
                    }
                }
            }
        }
    }

    private fun apps(value: String) = JSONObject(
        """{"type":"RECEIVER_STATUS","status":{"volume":{"level":0.36,"muted":false},"applications":[$value]}}""")

    private fun status(state: String, content: String?, id: Int = 17): JSONObject {
        val item = JSONObject().put("mediaSessionId", id).put("playerState", state)
        if (content != null) item.put("media", JSONObject().put("contentId", content))
        return JSONObject().put("type", "MEDIA_STATUS").put("status", org.json.JSONArray().put(item))
    }

    @Test fun receiverVolumeIsReadBeforeChangesAndDoesNotTouchTheMediaStream() {
        val screen = Screen()
        screen.start().use { sender ->
            assertEquals(RoomLevel(36), sender.readLevel())
            assertTrue(screen.sent("SET_VOLUME").isEmpty())
            sender.setLevel(RoomLevel(38))
            val volume = screen.sent("SET_VOLUME").single()
            assertEquals(receiver, volume.namespace)
            assertEquals("receiver-0", volume.destination)
            assertEquals(0.38, JSONObject(volume.payload).getJSONObject("volume").getDouble("level"), .0001)
            sender.setLevel(RoomLevel(36))
            assertEquals(0.36, JSONObject(screen.sent("SET_VOLUME").last().payload)
                .getJSONObject("volume").getDouble("level"), .0001)
            sender.setLevel(RoomLevel(36, true))
            val mute = JSONObject(screen.sent("SET_VOLUME").last().payload).getJSONObject("volume")
            assertTrue(mute.getBoolean("muted"))
            assertFalse(mute.has("level"))
            assertEquals(1, screen.sent("LOAD").size)
            assertTrue(screen.sent("STOP").isEmpty())
        }
        assertTrue(screen.errors.isEmpty())
    }

    @Test fun castLoadProvidesDecodableStereoOverTheTemporaryAudioLink() {
        val loop = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)) as Inet4Address
        // The ordinary unit suite uses an AAC-LC silence frame. make receiver-test
        // also passes a full independent stereo signal through this same path.
        val folder = System.getenv("RADIO_AAC_PROBE_DIR")?.let(::File)
        val reference = if (folder == null)
            aacHeader(6) + byteArrayOf(0x21, 0x10, 0, 0, 0, 0x1c)
        else File(folder, "input.aac").readBytes()
        val received = ByteArray(reference.size)
        RoomRelay(loop, loop).use { relay ->
            val screen = Screen(relay.url) { source ->
                val uri = URI.create(source)
                assertEquals("127.0.0.1", uri.host)
                Socket(loop, uri.port).use { client ->
                    client.soTimeout = 3_000
                    client.getOutputStream().write(
                        "GET ${uri.rawPath} HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                    val input = DataInputStream(client.getInputStream())
                    val headers = StringBuilder()
                    while (!headers.endsWith("\r\n\r\n") && headers.length < 4096)
                        headers.append(input.readUnsignedByte().toChar())
                    assertTrue(headers.startsWith("HTTP/1.1 200 OK"))
                    assertTrue("Content-Type: audio/aac" in headers)
                    var at = 0
                    while (at < reference.size) {
                        val size = (reference[at+3].toInt() and 3) * 2048 +
                            (reference[at+4].toInt() and 255) * 8 + ((reference[at+5].toInt() and 255) shr 5)
                        check(size >= 8 && at + size <= reference.size)
                        // Replace FFmpeg's header using the production Android packer.
                        relay.packet(aacHeader(size - 7) + reference.copyOfRange(at + 7, at + size))
                        input.readFully(received, at, size)
                        at += size
                    }
                }
            }
            screen.start().close()
            assertTrue(screen.errors.isEmpty())
            assertEquals(1, screen.sent("STOP").size)
        }
        assertArrayEquals(reference, received)
        if (folder != null) File(folder, "output.aac").writeBytes(received)
    }

    @Test fun launchesConnectsAndStopsOnlyTheConfirmedLiveSession() {
        val screen = Screen()
        val playback = screen.start()
        playback.close()
        playback.close()
        assertEquals(listOf("receiver-0", "screen"), screen.sent("CONNECT").map { it.destination })
        assertEquals("CC1AD845", JSONObject(screen.sent("LAUNCH").single().payload).getString("appId"))
        val load = screen.sent("LOAD").single()
        assertEquals("screen", load.destination)
        assertEquals(media, load.namespace)
        val body = JSONObject(load.payload)
        assertTrue(body.getBoolean("autoplay"))
        assertEquals("app-session", body.getString("sessionId"))
        val info = body.getJSONObject("media")
        assertEquals(title, info.getJSONObject("metadata").getString("title"))
        assertEquals("LIVE", info.getString("streamType"))
        assertEquals("audio/aac", info.getString("contentType"))
        assertEquals(url, info.getString("contentId"))
        assertTrue(screen.sent("PING").isNotEmpty())
        assertEquals(heartbeat, screen.sent("PONG").single().namespace)
        val stop = screen.sent("STOP").single()
        assertEquals(media, stop.namespace)
        assertEquals("screen", stop.destination)
        assertEquals(17, JSONObject(stop.payload).getInt("mediaSessionId"))
        assertTrue(screen.ended)
        assertTrue(screen.errors.isEmpty())
    }

    @Test fun skipsStopWhenIdentityChangesOrCannotBeVerified() {
        for (now in listOf(status("PLAYING", "other"), status("PLAYING", url, 18), status("PLAYING", null))) {
            val screen = Screen().apply { running = true; onStatus = now }
            screen.start().close()
            assertTrue(screen.sent("LAUNCH").isEmpty())
            assertTrue(screen.sent("STOP").isEmpty())
            assertTrue(screen.errors.isEmpty())
            assertTrue(screen.ended)
        }
    }

    @Test fun foreignPlaybackAndBufferingDoNotConfirmLoad() {
        val screen = Screen().apply { failLoad = true }
        val failure = assertThrows(IOException::class.java) { screen.start() }
        assertTrue(failure.message!!.contains("radiostream"))
        assertTrue(screen.errors.isEmpty())
        assertTrue(screen.ended)
    }

    @Test fun reportsLossAndDoesNotStopTheReplacement() {
        for (now in listOf(status("PLAYING", "other", 18), status("IDLE", null), null)) {
            val screen = Screen()
            val playback = screen.start()
            if (now == null) screen.close() else screen.reply("screen", media, now)
            assertNotNull(screen.errors.poll(2, TimeUnit.SECONDS))
            playback.close()
            assertTrue(screen.sent("STOP").isEmpty())
            assertTrue(screen.ended)
        }
    }

    @Test fun readsUnorderedFieldsAndRejectsOversizeOrTruncatedFrames() {
        fun read(vararg bytes: Int) = RoomCastWire.read(DataInputStream(ByteArray(bytes.size) {
            bytes[it].toByte()
        }.inputStream()))
        assertEquals(RoomCastWire("a", "b", "c", "{}"), read(0, 0, 0, 19,
            50, 2, 123, 125, 40, 0, 34, 1, 99, 26, 1, 98, 18, 1, 97, 8, 0, 72, 0))
        assertThrows(IllegalArgumentException::class.java) { read(0, 1, 0, 1) }
        assertThrows(IllegalArgumentException::class.java) { read(0, 0, 0, 3, 50, 20, 1) }
        assertThrows(IOException::class.java) { read(0, 0, 0, 5, 8, 0) }
    }
}
