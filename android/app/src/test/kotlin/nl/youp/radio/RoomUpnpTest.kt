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
    private val rendering = "urn:schemas-upnp-org:service:RenderingControl:1"
    private val controls = """<scpd xmlns="urn:schemas-upnp-org:service-1-0"><actionList>
        <action><name>GetVolume</name></action><action><name>SetVolume</name></action>
        <action><name>GetMute</name></action><action><name>SetMute</name></action>
        </actionList><serviceStateTable>
        <stateVariable><name>VolumeDB</name><allowedValueRange>
        <minimum>-1000</minimum><maximum>0</maximum></allowedValueRange></stateVariable>
        <stateVariable><name>Volume</name><dataType>ui2</dataType><allowedValueRange>
        <minimum>0</minimum><maximum>100</maximum></allowedValueRange></stateVariable>
        </serviceStateTable></scpd>"""
    private val renderer = """<device>
        <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
        <friendlyName>AVR &amp; TV</friendlyName><manufacturer>DENON</manufacturer>
        <serviceList>
        <service><serviceType>$rendering</serviceType>
        <controlURL>/render</controlURL><SCPDURL>render.xml</SCPDURL></service>
        <service><serviceType>$service</serviceType><controlURL>control</controlURL></service>
        </serviceList></device>"""
    private val denon = """<root xmlns="urn:schemas-upnp-org:device-1-0">
        <URLBase>http://10.0.0.20:8000/upnp/</URLBase>$renderer</root>"""

    private inner class Receiver(val xml: String = denon, val scpd: String = controls) : RoomUpnp.Transport {
        val requests = mutableListOf<URI>()
        val commands = mutableListOf<String>()
        val desired = mutableListOf<String>()
        var target: URI? = null
        var setBody = ""
        var current = stream
        var volume = "34"
        var mute = "0"
        var fault: String? = null
        fun device() = RoomUpnp.describe(local, peer, description, this)

        override fun exchange(uri: URI, action: String?, body: String): String {
            if (action == null) {
                requests += uri
                return if (uri == description) xml else scpd
            }
            val name = action.substringAfter('#')
            val type = if (name in listOf("GetVolume", "GetMute", "SetVolume", "SetMute")) {
                assertTrue("<InstanceID>0</InstanceID><Channel>Master</Channel>" in body)
                if (name.startsWith("Set")) desired += body.substringAfter("</Channel>").substringBefore("</u:")
                if (rendering in xml) rendering else rendering.dropLast(1) + "2"
            } else service
            assertEquals("$type#$name", action)
            assertTrue("<InstanceID>0</InstanceID>" in body)
            assertTrue("""<u:$name xmlns:u="$type">""" in body)
            commands += name
            target = uri
            if (name == "SetAVTransportURI") setBody = body
            if (name == "Play") assertTrue("<Speed>1</Speed>" in body)
            val result = when (name) {
                "GetMediaInfo" -> "<CurrentURI>$current</CurrentURI>"
                "GetVolume" -> "<CurrentVolume>$volume</CurrentVolume>"
                "GetMute" -> "<CurrentMute>$mute</CurrentMute>"
                else -> ""
            }
            val response = if (name == fault) "<s:Fault/>" else
                """<u:${name}Response xmlns:u="$type">$result</u:${name}Response>"""
            return """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
                <s:Body>$response</s:Body></s:Envelope>"""
        }
    }

    @Test fun onlyAcceptsSearchResponsesFromTheAdvertisedPrivateAddress() {
        fun response(location: String) = "HTTP/1.1 200 OK\r\nST: $service\r\nlOcAtIoN: $location\r\n\r\n"
        assertEquals(description, RoomUpnp.location(peer, response(description.toString())))
        // Some DLNA receivers answer ssdp:all with their actual device version.
        for (type in listOf("urn:schemas-upnp-org:device:MediaRenderer:3", "urn:schemas-upnp-org:device:ZonePlayer:1",
            "urn:schemas-upnp-org:service:AVTransport:2")) {
            assertEquals(description, RoomUpnp.location(peer, response(description.toString())
                .replace(service, type).replace("HTTP/1.1 200 OK", "HTTP/1.0 200")))
        }
        assertNull(RoomUpnp.location(peer, response(description.toString()).replace(service, "upnp:rootdevice")))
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
        assertEquals(listOf(description), receiver.requests)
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
        assertEquals(listOf(description), receiver.requests)
        val volume = device.volume!!
        assertEquals(RoomLevel(34), volume.readLevel())
        assertEquals(description.resolve("/render"), receiver.target)
        assertEquals(listOf(description, description.resolve("render.xml")), receiver.requests)
        volume.setLevel(RoomLevel(34, true))
        assertEquals(listOf("<DesiredMute>1</DesiredMute>"), receiver.desired)
    }

    @Test fun denonUsesTheAdvertisedScaleAndLowersVolumeBeforeUnmuting() {
        val scale = controls.replace("<minimum>0</minimum><maximum>100</maximum>",
            "<minimum>10</minimum><maximum>210</maximum><step>4</step>")
        val receiver = Receiver(denon.replace("RenderingControl:1", "RenderingControl:2"), scale)
        val volume = receiver.device()!!.volume!!
        assertEquals(listOf(description), receiver.requests)
        receiver.volume = "170"
        receiver.mute = "true"
        assertEquals(RoomLevel(80, true), volume.readLevel())
        receiver.volume = "150"
        assertEquals(RoomLevel(70, true), volume.readLevel())
        assertEquals(listOf(description, URI.create("http://10.0.0.20:8000/upnp/render.xml")), receiver.requests)
        assertEquals(listOf("GetVolume", "GetMute", "GetVolume", "GetMute"), receiver.commands)
        volume.setLevel(RoomLevel(31))
        assertEquals(URI.create("http://10.0.0.20:8000/render"), receiver.target)
        assertEquals(listOf("<DesiredVolume>70</DesiredVolume>", "<DesiredMute>0</DesiredMute>"), receiver.desired)
        volume.setLevel(RoomLevel(100, true))
        assertEquals(listOf("<DesiredMute>1</DesiredMute>", "<DesiredVolume>210</DesiredVolume>"),
            receiver.desired.takeLast(2))
        receiver.fault = "SetVolume"
        assertThrows(IllegalStateException::class.java) { volume.setLevel(RoomLevel(0)) }
        assertEquals("<DesiredVolume>10</DesiredVolume>", receiver.desired.last())
    }

    @Test fun unavailableOrOffPeerRenderingControlDoesNotAffectPlayback() {
        for (xml in listOf(denon.replace(rendering, "other"), denon.replace("/render", "bad uri"),
            denon.replace("/render", "http://10.0.0.21/render"), denon.replace("render.xml", "//10.0.0.21/scpd"),
            denon.replace("render.xml", ""))) {
            val receiver = Receiver(xml)
            val device = receiver.device()!!
            assertNull(device.volume)
            device.play(stream, "Radio").close()
            assertEquals(listOf(description), receiver.requests)
            assertEquals(listOf("SetAVTransportURI", "Play", "GetMediaInfo", "Stop"), receiver.commands)
        }
    }

    @Test fun refusesToWriteWithAnUnknownRangeOrCurrentState() {
        for (scpd in listOf(controls.replace("SetMute", "other"), controls.replace("100", "0"),
            controls.replace("</maximum>", "</maximum><step>0</step>"))) {
            val receiver = Receiver(scpd = scpd)
            val volume = receiver.device()!!.volume!!
            assertNull(volume.readLevel())
            assertThrows(IllegalStateException::class.java) { volume.setLevel(RoomLevel(20)) }
            assertTrue(receiver.commands.isEmpty())
        }
        val receiver = Receiver()
        val volume = receiver.device()!!.volume!!
        receiver.volume = "101"
        assertNull(volume.readLevel())
        receiver.volume = "40"
        receiver.mute = "unknown"
        assertNull(volume.readLevel())
        assertThrows(IllegalStateException::class.java) { volume.setLevel(RoomLevel(40)) }
        assertTrue(receiver.desired.isEmpty())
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
