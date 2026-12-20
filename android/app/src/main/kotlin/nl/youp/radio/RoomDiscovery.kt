package nl.youp.radio

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.io.IOException
import java.net.Inet4Address
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Only on an explicit search. Use the same Wi-Fi/Ethernet interface for
 * discovery, the control socket and the temporary audio endpoint. */
internal sealed class RoomTarget(
    val local: Inet4Address, val address: Inet4Address, val name: String, val kind: String,
) {
    class Cast(local: Inet4Address, address: Inet4Address, name: String, val port: Int, val id: String) :
        RoomTarget(local, address, name, "Google Cast")

    class Renderer(local: Inet4Address, val device: RoomUpnp.Device) :
        RoomTarget(local, device.address, device.name, device.kind)
}

internal class RoomDiscovery(private val context: Context) {
    /** Runs off the main thread. The Android discovery callbacks run on a system handler. */
    fun search(): List<RoomTarget> {
        val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
        val network = manager.activeNetwork
        val link = network?.let(manager::getLinkProperties)
        val capabilities = network?.let(manager::getNetworkCapabilities)
        val local = link?.linkAddresses?.map { it.address }?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { it.isSiteLocalAddress || it.isLinkLocalAddress }
        if (local == null || capabilities == null || !(capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
            throw IOException("Verbind je telefoon met hetzelfde wifi-netwerk als je tv of luidspreker.")
        }
        val receivers = FutureTask { RoomUpnp.discover(local).map { RoomTarget.Renderer(local, it) } }
        thread(name = "Radio · luidsprekers", isDaemon = true) { receivers.run() }
        val cast = try { castDevices(local) } catch (_: RuntimeException) { emptyList() }
        val renderers = try { receivers.get(4, TimeUnit.SECONDS) }
            catch (_: ExecutionException) { emptyList() }
            catch (_: java.util.concurrent.TimeoutException) { emptyList() }
            finally { receivers.cancel(true) }
        return (cast + renderers).distinctBy { it.address to it.kind }.sortedBy { it.name.lowercase() }
    }

    // Serial resolution also supports Android 9–13, which allow just one
    // pending NSD resolution. Stop the multicast query as soon as the list closes.
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun castDevices(local: Inet4Address): List<RoomTarget.Cast> {
        val nsd = checkNotNull(context.getSystemService(NsdManager::class.java))
        val found = LinkedBlockingQueue<NsdServiceInfo>(48)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onServiceLost(info: NsdServiceInfo) { found.remove(info) }
            override fun onServiceFound(info: NsdServiceInfo) { found.offer(info) }
        }
        val devices = mutableListOf<RoomTarget.Cast>()
        val deadline = System.nanoTime() + 4_000_000_000L
        nsd.discoverServices("_googlecast._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            while (System.nanoTime() < deadline) {
                val service = found.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) ?: break
                val done = CountDownLatch(1)
                var resolved: NsdServiceInfo? = null
                val callback = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, error: Int) = done.countDown()
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        resolved = info
                        done.countDown()
                    }
                }
                nsd.resolveService(service, callback)
                if (!done.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                    if (Build.VERSION.SDK_INT >= 34) runCatching { nsd.stopServiceResolution(callback) }
                    break
                }
                val record = resolved ?: continue
                val remote = if (Build.VERSION.SDK_INT >= 34) record.hostAddresses.filterIsInstance<Inet4Address>().firstOrNull()
                    else record.host as? Inet4Address
                if (remote == null || remote == local || (!remote.isSiteLocalAddress && !remote.isLinkLocalAddress)) continue
                if (record.port !in 1..65535) continue
                val name = record.attributes["fn"]?.toString(Charsets.UTF_8)?.trim()
                    .orEmpty().ifEmpty { record.serviceName }.filterNot(Char::isISOControl).take(100)
                if (name.isBlank()) continue
                val id = record.attributes["id"]?.toString(Charsets.US_ASCII)
                    ?.takeIf { it.matches(Regex("[a-zA-Z0-9-]{8,80}")) } ?: remote.hostAddress.orEmpty()
                devices += RoomTarget.Cast(local, remote, name, record.port, id)
            }
        } finally { runCatching { nsd.stopServiceDiscovery(listener) } }
        return devices
    }
}
