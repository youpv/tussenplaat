package nl.youp.radio

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Private live output. One receiver address and one unguessable path per listening session.
 * The queue contains only encoded audio. No files, library paths or browsing endpoints. */
internal class RoomRelay(
    local: Inet4Address,
    private val receiver: Inet4Address,
) : Closeable {
    private val server = ServerSocket().apply { bind(InetSocketAddress(local, 0), 4) }
    private val path = "/${UUID.randomUUID()}.aac"
    val url = "http://${local.hostAddress}:${server.localPort}$path"
    private val peers = ConcurrentHashMap.newKeySet<Socket>()
    private val frames = ArrayBlockingQueue<ByteArray>(64)
    private val writer = Any()
    private var pending: ByteArray? = null
    @Volatile private var sink: Socket? = null
    val connected: Boolean get() = sink != null
    /** Counts the streams handed out, so the sender knows about a new one. */
    @Volatile var requests = 0
        private set

    private val listener: Thread

    init {
        listener = thread(name = "Radio · verbinding", isDaemon = true) {
            while (!server.isClosed) {
                val client = try { server.accept() } catch (_: IOException) { break }
                if (client.inetAddress != receiver || peers.size >= 4) {
                    client.close()
                    continue
                }
                peers.add(client)
                if (server.isClosed) {
                    client.close()
                    peers.remove(client)
                    break
                }
                thread(name = "Radio · ontvanger", isDaemon = true, priority = Thread.MAX_PRIORITY) {
                    try {
                        client.use(::serve)
                    } catch (_: IOException) {
                        // A renderer may probe a URL, close it and start a fresh GET.
                    } finally {
                        synchronized(this) { if (sink === client) sink = null }
                        peers.remove(client)
                    }
                }
            }
        }
    }

    /** Backpressure goes to the encoder. Never evict an older part of a song. */
    fun packet(data: ByteArray) {
        if (!server.isClosed && !frames.offer(data, RoomLink.PATIENCE_SECONDS, TimeUnit.SECONDS)) throw IOException("Ontvanger loopt vast")
    }

    private fun header(input: InputStream): String {
        val text = StringBuilder()
        while (text.length < 8192) {
            val b = input.read()
            if (b < 0 || b > 127) throw IOException()
            text.append(b.toChar())
            if (text.endsWith("\r\n\r\n")) return text.toString()
        }
        throw IOException()
    }

    private fun serve(client: Socket) {
        client.soTimeout = 3_000
        client.tcpNoDelay = true
        client.sendBufferSize = 131_072
        val request = header(client.getInputStream().buffered()).lineSequence().first().split(' ')
        val output = client.getOutputStream()
        fun reply(status: String, more: String = "") {
            val response = "HTTP/1.1 $status\r\nConnection: close\r\nCache-Control: no-store\r\n$more\r\n"
            output.write(response.toByteArray(Charsets.US_ASCII))
        }
        if (request.size != 3 || request[1] != path || request[2] !in setOf("HTTP/1.0", "HTTP/1.1")) {
            return reply("404 Not Found")
        }
        val allow = "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Accept, Range, Content-Type, Origin\r\n"
        if (request[0] == "OPTIONS") return reply("204 No Content", allow)
        if (request[0] != "GET" && request[0] != "HEAD") return reply("405 Method Not Allowed")
        val headers = allow + "Content-Type: audio/aac\r\nAccept-Ranges: none\r\n" +
            "transferMode.dlna.org: Streaming\r\nicy-br: 192\r\n"
        if (request[0] == "HEAD") return reply("200 OK", headers)
        synchronized(this) {
            if (server.isClosed) return
            sink?.close()
            requests++
            sink = client
        }
        reply("200 OK", headers)
        // A renderer can replace its probe GET while the old thread waits
        // for its first frame. Hand the frame to the new GET exactly once.
        synchronized(writer) {
            while (!server.isClosed && sink === client) {
                if (pending == null) pending = frames.poll(200, TimeUnit.MILLISECONDS)
                val frame = pending ?: continue
                if (sink !== client) return
                output.write(frame)
                pending = null
            }
        }
    }

    override fun close() {
        runCatching { server.close() }
        // The socket may remain bound until accept() unwinds. RoomLink
        // closes on its own worker, so wait for the listener to exit here.
        if (server.isClosed) {
            try { listener.join() } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
        sink = null
        peers.forEach { runCatching { it.close() } }
        frames.clear()
    }
}
