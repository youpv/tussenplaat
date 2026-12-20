package nl.youp.radio

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Cast receivers on the LAN present device certificates. First contact
 * deliberately fails TLS after reading the leaf. Control messages and the
 * one-use URL are sent only on a second connection pinned by the listener.
 * No global change to the phone's certificate store or HTTPS client.
 */
internal object RoomIdentity {
    fun fingerprint(certificate: X509Certificate) =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString(":") { "%02X".format(it) }

    fun identify(target: RoomTarget.Cast): String {
        val probe = ReceiverTrust(null)
        try { connect(target, probe).close() }
        catch (error: IOException) { if (probe.seen == null) throw error }
        return checkNotNull(probe.seen)
    }

    fun open(target: RoomTarget.Cast, pin: String): Socket = connect(target, ReceiverTrust(pin))

    // Never used for HTTPS. Reject the initial connection and every non-pinned receiver.
    @android.annotation.SuppressLint("CustomX509TrustManager")
    internal class ReceiverTrust(private val pin: String?) : X509TrustManager {
        var seen: String? = null
            private set
        override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Geen clientverbinding")
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val certificate = chain?.firstOrNull() ?: throw CertificateException("Certificaat ontbreekt")
            certificate.checkValidity()
            val found = fingerprint(certificate)
            seen = found
            if (found != pin) throw CertificateException("Bevestig het Cast-apparaat op de telefoon.")
        }
    }

    private fun connect(target: RoomTarget.Cast, trust: ReceiverTrust): SSLSocket {
        val factory = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory
        val socket = factory.createSocket() as SSLSocket
        return try {
            socket.bind(InetSocketAddress(target.local, 0))
            socket.soTimeout = 5_000
            socket.connect(InetSocketAddress(target.address, target.port), 4_000)
            socket.startHandshake()
            socket
        } catch (error: Exception) {
            runCatching { socket.close() }
            throw error
        }
    }
}
