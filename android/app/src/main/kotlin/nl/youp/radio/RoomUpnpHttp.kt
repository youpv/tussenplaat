package nl.youp.radio

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** UPnP usually speaks plaintext. Keep that exception confined to the actual SSDP peer. */
internal class RoomUpnpHttp(private val local: Inet4Address, private val peer: Inet4Address) : RoomUpnp.Transport {
    override fun exchange(uri: URI, action: String?, body: String): String {
        val secure = uri.scheme == "https"
        val port = if (uri.port != -1) uri.port else if (secure) 443 else 80
        val timeout = if (action == null) 1_000 else 2_500
        return Socket(Proxy.NO_PROXY).use { tcp ->
            tcp.bind(InetSocketAddress(local, 0))
            tcp.connect(InetSocketAddress(peer, port), timeout)
            tcp.soTimeout = timeout
            val socket = if (secure) {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val tls = factory.createSocket(tcp, uri.host, port, true) as SSLSocket
                tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                tls.startHandshake()
                tls
            } else tcp
            socket.use {
                val output = it.getOutputStream()
                output.write(request(uri, action, body))
                output.flush()
                response(it.getInputStream())
            }
        }
    }

    companion object {
        internal fun request(uri: URI, action: String?, body: String): ByteArray {
            val method = if (action == null) "GET" else "POST"
            val target = uri.rawPath.ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
            val headers = buildString {
                append("$method $target HTTP/1.1\r\nHost: ${uri.rawAuthority}\r\nConnection: close\r\n")
                if (action != null) {
                    append("Content-Type: text/xml; charset=\"utf-8\"\r\nSOAPAction: \"$action\"\r\n")
                    append("Content-Length: ${body.toByteArray().size}\r\n")
                }
                append("\r\n")
            }
            return (headers + body).toByteArray()
        }

        /** One response only, no redirects. Include all headers and chunk framing in the limit. */
        internal fun response(wire: InputStream): String {
            val input = wire.buffered()
            val deadline = System.nanoTime() + 3_000_000_000L
            var remaining = 256 * 1024
            fun next(): Int {
                check(remaining-- > 0 && System.nanoTime() < deadline)
                return input.read()
            }
            fun line() = buildString {
                while (true) {
                    val byte = next()
                    if (byte == -1) throw EOFException()
                    if (byte == 10) break
                    if (byte != 13) append(byte.toChar())
                }
            }
            val status = line().split(' ', limit = 3)
            check(status.first().startsWith("HTTP/") && status.getOrNull(1) == "200")
            var length: Int? = null
            var chunked = false
            while (true) {
                val header = line()
                if (header.isEmpty()) break
                val value = header.substringAfter(':').trim()
                when (header.substringBefore(':').lowercase()) {
                    "content-length" -> length = value.toInt()
                    "transfer-encoding" -> {
                        check(value.equals("chunked", true))
                        chunked = true
                    }
                }
            }
            val body = ByteArrayOutputStream()
            fun copy(count: Int) {
                check(count in 0..remaining)
                repeat(count) {
                    val byte = next()
                    if (byte == -1) throw EOFException()
                    body.write(byte)
                }
            }
            when {
                chunked -> while (true) {
                    val count = line().substringBefore(';').trim().toInt(16)
                    if (count == 0) break
                    copy(count)
                    check(line().isEmpty())
                }
                length != null -> copy(length)
                else -> while (true) {
                    val byte = next()
                    if (byte == -1) break
                    body.write(byte)
                }
            }
            return body.toByteArray().toString(Charsets.UTF_8)
        }
    }
}
