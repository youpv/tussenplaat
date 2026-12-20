package nl.youp.radio

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.DiscoveryRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.annotation.RequiresApi
import java.net.Inet4Address
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Discovery, control and the audio relay use the same local interface. */
internal sealed class RoomTarget(
    val local: Inet4Address, val address: Inet4Address, val name: String, val kind: String,
) {
    class Cast(local: Inet4Address, address: Inet4Address, name: String, val port: Int, val id: String) : RoomTarget(local, address, name, "Google Cast")

    class Renderer(local: Inet4Address, val device: RoomUpnp.Device) :
        RoomTarget(local, device.address, device.name, device.kind)
}

private const val CAST_SERVICE = "_googlecast._tcp"
private val direct = Executor { it.run() }

internal class RoomDiscovery(private val context: Context) {
    /** Runs only while the user is looking at the device picker. The default
     * Internet network may be cellular or a VPN even with Wi-Fi connected. */
    @Suppress("DEPRECATION")
    fun search(found: (RoomTarget) -> Unit): Int {
        val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
        val active = manager.activeNetwork
        var issue = R.string.room_network
        for (network in (listOfNotNull(active) + manager.allNetworks).distinct()) {
            val caps = manager.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            if (!wifi && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            issue = R.string.room_address
            val addresses = manager.getLinkProperties(network)?.linkAddresses.orEmpty()
                .map { it.address }.filterIsInstance<Inet4Address>()
            val local = addresses.firstOrNull { it.isSiteLocalAddress }
                ?: addresses.firstOrNull { it.isLinkLocalAddress } ?: continue
            val lock = if (wifi) context.applicationContext.getSystemService(WifiManager::class.java)
                ?.createMulticastLock("Radio:ontvangers") else null
            try {
                lock?.acquire()
                return discover(network, local, found)
            } finally {
                if (lock?.isHeld == true) lock.release()
            }
        }
        return issue
    }

    private fun discover(network: Network, local: Inet4Address, found: (RoomTarget) -> Unit): Int {
        val renderers = FutureTask {
            RoomUpnp.discover(local) { found(RoomTarget.Renderer(local, it)) }
        }
        thread(name = "Radio · luidsprekers", isDaemon = true) { renderers.run() }
        val cast = CastSearch(network, local, found)
        try {
            val manager = context.getSystemService(NsdManager::class.java)
            val castIssue = try {
                if (manager == null) R.string.room_cast_failed
                else if (Build.VERSION.SDK_INT >= 37) cast.browse(manager)
                else cast.legacy(manager)
            } catch (_: SecurityException) {
                R.string.room_permission
            } catch (_: RuntimeException) {
                R.string.room_cast_failed
            }
            val upnpIssue = try {
                renderers.get(7, TimeUnit.SECONDS)
            } catch (_: java.util.concurrent.TimeoutException) {
                R.string.room_upnp_failed
            } catch (e: java.util.concurrent.ExecutionException) {
                if (e.cause is SecurityException) R.string.room_permission else R.string.room_upnp_failed
            }
            return when {
                castIssue == R.string.room_permission || upnpIssue == R.string.room_permission -> R.string.room_permission
                castIssue != 0 && upnpIssue != 0 -> R.string.room_search_failed
                else -> if (castIssue != 0) castIssue else upnpIssue
            }
        } finally { renderers.cancel(true) }
    }
}

@SuppressLint("MissingPermission") // The activity requests ACCESS_LOCAL_NETWORK and RoomOutput checks it again.
private class CastSearch(
    private val network: Network, private val local: Inet4Address, private val found: (RoomTarget) -> Unit,
) {
    @Volatile private var issue = 0
    @Volatile private var accepted = false
    // A receiver may first report IPv6 only, then send another update with IPv4.
    private fun result() = if (accepted && issue == R.string.room_unreachable) 0 else issue

    private fun failed(code: Int) {
        issue = if (Build.VERSION.SDK_INT >= 37 && code == NsdManager.FAILURE_PERMISSION_DENIED)
            R.string.room_permission else R.string.room_cast_failed
    }

    @Suppress("DEPRECATION")
    private fun accept(record: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= 33 && record.network != null && record.network != network) return
        val addresses = if (Build.VERSION.SDK_INT >= 34) record.hostAddresses else listOfNotNull(record.host)
        val remote = addresses.filterIsInstance<Inet4Address>()
            .firstOrNull { it != local && (it.isSiteLocalAddress || it.isLinkLocalAddress) }
        if (remote == null || record.port !in 1..65535) {
            issue = R.string.room_unreachable
            return
        }
        val name = record.attributes["fn"]?.toString(Charsets.UTF_8)?.trim()
            .orEmpty().ifEmpty { record.serviceName.orEmpty() }.filterNot(Char::isISOControl).take(100)
        if (name.isBlank()) return
        val id = record.attributes["id"]?.toString(Charsets.US_ASCII)
            ?.takeIf { it.matches(Regex("[a-zA-Z0-9-]{8,80}")) } ?: "${remote.hostAddress}:${record.port}"
        accepted = true
        found(RoomTarget.Cast(local, remote, name, record.port, id))
    }

    // Android 17 can browse *resolved* services, including subsequent address
    // updates. One slow TV no longer holds the entire queue of speakers.
    @RequiresApi(37)
    fun browse(nsd: NsdManager): Int {
        val done = CountDownLatch(1)
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                failed(errorCode)
                done.countDown()
            }
            override fun onServiceInfoCallbackUnregistered() = done.countDown()
            override fun onServiceUpdated(info: NsdServiceInfo) = accept(info)
            @Deprecated("Use the service-specific callback")
            override fun onServiceLost() = Unit
        }
        val request = DiscoveryRequest.Builder(CAST_SERVICE).setNetwork(network).build()
        nsd.registerServiceInfoCallback(request, direct, callback)
        try { done.await(8, TimeUnit.SECONDS) }
        finally { runCatching { nsd.unregisterServiceInfoCallback(callback) } }
        return result()
    }

    @RequiresApi(34)
    private fun follow(nsd: NsdManager, service: NsdServiceInfo): AutoCloseable {
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = failed(errorCode)
            override fun onServiceInfoCallbackUnregistered() = Unit
            override fun onServiceUpdated(info: NsdServiceInfo) = accept(info)
            @Deprecated("Use the service-specific callback")
            override fun onServiceLost() = Unit
        }
        nsd.registerServiceInfoCallback(service, direct, callback)
        return AutoCloseable { nsd.unregisterServiceInfoCallback(callback) }
    }

    @Suppress("DEPRECATION")
    fun legacy(nsd: NsdManager): Int {
        val queue = LinkedBlockingQueue<NsdServiceInfo>(48)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = failed(error)
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onServiceLost(info: NsdServiceInfo) { queue.remove(info) }
            override fun onServiceFound(info: NsdServiceInfo) { queue.offer(info) }
        }
        val seen = mutableSetOf<String>()
        val callbacks = mutableListOf<AutoCloseable>()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        if (Build.VERSION.SDK_INT >= 33)
            nsd.discoverServices(CAST_SERVICE, NsdManager.PROTOCOL_DNS_SD, network, direct, listener)
        else nsd.discoverServices(CAST_SERVICE, NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            while (System.nanoTime() < deadline && seen.size < 48) {
                val service = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) ?: break
                if (!seen.add(service.serviceName)) continue
                if (Build.VERSION.SDK_INT >= 34) {
                    callbacks += follow(nsd, service)
                } else {
                    // Android 9–13 only accept one pending resolution per app.
                    val done = CountDownLatch(1)
                    nsd.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                            failed(error)
                            done.countDown()
                        }
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            accept(info)
                            done.countDown()
                        }
                    })
                    if (!done.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS))
                        issue = R.string.room_unreachable
                }
            }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
            callbacks.forEach { runCatching { it.close() } }
        }
        return result()
    }
}
