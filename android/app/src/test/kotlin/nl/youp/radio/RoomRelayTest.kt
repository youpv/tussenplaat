package nl.youp.radio

import java.io.DataInputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.security.KeyStore
import java.security.cert.CertificateException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import org.junit.Assert.*
import org.junit.Test

class RoomRelayTest {
    private val loop = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)) as Inet4Address

    private fun get(url: String, verb: String = "GET", expect: String = "200",
                    receive: (DataInputStream) -> Unit = {}) {
        val uri = URI.create(url)
        assertEquals("127.0.0.1", uri.host)
        Socket(loop, uri.port).use { client ->
            client.soTimeout = 2_500
            client.getOutputStream().write(
                "$verb ${uri.rawPath} HTTP/1.1\r\nHost: localhost\r\nRange: bytes=0-\r\n\r\n".toByteArray())
            val response = DataInputStream(client.getInputStream())
            val text = StringBuilder()
            while (!text.endsWith("\r\n\r\n") && text.length < 4096) text.append(response.readUnsignedByte().toChar())
            assertTrue(text.toString(), text.startsWith("HTTP/1.1 $expect "))
            if (expect == "200") {
                assertTrue("audio/aac" in text)
                assertTrue("Access-Control-Allow-Origin: *" in text)
                assertTrue("no-store" in text)
            }
            receive(response)
        }
    }

    @Test fun onlyTheTemporaryPathHasAudioAndProbesNeverConsumeTheFirstPacket() {
        RoomRelay(loop, loop).use { server ->
            get(server.url + "suffix", expect = "404")
            get(server.url, "HEAD")
            get(server.url, "OPTIONS", "204")
            get(server.url, "POST", "405")
            assertFalse(server.connected)
            // Reference AAC-LC frame, made with ffmpeg -f lavfi -i
            // anullsrc=r=48000:cl=stereo -b:a 192k -codec:a aac -f adts -
            val raw = byteArrayOf(0x21, 0x10, 0, 0, 0, 0x1c)
            val packet = aacHeader(raw.size) + raw
            val reference = listOf(255, 241, 76, 128, 1, 191, 252, 33, 16, 0, 0, 0, 28).map(Int::toByte).toByteArray()
            server.packet(packet)
            get(server.url) { body ->
                val bytes = ByteArray(13)
                body.readFully(bytes)
                assertArrayEquals(reference, bytes)
                assertTrue(server.connected)
            }
        }
    }

    @Test fun replacingTheProbeWhileItWaitsForSoundKeepsTheFirstFrame() {
        RoomRelay(loop, loop).use { server ->
            get(server.url) { probe ->
                get(server.url) { stream ->
                    assertEquals(-1, probe.read())
                    val expected = ByteArray(150) { (it + 1).toByte() }
                    for (packet in expected.toList().chunked(15)) server.packet(packet.toByteArray())
                    val played = ByteArray(expected.size)
                    stream.readFully(played)
                    assertArrayEquals(expected, played)
                }
            }
        }
    }

    @Test fun allLegalAdtsSizesArePreservedWithoutASilentWrap() {
        for (size in 1..8184) {
            val header = aacHeader(size).map { it.toInt() and 255 }
            val length = (header[3] and 3) * 2048 + header[4] * 8 + (header[5] shr 5)
            assertEquals(size + 7, length)
            assertEquals(1, header[2] shr 6)
            assertEquals(3, (header[2] shr 2) and 15)
            assertEquals(2, header[3] shr 6)
        }
        for (bad in listOf(-1, 0, 8185, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { aacHeader(bad) }
        }
    }

    @Test fun connectionLivesOnlyForTheSelectedAddressAndTheCurrentSession() {
        val other = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 2)) as Inet4Address
        val first = RoomRelay(loop, other)
        val second = RoomRelay(loop, loop)
        first.use { a ->
            second.use { b ->
                assertNotEquals(URI(a.url).path, URI(b.url).path)
                Socket(loop, URI(a.url).port).use { probe ->
                    probe.soTimeout = 2_000
                    assertEquals(-1, probe.getInputStream().read())
                }
                assertFalse(a.connected)
            }
        }
        assertThrows(java.io.IOException::class.java) { Socket(loop, URI(first.url).port).close() }
    }

    @Test fun encoderStartsBeforeTheReceiverAcknowledgesAndAnInterruptedSessionClosesOnce() {
        val initial = CountDownLatch(1)
        val confirmed = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val error = AtomicReference<String>()
        val report = AtomicReference<(String) -> Unit>()
        val decoded = AtomicReference<ShortArray>()
        val link = RoomLink(loop,loop, connect = { url, lost ->
            report.set(lost)
            val heard = CountDownLatch(1)
            val receiver = FutureTask {
                get(url) { input ->
                    initial.countDown()
                    val packet = ByteArray(9)
                    input.readFully(packet)
                    assertArrayEquals(aacHeader(2) + byteArrayOf(8,9), packet)
                    heard.countDown()
                    // Remain connected until the matching control session stops.
                    while (input.read() >= 0) Unit
                }
            }
            thread(isDaemon = true) { receiver.run() }
            assertTrue(heard.await(2, TimeUnit.SECONDS))
            AutoCloseable {
                receiver.get(2, TimeUnit.SECONDS)
                stopped.countDown()
            }
        }, ready = { confirmed.countDown() }, lost = { error.set(it) },
            encoder = { send ->
                object : RoomCodec {
                    override fun write(pcm: ShortArray, gain: Float) {
                        assertEquals(.5f, gain)
                        decoded.set(pcm)
                        send(aacHeader(2) + byteArrayOf(8,9))
                    }
                    override fun close() = Unit
                }
            })
        link.use {
            assertFalse(link.canWrite)
            link.start()
            assertTrue(initial.await(2, TimeUnit.SECONDS))
            val pcm = shortArrayOf(9,8,7,6,5,4)
            link.write(pcm, 2, 6, .5f)
            pcm.fill(0)
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (!confirmed.await(15, TimeUnit.MILLISECONDS) && System.nanoTime() < end)
                link.write(shortArrayOf(7,6,5,4), 0, 4, .5f)
            assertEquals(0, confirmed.count)
            assertArrayEquals(shortArrayOf(7,6,5,4), decoded.get())
            assertNull(error.get())
            report.get()("verbinding kwijt")
            assertTrue(stopped.await(2, TimeUnit.SECONDS))
            assertEquals("verbinding kwijt", error.get())
            report.get()("tweede melding")
            assertEquals("verbinding kwijt", error.get())
        }
    }

    @Test fun aStallOfOneSecondLeavesNoHoleInTheMusic() {
        val music = java.util.concurrent.atomic.AtomicInteger()
        val holes = java.util.concurrent.atomic.AtomicInteger()
        val link = RoomLink(loop, loop, connect = { url, _ ->
            val receiver = FutureTask { get(url) { input -> while (input.read() >= 0) Unit } }
            thread(isDaemon = true) { receiver.run() }
            AutoCloseable { receiver.get(2, TimeUnit.SECONDS) }
        }, ready = {}, lost = {}, encoder = { send ->
            object : RoomCodec {
                override fun write(pcm: ShortArray, gain: Float) {
                    if (pcm[0] != 0.toShort()) music.addAndGet(pcm.size / 2)
                    else if (music.get() > 0) holes.incrementAndGet()
                    send(aacHeader(2) + byteArrayOf(8, 9))
                }
                override fun close() = Unit
            }
        })
        link.use {
            link.start()
            val chunk = ShortArray(1920) { 7 }
            fun play(ms: Int) {
                val end = System.nanoTime() + ms * 1_000_000L
                while (System.nanoTime() < end) if (link.canWrite) link.write(chunk, 0, chunk.size, 1f) else Thread.sleep(5)
            }
            play(1_500)
            assertTrue("voorsprong ${music.get()}", music.get() > RoomLink.LEAD_SECONDS * 48_000 - 4_800)
            Thread.sleep(1_200)
            val before = music.get()
            play(400)
            assertEquals(0, holes.get())
            assertTrue("inhalen ${music.get() - before}", music.get() - before > 48_000)
        }
    }

    @Test fun certificateMustBeConfirmedAndCannotBeReplacedByAnotherTrustedIssuer() {
        // Local JDK test certificates. No TLS connection or device discovery.
        val manager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(null as KeyStore?)
        }.trustManagers.filterIsInstance<X509TrustManager>().single()
        val certificates = manager.acceptedIssuers.filter { runCatching { it.checkValidity() }.isSuccess }
        val cert = certificates.first()
        val reader = RoomIdentity.ReceiverTrust(null)
        assertThrows(CertificateException::class.java) { reader.checkServerTrusted(arrayOf(cert), "RSA") }
        val expected = requireNotNull(reader.seen)
        val connection = RoomIdentity.ReceiverTrust(expected)
        connection.checkServerTrusted(arrayOf(cert), "RSA")
        assertThrows(CertificateException::class.java) {
            connection.checkServerTrusted(arrayOf(certificates[1]), "RSA")
        }
        assertThrows(CertificateException::class.java) { connection.checkServerTrusted(emptyArray(), "RSA") }
    }
}
