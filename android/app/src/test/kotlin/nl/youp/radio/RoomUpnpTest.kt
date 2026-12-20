package nl.youp.radio

import java.io.EOFException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomUpnpTest {
    private val local = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5)) as Inet4Address
    private val peer = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 20)) as Inet4Address
    private val description = URI.create("http://10.0.0.20:1400/xml/device.xml")
    private val stream = "http://10.0.0.5:8080/unique/live.aac"
    private val service = "urn:schemas-upnp-org:service:AVTransport:1"
    private val renderer = """<device>
        <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
        <friendlyName>AVR &amp; TV</friendlyName><manufacturer>DENON</manufacturer>
        <serviceList>
        <service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
        <controlURL>/wrong</controlURL></service>
        <service><serviceType>$service</serviceType><controlURL>control</controlURL></service>
        </serviceList></device>"""
    private val denon = """<root xmlns="urn:schemas-upnp-org:device-1-0">
        <URLBase>http://10.0.0.20:8000/upnp/</URLBase>$renderer</root>"""

    private inner class Receiver(val xml: String = denon) : RoomUpnp.Transport {
        val commands = mutableListOf<String>()
        var target: URI? = null
        var setBody = ""
        var current = stream
        var fault: String? = null
        fun device() = RoomUpnp.describe(local, peer, description, this)

        override fun exchange(uri: URI, action: String?, body: String): String {
            if (action == null) {
                assertEquals(description, uri)
                return xml
            }
            val name = action.substringAfter('#')
            assertEquals("$service#$name", action)
            assertTrue("<InstanceID>0</InstanceID>" in body)
            assertTrue("""<u:$name xmlns:u="$service">""" in body)
            commands += name
            target = uri
            if (name == "SetAVTransportURI") setBody = body
            if (name == "Play") assertTrue("<Speed>1</Speed>" in body)
            val result = if (name == "GetMediaInfo") "<CurrentURI>$current</CurrentURI>" else ""
            val response = if (name == fault) "<s:Fault/>" else
                """<u:${name}Response xmlns:u="$service">$result</u:${name}Response>"""
            return """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
                <s:Body>$response</s:Body></s:Envelope>"""
        }
    }

    @Test fun onlyAcceptsSearchResponsesFromTheAdvertisedPrivateAddress() {
        fun response(location: String) = "HTTP/1.1 200 OK\r\nST: $service\r\nlOcAtIoN: $location\r\n\r\n"
        assertEquals(description, RoomUpnp.location(peer, response(description.toString())))
        val secure = URI.create("https://10.0.0.20/device.xml")
        assertEquals(secure, RoomUpnp.location(peer, response(secure.toString())))
        for (invalid in listOf("http://10.0.0.21/", "http://user@10.0.0.20/", "file:///xml",
            "http://some.host/", "http://10.0.0.20:99999/", "malformed uri")) {
            assertNull(RoomUpnp.location(peer, response(invalid)))
        }
        val outside = InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4)) as Inet4Address
        assertNull(RoomUpnp.location(outside, response("http://1.2.3.4/")))
        assertNull(RoomUpnp.location(peer, response(description.toString()).replace("200", "302")))
    }

    @Test fun usesRendererControlAndEscapesBroadcastMetadataInSoap() {
        val receiver = Receiver()
        val device = receiver.device()!!
        assertEquals(peer, device.address)
        assertEquals("AVR & TV", device.name)
        assertEquals("Denon", device.kind)
        assertTrue(receiver.commands.isEmpty())
        val player = device.play(stream, "R&B <live>")
        assertEquals(URI.create("http://10.0.0.20:8000/upnp/control"), receiver.target)
        assertTrue("<CurrentURI>$stream</CurrentURI>" in receiver.setBody)
        assertTrue("http-get:*:audio/aac:*" in receiver.setBody)
        assertTrue("R&amp;amp;B &amp;lt;live&amp;gt;" in receiver.setBody)
        player.close()
        player.close()
        assertEquals(listOf("SetAVTransportURI", "Play", "GetMediaInfo", "Stop"), receiver.commands)
    }

    @Test fun sonosRoomHasAnEmbeddedRendererAndARadioUri() {
        val receiver = Receiver("""<root><device>
            <deviceType>urn:schemas-upnp-org:device:ZonePlayer:1</deviceType>
            <roomName>Keuken</roomName><deviceList>
            <device><deviceType>urn:schemas-upnp-org:device:MediaServer:1</deviceType></device>
            ${renderer.replace("DENON", "Sonos, Inc.")}</deviceList></device></root>""")
        val device = receiver.device()!!
        assertEquals("Keuken", device.name)
        assertEquals("Sonos", device.kind)
        val player = device.play(stream, "Radio")
        receiver.current = stream.replace("http:", "x-rincon-mp3radio:")
        assertEquals(description.resolve("control"), receiver.target)
        assertTrue("<CurrentURI>${receiver.current}</CurrentURI>" in receiver.setBody)
        player.close()
        assertEquals("Stop", receiver.commands.last())
    }

    @Test fun changedStreamOrUnavailableMediaInfoNeverTriggersStop() {
        for (fault in listOf(null, "GetMediaInfo")) {
            val receiver = Receiver()
            val player = receiver.device()!!.play(stream, "Radio")
            receiver.fault = fault
            if (fault == null) receiver.current = stream.replace("unique", "someone-else")
            player.close()
            assertEquals(listOf("SetAVTransportURI", "Play", "GetMediaInfo"), receiver.commands)
        }
    }

    @Test fun invalidDescriptionOrStreamCannotIssueCommands() {
        assertNull(Receiver(denon.replace("MediaRenderer", "MediaServer")).device())
        assertNull(Receiver(denon.replace("AVTransport", "Foo")).device())
        val dtd = """<!DOCTYPE root [<!ENTITY x SYSTEM "file:///missing">]>"""
        for (xml in listOf(dtd + denon, denon.replace("10.0.0.20", "10.0.0.21"),
            denon.replace(">control<", ">//example.org/control<"))) {
            assertThrows(IllegalArgumentException::class.java) { Receiver(xml).device() }
        }
        val receiver = Receiver()
        val device = receiver.device()!!
        assertThrows(IllegalArgumentException::class.java) { device.play("http://10.0.0.6/live.aac", "Radio") }
        assertTrue(receiver.commands.isEmpty())
        receiver.fault = "SetAVTransportURI"
        assertThrows(IllegalStateException::class.java) { device.play(stream, "Radio") }
        assertEquals(listOf("SetAVTransportURI"), receiver.commands)
    }

    @Test fun httpUsesByteLengthsDecodesChunksAndRefusesRedirectsAndInvalidBodies() {
        val request = RoomUpnpHttp.request(description, "$service#Play", "é").toString(Charsets.UTF_8)
        assertTrue(request.startsWith("POST /xml/device.xml HTTP/1.1\r\nHost: 10.0.0.20:1400\r\n"))
        assertTrue("SOAPAction: \"$service#Play\"\r\n" in request)
        assertTrue(request.endsWith("Content-Length: 2\r\n\r\né"))
        fun read(reply: String) = RoomUpnpHttp.response(reply.byteInputStream())
        val ok = "HTTP/1.1 200 OK\r\n"
        assertEquals("été", read(ok + "Content-Length: 5\r\n\r\nété"))
        assertEquals("été", read(ok + "Transfer-Encoding: chunked\r\n\r\n2\r\né\r\n3\r\nté\r\n0\r\n\r\n"))
        assertEquals("été", read(ok + "\r\nété"))
        assertThrows(IllegalStateException::class.java) { read("HTTP/1.1 302 Found\r\nLocation: /redirect\r\n\r\n") }
        assertThrows(IllegalStateException::class.java) { read(ok + "Content-Length: 500000\r\n\r\n") }
        assertThrows(EOFException::class.java) { read(ok + "Content-Length: 5\r\n\r\nabc") }
    }
}
