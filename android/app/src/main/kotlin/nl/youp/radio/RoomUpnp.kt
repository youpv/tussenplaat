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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
    private val renderer = Regex("${DEVICE}MediaRenderer:[1-9][0-9]*", RegexOption.IGNORE_CASE)
    private val zone = Regex("${DEVICE}ZonePlayer:[1-9][0-9]*", RegexOption.IGNORE_CASE)
    private val transport = Regex("${AV}[1-9][0-9]*", RegexOption.IGNORE_CASE)
    private val rendering = Regex("urn:schemas-upnp-org:service:RenderingControl:[12]", RegexOption.IGNORE_CASE)

    /** Fetch descriptions while other receivers are still answering. Only the
     * responding peer can be contacted, and only on this Wi-Fi / Ethernet link. */
    fun discover(local: Inet4Address, found: (Device) -> Unit): Int {
        require(local.isSiteLocalAddress || local.isLinkLocalAddress)
        val locations = mutableSetOf<URI>()
        val answered = AtomicBoolean()
        val queries = Executors.newFixedThreadPool(4)
        try {
            MulticastSocket(null).use { socket ->
                // Bind to the LAN address and the multicast interface. A second Network.bindSocket
                // on an unbound multicast socket failed on the Samsung before any M-SEARCH was sent.
                socket.bind(InetSocketAddress(local, 0))
                socket.networkInterface = requireNotNull(NetworkInterface.getByInetAddress(local))
                socket.timeToLive = 2
                val multicast = InetSocketAddress("239.255.255.250", 1900)
                val buffer = ByteArray(8192)
                // Some renderers only report their own UPnP version in response to ssdp:all.
                for (round in listOf(targets, listOf("ssdp:all"))) {
                    if (Thread.currentThread().isInterrupted) break
                    for (target in round) {
                        val query = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\nMX: 1\r\nST: $target\r\n\r\n").toByteArray()
                        socket.send(DatagramPacket(query, query.size, multicast))
                    }
                    val end = System.nanoTime() + 1_850_000_000L
                    while (locations.size < 32 && !Thread.currentThread().isInterrupted) {
                        val remaining = (end - System.nanoTime()) / 1_000_000
                        if (remaining <= 0) break
                        socket.soTimeout = minOf(250, remaining.toInt())
                        val packet = DatagramPacket(buffer, buffer.size)
                        try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                        val peer = packet.address as? Inet4Address ?: continue
                        if (peer == local) continue
                        val uri = location(peer, String(buffer, 0, packet.length, Charsets.US_ASCII)) ?: continue
                        if (!locations.add(uri)) continue
                        queries.execute {
                            try {
                                val device = describe(local, peer, uri, RoomUpnpHttp(local, peer))
                                if (device != null && !Thread.currentThread().isInterrupted) {
                                    answered.set(true)
                                    found(device)
                                }
                            } catch (_: Exception) {
                                // A stale or malformed announcement cannot hide other renderers.
                            }
                        }
                    }
                }
            }
            queries.shutdown()
            queries.awaitTermination(3, TimeUnit.SECONDS)
        } finally { queries.shutdownNow() }
        return if (!answered.get() && locations.isNotEmpty()) R.string.room_unreachable else 0
    }

    internal fun location(sender: Inet4Address, reply: String): URI? {
        if (!sender.isSiteLocalAddress && !sender.isLinkLocalAddress) return null
        val lines = reply.lineSequence().takeWhile { it.isNotBlank() }.iterator()
        if (!lines.hasNext()) return null
        val status = lines.next().trim().split(' ', limit = 3)
        if (status.first() !in listOf("HTTP/1.0", "HTTP/1.1") || status.getOrNull(1) != "200") return null
        val headers = lines.asSequence().associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val type = headers["st"] ?: return null
        if (!renderer.matches(type) && !zone.matches(type) && !transport.matches(type)) return null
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
        val device = top.devices().firstOrNull {
            (renderer.matches(it.value("deviceType")) || zone.matches(it.value("deviceType"))) &&
                it["serviceList"]?.children.orEmpty().any { row -> transport.matches(row.value("serviceType")) }
        } ?: return null
        val services = device["serviceList"]?.children ?: return null
        val service = services.firstOrNull {
            it.name == "service" && transport.matches(it.value("serviceType"))
        } ?: return null
        val path = service.value("controlURL").ifEmpty { return null }
        val base = URI.create(root.value("URLBase").ifEmpty { uri.toString() })
        val control = endpoint(base.resolve(path), address)
        val manufacturer = top.value("manufacturer") + " " + device.value("manufacturer") + " " + device.value("modelName")
        val kind = when {
            manufacturer.contains("Sonos", true) || zone.matches(top.value("deviceType")) -> "Sonos"
            manufacturer.contains("Denon", true) -> "Denon"
            else -> "DLNA"
        }
        val name = top.value("roomName").ifEmpty { device.value("friendlyName") }
            .ifEmpty { top.value("friendlyName") }.ifEmpty { return null }
        val volume = services.firstOrNull {
            it.name == "service" && rendering.matches(it.value("serviceType"))
        }?.let { row ->
            try {
                val url = row.value("controlURL").ifEmpty { return@let null }
                val scpd = row.value("SCPDURL").ifEmpty { return@let null }
                RenderingControl(http, row.value("serviceType"), endpoint(base.resolve(url), address),
                    endpoint(base.resolve(scpd), address))
            } catch (_: IllegalArgumentException) {
                // A broken optional service must not prevent playback.
                null
            }
        }
        return Device(name.take(100), address, kind, local, control, service.value("serviceType"), http, volume)
    }

    class Device internal constructor(
        val name: String,
        val address: Inet4Address,
        val kind: String,
        private val local: Inet4Address,
        private val control: URI,
        private val service: String,
        private val http: Transport,
        val volume: RoomVolume?,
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

        private fun action(name: String, args: String = "") = http.action(control, service, name, args)
    }

    private class RenderingControl(
        private val http: Transport,
        private val service: String,
        private val control: URI,
        scpd: URI,
    ) : RoomVolume {
        // UPnP Volume is a device-specific position, not necessarily a percentage.
        private val scale by lazy { volumeScale(parse(http.exchange(scpd, null, ""))) }
        private var last: RoomLevel? = null

        private fun master(name: String, args: String = "") =
            http.action(control, service, name, "<Channel>Master</Channel>$args")

        override fun readLevel(): RoomLevel? {
            last = null
            val range = scale ?: return null
            val raw = master("GetVolume").value("CurrentVolume").toIntOrNull() ?: return null
            if (raw !in range.first..range.last || (raw - range.first) % range.step != 0) return null
            val muted = when (master("GetMute").value("CurrentMute").lowercase()) {
                "0", "false", "no" -> false
                "1", "true", "yes" -> true
                else -> return null
            }
            val span = range.last - range.first
            val percent = ((raw - range.first) * 100 + span / 2) / span
            return RoomLevel(percent, muted).also { last = it }
        }

        override fun setLevel(level: RoomLevel) {
            val current = checkNotNull(last ?: readLevel())
            val range = checkNotNull(scale)
            last = null
            // Mute first, unmute last. Never expose the previous loud level if SetVolume fails.
            if (level.muted && !current.muted) master("SetMute", "<DesiredMute>1</DesiredMute>")
            if (level.value != current.value) {
                val steps = (range.last - range.first) / range.step
                val raw = range.first + (level.value * steps / 100) * range.step
                master("SetVolume", "<DesiredVolume>$raw</DesiredVolume>")
            }
            if (!level.muted && current.muted) master("SetMute", "<DesiredMute>0</DesiredMute>")
            last = level
        }
    }

    private fun volumeScale(scpd: Tag): IntProgression? {
        val actions = scpd["actionList"]?.children?.map { it.value("name") } ?: return null
        if (!actions.containsAll(listOf("GetVolume", "SetVolume", "GetMute", "SetMute"))) return null
        val range = scpd["serviceStateTable"]?.children?.firstOrNull {
            it.name == "stateVariable" && it.value("name") == "Volume"
        }?.get("allowedValueRange") ?: return null
        val min = range.value("minimum").toIntOrNull() ?: return null
        val max = range.value("maximum").toIntOrNull() ?: return null
        val step = range.value("step").ifEmpty { "1" }.toIntOrNull() ?: return null
        if (min !in 0..65535 || max !in min..65535 || step !in 1..(max - min)) return null
        return min..max step step
    }

    private fun Transport.action(control: URI, service: String, name: String, args: String): Tag {
        val body = """<?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
                s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
            <s:Body><u:$name xmlns:u="$service"><InstanceID>0</InstanceID>$args</u:$name></s:Body></s:Envelope>"""
        val response = parse(exchange(control, "$service#$name", body))
        return checkNotNull(response["Body"]?.get("${name}Response"))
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
