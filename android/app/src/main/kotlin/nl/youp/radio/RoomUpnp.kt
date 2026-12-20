package nl.youp.radio

import java.io.StringReader
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URI
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/** One listener-initiated search. Discovery, play and close all block the calling worker. */
internal object RoomUpnp {
    private const val DEVICE = "urn:schemas-upnp-org:device:"
    private const val AV = "urn:schemas-upnp-org:service:AVTransport:"
    private val targets = listOf("${DEVICE}MediaRenderer:1", "${DEVICE}ZonePlayer:1", "${AV}1")
    private val renderer = Regex("${DEVICE}MediaRenderer:[1-9][0-9]*")
    private val transport = Regex("${AV}[1-9][0-9]*")

    fun discover(localAddress: Inet4Address): List<Device> {
        require(localAddress.isSiteLocalAddress || localAddress.isLinkLocalAddress)
        val locations = linkedMapOf<URI, Inet4Address>()
        MulticastSocket(null).use { socket ->
            socket.bind(InetSocketAddress(localAddress, 0))
            socket.networkInterface = requireNotNull(NetworkInterface.getByInetAddress(localAddress))
            socket.timeToLive = 2
            val multicast = InetSocketAddress("239.255.255.250", 1900)
            for (target in targets) {
                val query = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\nMX: 1\r\nST: $target\r\n\r\n").toByteArray()
                socket.send(DatagramPacket(query, query.size, multicast))
            }
            val end = System.nanoTime() + 1_500_000_000L
            val buffer = ByteArray(4096)
            while (locations.size < 32 && !Thread.currentThread().isInterrupted) {
                val remaining = (end - System.nanoTime()) / 1_000_000
                if (remaining <= 0) break
                socket.soTimeout = remaining.toInt()
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    break
                }
                val sender = packet.address as? Inet4Address ?: continue
                if (sender == localAddress) continue
                location(sender, String(buffer, 0, packet.length, Charsets.US_ASCII))?.let { locations[it] = sender }
            }
        }
        val end = System.nanoTime() + 4_000_000_000L
        val devices = mutableListOf<Device>()
        for ((uri, address) in locations) {
            if (System.nanoTime() >= end || Thread.currentThread().isInterrupted) break
            try {
                describe(localAddress, address, uri, RoomUpnpHttp(localAddress, address))?.let { devices += it }
            } catch (_: Exception) {
                // A stale or malformed announcement must not hide other renderers.
            }
        }
        return devices.distinctBy { it.address to it.name }.sortedBy { it.name }
    }

    internal fun location(sender: Inet4Address, reply: String): URI? {
        if (!sender.isSiteLocalAddress && !sender.isLinkLocalAddress) return null
        val lines = reply.lineSequence().takeWhile { it.isNotBlank() }.iterator()
        if (!lines.hasNext() || !lines.next().startsWith("HTTP/1.1 200 ")) return null
        val headers = lines.asSequence().associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        if (headers["st"] !in targets) return null
        val url = headers["location"] ?: return null
        return try {
            endpoint(URI.create(url), sender)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun endpoint(uri: URI, address: Inet4Address): URI {
        require(uri.scheme == "http" || uri.scheme == "https")
        require(uri.host == address.hostAddress && uri.rawUserInfo == null && uri.rawFragment == null)
        require(uri.port == -1 || uri.port in 1..65535)
        return uri
    }

    internal fun interface Transport {
        fun exchange(uri: URI, action: String?, body: String): String
    }

    internal fun describe(local: Inet4Address, address: Inet4Address, uri: URI, http: Transport): Device? {
        val root = parse(http.exchange(uri, null, ""))
        val top = root["device"] ?: return null
        val device = top.devices().firstOrNull { renderer.matches(it.value("deviceType")) } ?: return null
        val service = device["serviceList"]?.children?.firstOrNull {
            it.name == "service" && transport.matches(it.value("serviceType"))
        } ?: return null
        val path = service.value("controlURL").ifEmpty { return null }
        val base = root.value("URLBase").ifEmpty { uri.toString() }
        val control = endpoint(URI.create(base).resolve(path), address)
        val manufacturer = top.value("manufacturer") + " " + device.value("manufacturer") + " " + device.value("modelName")
        val kind = when {
            manufacturer.contains("Sonos", true) || top.value("deviceType") == "${DEVICE}ZonePlayer:1" -> "Sonos"
            manufacturer.contains("Denon", true) -> "Denon"
            else -> "DLNA"
        }
        val name = top.value("roomName").ifEmpty { device.value("friendlyName") }
            .ifEmpty { top.value("friendlyName") }.ifEmpty { return null }
        return Device(name.take(100), address, kind, local, control, service.value("serviceType"), http)
    }

    class Device internal constructor(
        val name: String,
        val address: Inet4Address,
        val kind: String,
        private val local: Inet4Address,
        private val control: URI,
        private val service: String,
        private val http: Transport,
    ) {
        fun play(url: String, title: String): AutoCloseable {
            val stream = endpoint(URI.create(url), local)
            require(stream.rawPath.length > 1)
            val sonos = kind == "Sonos"
            val current = if (sonos && stream.scheme == "http") "x-rincon-mp3radio:${stream.rawSchemeSpecificPart}" else url
            val resource = if (sonos) {
                """<desc id="cdudn" nameSpace="urn:schemas-rinconnetworks-com:metadata-1-0/">RINCON_AssociatedZPUDN</desc>"""
            } else {
                """<res protocolInfo="http-get:*:audio/aac:*">${escape(url)}</res>"""
            }
            val metadata = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"
                xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
                <item id="R:0/0/0" parentID="R:0/0" restricted="true">
                <dc:title>${escape(title)}</dc:title><upnp:class>object.item.audioItem.audioBroadcast</upnp:class>
                $resource</item></DIDL-Lite>"""
            action("SetAVTransportURI", "<CurrentURI>${escape(current)}</CurrentURI>" +
                "<CurrentURIMetaData>${escape(metadata)}</CurrentURIMetaData>")
            action("Play", "<Speed>1</Speed>")
            val closed = AtomicBoolean()
            return AutoCloseable {
                if (closed.compareAndSet(false, true)) {
                    try {
                        // The listener may have started something else since we connected.
                        if (action("GetMediaInfo").value("CurrentURI") == current) action("Stop")
                    } catch (_: Exception) {
                        // Losing contact never warrants an unconditional Stop.
                    }
                }
            }
        }

        private fun action(name: String, args: String = ""): Tag {
            val body = """<?xml version="1.0" encoding="utf-8"?>
                <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
                    s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
                <s:Body><u:$name xmlns:u="$service"><InstanceID>0</InstanceID>$args</u:$name></s:Body></s:Envelope>"""
            val response = parse(http.exchange(control, "$service#$name", body))
            return checkNotNull(response["Body"]?.get("${name}Response"))
        }
    }

    private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private class Tag(val name: String) {
        val children = mutableListOf<Tag>()
        val text = StringBuilder()
        operator fun get(key: String) = children.firstOrNull { it.name == key }
        fun value(key: String) = get(key)?.text?.toString()?.trim().orEmpty()
        fun devices(): Sequence<Tag> = sequence {
            yield(this@Tag)
            for (child in get("deviceList")?.children.orEmpty()) if (child.name == "device") yieldAll(child.devices())
        }
    }

    private fun parse(xml: String): Tag {
        // Use the same decoded characters for the DTD check and parser on Android and the JVM.
        require("<!DOCTYPE" !in xml && "<!ENTITY" !in xml)
        val stack = ArrayDeque<Tag>()
        stack.push(Tag(""))
        val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
        parser.parse(InputSource(StringReader(xml.removePrefix("\uFEFF"))), object : DefaultHandler() {
            override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException()
            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                require(stack.size <= 32)
                val tag = Tag(localName)
                stack.element().children += tag
                stack.push(tag)
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                stack.element().text.append(ch, start, length)
            }
            override fun endElement(uri: String, localName: String, qName: String) {
                stack.pop()
            }
        })
        return stack.element().children.single()
    }
}
