package nl.youp.radio

import java.io.DataInputStream
import java.io.IOException
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.math.roundToInt
import org.json.JSONObject

/** Owns the connected socket. Both play and close block their caller. */
internal object RoomCastSession {
    private const val PLATFORM = "receiver-0"
    private const val SENDER = "sender-0"
    private const val APP = "CC1AD845"
    private const val CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
    private const val HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
    private const val RECEIVER = "urn:x-cast:com.google.cast.receiver"
    private const val MEDIA = "urn:x-cast:com.google.cast.media"
    private const val LOST = "De verbinding met het Cast-apparaat is verbroken."
    private const val STOPPED = "Het Cast-apparaat speelt de radio niet meer af."
    private const val FAILED = "Het Cast-apparaat kan de radiostream niet afspelen."
    class Failure(message: String) : IOException(message)

    fun play(socket: Socket, url: String, title: String, disconnected: (String) -> Unit): CastConnection {
        try {
            socket.soTimeout = 4_000
            val session = Playback(socket, url, title)
            session.start()
            thread(name = "Radio Cast", isDaemon = true) { session.monitor(disconnected) }
            return session
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw if (e is Failure) e else IOException(LOST, e)
        }
    }

    private class Playback(private val socket: Socket, private val url: String, private val title: String) : CastConnection {
        private val input = DataInputStream(socket.getInputStream().buffered())
        private val output = socket.getOutputStream()
        private val closed = AtomicBoolean()
        private val finished = CountDownLatch(1)
        private val query = Random.nextInt(1, 1_000_000_000)
        private val launch = query + 1
        private val load = query + 2
        private var nextRequest = load + 1
        private val volumeRequests = 1_100_000_000
        private var volumeRequest = volumeRequests
        @Volatile private var level: RoomLevel? = null
        private var launching = false
        private var transport = ""
        private var appSession = ""
        private var mediaId: Long? = null
        private var playing = false
        private var lastPong = System.nanoTime()
        private var lastPing = lastPong

        fun start() {
            val deadline = System.nanoTime() + 20_000_000_000L
            connect(PLATFORM)
            send(PLATFORM, HEARTBEAT, message("PING"))
            send(PLATFORM, RECEIVER, message("GET_STATUS", query))
            while (!playing) {
                if (System.nanoTime() >= deadline || Thread.currentThread().isInterrupted) {
                    throw Failure("Het Cast-apparaat heeft het afspelen niet op tijd bevestigd.")
                }
                receive()
            }
        }

        fun monitor(disconnected: (String) -> Unit) {
            try {
                while (finished.count > 0) receive()
            } catch (e: Exception) {
                if (closed.compareAndSet(false, true)) {
                    runCatching { socket.close() }
                    disconnected(if (e is Failure) e.message ?: LOST else LOST)
                }
            } finally {
                finished.countDown()
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                // The reader checks the response before issuing a session-specific media STOP.
                sendMedia(message("GET_STATUS", nextRequest))
                finished.await(1_500, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: IOException) {
                // A failed status check must leave the receiver alone.
            } finally {
                runCatching { socket.close() }
            }
        }

        private fun receive() {
            val now = System.nanoTime()
            if (now - lastPong >= 16_000_000_000L) throw Failure(LOST)
            if (now - lastPing >= 4_000_000_000L) {
                send(PLATFORM, HEARTBEAT, message("PING"))
                lastPing = now
                if (!playing && transport.isNotEmpty()) sendMedia(message("GET_STATUS", nextRequest++))
            }
            val packet = RoomCastWire.read(input) ?: return
            if (packet.destination != SENDER && packet.destination != "*") return
            val platform = packet.source == PLATFORM
            if (!platform && (transport.isEmpty() || packet.source != transport)) return
            when (packet.namespace) {
                CONNECTION -> if (JSONObject(packet.payload).optString("type") == "CLOSE") throw Failure(LOST)
                HEARTBEAT -> when (JSONObject(packet.payload).optString("type")) {
                    "PING" -> send(packet.source, HEARTBEAT, message("PONG"))
                    "PONG" -> lastPong = System.nanoTime()
                }
                RECEIVER -> if (platform) receiver(JSONObject(packet.payload))
                MEDIA -> if (!platform) media(JSONObject(packet.payload))
            }
        }

        override fun readLevel() = level

        @Synchronized override fun setLevel(level: RoomLevel) {
            check(!closed.get())
            val before = checkNotNull(this.level)
            val change = JSONObject()
            if (level.value != before.value) change.put("level", level.value / 100.0)
            if (level.muted != before.muted) change.put("muted", level.muted)
            if (change.length() == 0) return
            // The next key press can arrive before RECEIVER_STATUS confirms this request.
            this.level = level
            send(PLATFORM, RECEIVER, message("SET_VOLUME", volumeRequest++).put("volume", change))
        }

        private fun receiver(body: JSONObject) {
            if (body.optString("type") == "INVALID_REQUEST" && body.optInt("requestId") >= volumeRequests) {
                // A fixed HDMI output may reject volume changes. Keep the stream alive.
                level = null
                return
            }
            when (body.optString("type")) {
                "LAUNCH_ERROR", "INVALID_REQUEST" -> throw Failure("Google Cast start niet op dit apparaat.")
                "RECEIVER_STATUS" -> Unit
                else -> return
            }
            val status = body.getJSONObject("status")
            status.optJSONObject("volume")?.let { volume ->
                val value = volume.optDouble("level", -1.0)
                if (volume.optString("controlType").equals("fixed", true)) level = null
                else if (value in 0.0..1.0)
                    level = RoomLevel((value * 100).roundToInt(), volume.optBoolean("muted"))
            }
            val apps = status.optJSONArray("applications")
            val app = (0 until (apps?.length() ?: 0)).mapNotNull { apps?.optJSONObject(it) }
                .firstOrNull { it.optString("appId") == APP }
            if (transport.isNotEmpty()) {
                if (status.has("applications") && app?.optString("transportId") != transport) throw Failure(STOPPED)
                return
            }
            if (app == null) {
                if (!launching) {
                    launching = true
                    send(PLATFORM, RECEIVER, message("LAUNCH", launch).put("appId", APP))
                }
                return
            }
            val channels = app.optJSONArray("namespaces")
            if (channels != null && (0 until channels.length()).none {
                    channels.optJSONObject(it)?.optString("name") == MEDIA
                }) return
            val address = app.optString("transportId")
            if (address.isBlank() || address == PLATFORM || address == "*") return
            transport = address
            appSession = app.optString("sessionId")
            connect(transport)
            val info = JSONObject().put("contentId", url).put("contentType", "audio/aac")
                .put("streamType", "LIVE")
                .put("metadata", JSONObject().put("metadataType", 0).put("title", title))
            sendMedia(message("LOAD", load).put("autoplay", true).put("media", info))
        }

        private fun media(body: JSONObject) {
            val request = body.optInt("requestId")
            when (body.optString("type")) {
                "LOAD_FAILED", "LOAD_CANCELLED", "INVALID_REQUEST", "INVALID_PLAYER_STATE", "ERROR" -> {
                    if (request == 0 || request == load) throw Failure(FAILED)
                    return
                }
                "MEDIA_STATUS" -> Unit
                else -> return
            }
            val statuses = body.getJSONArray("status")
            val current = (0 until statuses.length()).map { statuses.getJSONObject(it) }.firstOrNull {
                if (mediaId == null) it.optJSONObject("media")?.optString("contentId") == url
                else it.optLong("mediaSessionId", -1L) == mediaId
            }
            if (current == null) {
                if (mediaId != null) throw Failure(STOPPED)
                if (request == load && statuses.optJSONObject(0)?.optString("idleReason") == "ERROR") throw Failure(FAILED)
                return
            }
            val id = current.getLong("mediaSessionId")
            require(id >= 0)
            val content = current.optJSONObject("media")?.optString("contentId")
            if (content != null && content != url) throw Failure(STOPPED)
            mediaId = id
            val state = current.optString("playerState")
            if (state == "IDLE" && (playing || current.has("idleReason"))) {
                throw Failure(if (current.optString("idleReason") == "ERROR") FAILED else STOPPED)
            }
            if (closed.get() && request == nextRequest) {
                if (content == url && state in setOf("PLAYING", "PAUSED", "BUFFERING")) {
                    sendMedia(message("STOP", nextRequest + 1).put("mediaSessionId", id))
                }
                finished.countDown()
            }
            if (state == "PLAYING") playing = true
        }

        private fun message(type: String, request: Int? = null) =
            JSONObject().put("type", type).put("requestId", request)

        private fun connect(destination: String) =
            send(destination, CONNECTION, message("CONNECT").put("origin", JSONObject()).put("userAgent", "Radio"))

        private fun sendMedia(body: JSONObject) {
            if (appSession.isNotBlank()) body.put("sessionId", appSession)
            send(transport, MEDIA, body)
        }

        @Synchronized private fun send(destination: String, namespace: String, body: JSONObject) {
            RoomCastWire(SENDER, destination, namespace, body.toString()).writeTo(output)
        }
    }
}
