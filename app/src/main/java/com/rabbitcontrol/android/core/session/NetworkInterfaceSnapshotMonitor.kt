package com.rabbitcontrol.android.core.session

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.rabbitcontrol.android.core.nativebridge.NativeRuntimeBootstrap
import com.rabbitcontrol.android.session.Core
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin normalization and JSON serialization for Android network interface snapshots,
 * aligned with `rc_client_core::net_iface::parse_raw_interfaces_json`.
 */
internal object NetworkInterfaceSnapshotBuilder {
    data class RawAddressRecord(
        val hostAddress: String,
        val prefixLength: Int?,
        val isIpv6: Boolean,
        val isLoopback: Boolean = false,
        val isLinkLocal: Boolean = false,
        val isMulticast: Boolean = false,
        val isAnyLocal: Boolean = false,
        val isIpv4MappedIpv6: Boolean = false,
    )

    data class RawNetworkRecord(
        val interfaceName: String?,
        val interfaceIndex: Int?,
        val addresses: List<RawAddressRecord>,
        val hasVpnTransport: Boolean,
        val hasPhysicalTransport: Boolean,
    )

    data class NormalizedInterfaceEntry(
        val name: String,
        val index: Int?,
        val ipv4s: List<String>,
        val globalIpv6s: List<String>,
        val kindHint: String?,
    )

    fun classifyKindHint(hasVpnTransport: Boolean, hasPhysicalTransport: Boolean): String? = when {
        hasVpnTransport -> "overlay_vpn"
        hasPhysicalTransport -> "physical"
        else -> null
    }

    fun buildEntries(records: Iterable<RawNetworkRecord>): List<NormalizedInterfaceEntry> {
        class MutableAcc(
            val name: String,
            var index: Int?,
            var kindHint: String?,
            val ipv4s: LinkedHashSet<String> = LinkedHashSet(),
            val globalIpv6s: LinkedHashSet<String> = LinkedHashSet(),
        )

        val merged = LinkedHashMap<String, MutableAcc>()
        for (record in records) {
            val name = record.interfaceName?.trim()
            if (name.isNullOrEmpty() || name == "lo") continue

            val kindHint = classifyKindHint(record.hasVpnTransport, record.hasPhysicalTransport)
            val validIndex = record.interfaceIndex?.takeIf { it > 0 }
            val v4List = ArrayList<String>()
            val v6List = ArrayList<String>()

            for (addr in record.addresses) {
                if (addr.isLoopback || addr.isLinkLocal || addr.isMulticast || addr.isAnyLocal || addr.isIpv4MappedIpv6) {
                    continue
                }
                var host = addr.hostAddress.trim().trimStart('/')
                val zoneIdx = host.indexOf('%')
                if (zoneIdx >= 0) {
                    host = host.substring(0, zoneIdx)
                }
                if (host.isEmpty()) continue
                if (addr.isIpv6) {
                    if (host.startsWith("::ffff:", ignoreCase = true) ||
                        host == "::1" ||
                        host == "::" ||
                        isIpv6LinkLocal(host)
                    ) {
                        continue
                    }
                    v6List.add(host)
                } else {
                    if (host.startsWith("127.") ||
                        host.startsWith("169.254.") ||
                        host == "0.0.0.0"
                    ) {
                        continue
                    }
                    val formatted = if (addr.prefixLength != null && addr.prefixLength in 1..32) {
                        "$host/${addr.prefixLength}"
                    } else {
                        host
                    }
                    v4List.add(formatted)
                }
            }

            if (v4List.isEmpty() && v6List.isEmpty()) continue

            val acc = merged.getOrPut(name) { MutableAcc(name = name, index = validIndex, kindHint = kindHint) }
            if (acc.index == null && validIndex != null) {
                acc.index = validIndex
            }
            if (kindHint == "overlay_vpn" || acc.kindHint == null) {
                acc.kindHint = kindHint
            }
            acc.ipv4s.addAll(v4List)
            acc.globalIpv6s.addAll(v6List)
        }

        return merged.values.mapNotNull { acc ->
            if (acc.ipv4s.isEmpty() && acc.globalIpv6s.isEmpty()) {
                null
            } else {
                NormalizedInterfaceEntry(
                    name = acc.name,
                    index = acc.index,
                    ipv4s = acc.ipv4s.toList(),
                    globalIpv6s = acc.globalIpv6s.toList(),
                    kindHint = acc.kindHint,
                )
            }
        }
    }

    fun toJson(entries: List<NormalizedInterfaceEntry>): String {
        val array = JSONArray()
        for (entry in entries) {
            val obj = JSONObject().put("name", entry.name)
            if (entry.index != null && entry.index > 0) {
                obj.put("index", entry.index)
            }
            if (entry.ipv4s.isNotEmpty()) {
                obj.put("ipv4s", JSONArray(entry.ipv4s))
            }
            if (entry.globalIpv6s.isNotEmpty()) {
                obj.put("globalIpv6s", JSONArray(entry.globalIpv6s))
            }
            if (!entry.kindHint.isNullOrBlank()) {
                obj.put("kindHint", entry.kindHint)
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun isIpv6LinkLocal(host: String): Boolean {
        if (host.length < 4) return false
        val prefix = host.substring(0, 4).lowercase()
        return prefix.startsWith("fe8") ||
            prefix.startsWith("fe9") ||
            prefix.startsWith("fea") ||
            prefix.startsWith("feb")
    }
}

/**
 * Tracks active Android non-loopback network interfaces (Wi-Fi, 5G/Cellular, Ethernet, and VPN)
 * via [ConnectivityManager] and pushes normalized JSON snapshots into the native Rust core.
 */
internal object NetworkInterfaceSnapshotMonitor {
    private data class TrackedNetwork(
        var linkProperties: LinkProperties? = null,
        var capabilities: NetworkCapabilities? = null,
    )

    private val registered = AtomicBoolean(false)
    private val networks = ConcurrentHashMap<Long, TrackedNetwork>()
    private val pushLock = Any()

    @Volatile
    private var connectivityManager: ConnectivityManager? = null

    @Volatile
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var lastPushedSignature: String? = null

    fun start(context: Context) {
        if (!registered.compareAndSet(false, true)) return
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            registered.set(false)
            return
        }
        connectivityManager = cm
        seedInitialNetworks(cm)

        val request = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                updateNetwork(network, cm)
                if (NativeRuntimeBootstrap.isReady) {
                    publishSnapshot(force = false)
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                val entry = networks.computeIfAbsent(network.networkHandle) { TrackedNetwork() }
                entry.linkProperties = linkProperties
                if (entry.capabilities == null) {
                    entry.capabilities = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
                }
                if (NativeRuntimeBootstrap.isReady) {
                    publishSnapshot(force = false)
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val entry = networks.computeIfAbsent(network.networkHandle) { TrackedNetwork() }
                entry.capabilities = networkCapabilities
                if (entry.linkProperties == null) {
                    entry.linkProperties = runCatching { cm.getLinkProperties(network) }.getOrNull()
                }
                if (NativeRuntimeBootstrap.isReady) {
                    publishSnapshot(force = false)
                }
            }

            override fun onLost(network: Network) {
                networks.remove(network.networkHandle)
                if (NativeRuntimeBootstrap.isReady) {
                    publishSnapshot(force = false)
                }
            }
        }
        networkCallback = callback

        runCatching {
            cm.registerNetworkCallback(request, callback)
        }.onFailure { err ->
            networkCallback = null
            registered.set(false)
            Log.w("RC_DIAG", "Failed to register NetworkInterfaceSnapshotMonitor: ${err.message}")
        }
    }

    fun pushSnapshotNow(context: Context, force: Boolean = false) {
        val cm = connectivityManager
            ?: (context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
                ?.also { connectivityManager = it }
        if (cm != null && networks.isEmpty()) {
            seedInitialNetworks(cm)
        }
        publishSnapshot(force = force)
    }

    fun stop() {
        val cm = connectivityManager
        val cb = networkCallback
        networkCallback = null
        registered.set(false)
        networks.clear()
        if (cm != null && cb != null) {
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
        synchronized(pushLock) {
            lastPushedSignature = null
            runCatching { Core.clearNetworkInterfaces() }
        }
    }

    @Suppress("DEPRECATION")
    private fun seedInitialNetworks(cm: ConnectivityManager) {
        val seed = LinkedHashSet<Network>()
        runCatching { cm.allNetworks }.getOrNull()?.forEach { seed.add(it) }
        runCatching { cm.activeNetwork }.getOrNull()?.let { seed.add(it) }
        for (network in seed) {
            updateNetwork(network, cm)
        }
    }

    private fun updateNetwork(network: Network, cm: ConnectivityManager) {
        val lp = runCatching { cm.getLinkProperties(network) }.getOrNull()
        val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
        networks[network.networkHandle] = TrackedNetwork(linkProperties = lp, capabilities = caps)
    }

    private fun publishSnapshot(force: Boolean) {
        val entries = buildCurrentEntries()
        synchronized(pushLock) {
            if (entries.isEmpty()) {
                if (!force && lastPushedSignature == "") return
                try {
                    Core.clearNetworkInterfaces()
                    lastPushedSignature = ""
                    Log.i("RC_DIAG", "NetworkInterfaceSnapshot cleared (0 active interfaces)")
                } catch (_: UnsatisfiedLinkError) {
                    Log.w("RC_DIAG", "Core.clearNetworkInterfaces missing in loaded .so")
                } catch (err: Throwable) {
                    Log.w("RC_DIAG", "Core.clearNetworkInterfaces failed: ${err.message}")
                }
                return
            }

            val json = NetworkInterfaceSnapshotBuilder.toJson(entries)
            if (!force && json == lastPushedSignature) return
            try {
                val ok = Core.setNetworkInterfacesJson(json)
                if (ok) {
                    lastPushedSignature = json
                }
                val summary = entries.joinToString(", ") { e ->
                    "${e.name}(${e.kindHint ?: "unknown"}:v4=${e.ipv4s.size},v6=${e.globalIpv6s.size})"
                }
                Log.i("RC_DIAG", "NetworkInterfaceSnapshot pushed count=${entries.size} ok=$ok [$summary]")
            } catch (_: UnsatisfiedLinkError) {
                Log.w("RC_DIAG", "Core.setNetworkInterfacesJson missing in loaded .so")
            } catch (err: Throwable) {
                Log.w("RC_DIAG", "Core.setNetworkInterfacesJson failed: ${err.message}")
            }
        }
    }

    private fun buildCurrentEntries(): List<NetworkInterfaceSnapshotBuilder.NormalizedInterfaceEntry> {
        val records = ArrayList<NetworkInterfaceSnapshotBuilder.RawNetworkRecord>(networks.size)
        for (tracked in networks.values) {
            val lp = tracked.linkProperties ?: continue
            val name = lp.interfaceName?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val index = runCatching { NetworkInterface.getByName(name)?.index }.getOrNull()
            val caps = tracked.capabilities
            val hasVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            val hasPhysical = caps != null && (
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                )
            val addrs = lp.linkAddresses.mapNotNull { linkAddr ->
                val inet: InetAddress = linkAddr.address ?: return@mapNotNull null
                val host = inet.hostAddress ?: return@mapNotNull null
                NetworkInterfaceSnapshotBuilder.RawAddressRecord(
                    hostAddress = host,
                    prefixLength = linkAddr.prefixLength,
                    isIpv6 = inet is Inet6Address,
                    isLoopback = inet.isLoopbackAddress,
                    isLinkLocal = inet.isLinkLocalAddress,
                    isMulticast = inet.isMulticastAddress,
                    isAnyLocal = inet.isAnyLocalAddress,
                    isIpv4MappedIpv6 = inet is Inet6Address && isIpv4Mapped(inet),
                )
            }
            if (addrs.isNotEmpty()) {
                records.add(
                    NetworkInterfaceSnapshotBuilder.RawNetworkRecord(
                        interfaceName = name,
                        interfaceIndex = index,
                        addresses = addrs,
                        hasVpnTransport = hasVpn,
                        hasPhysicalTransport = hasPhysical,
                    ),
                )
            }
        }
        return NetworkInterfaceSnapshotBuilder.buildEntries(records)
    }

    private fun isIpv4Mapped(addr: Inet6Address): Boolean {
        val raw = addr.address
        if (raw.size != 16) return false
        for (i in 0 until 10) {
            if (raw[i].toInt() != 0) return false
        }
        return raw[10] == 0xFF.toByte() && raw[11] == 0xFF.toByte()
    }
}
