package com.rabbitcontrol.android.core.session

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import com.rabbitcontrol.android.core.nativebridge.NativeRuntimeBootstrap
import com.rabbitcontrol.android.session.Core
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.Executor

/** Bridges Android's system mDNS daemon into the native multi-source LAN peer table. */
internal object NsdLanDiscovery {
    private const val TAG = "RC_NSD"
    private const val SERVICE_TYPE = "_rabbitcontrol._udp."
    private const val RESTART_DEBOUNCE_MS = 300L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val executor = Executor { command -> command.run() }
    private val lock = Any()

    private var appContext: Context? = null
    private var nsdManager: NsdManager? = null
    private var connectivityManager: ConnectivityManager? = null
    private var activeNetwork: Network? = null
    private var networkHandle: Long? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var restartJob: Job? = null
    private var generation = 0
    private var discovering = false
    private var foreground = true
    private var sessionActive = false
    private var hostActive = false

    private val peers = LinkedHashMap<ULong, LanPeer>()
    private val serviceInstanceIds = HashMap<String, ULong>()
    private val serviceCallbacks = HashMap<String, Any>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun start(context: Context) {
        synchronized(lock) {
            if (appContext != null) return
            val app = context.applicationContext
            appContext = app
            nsdManager = app.getSystemService(Context.NSD_SERVICE) as? NsdManager
            connectivityManager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            activeNetwork = connectivityManager?.activeNetwork
        }
        onNetworkChanged(context, "startup")
    }

    fun onRuntimeReady(context: Context) {
        start(context)
        synchronized(lock) { injectCachedPeersLocked() }
        onNetworkChanged(context, "runtime_ready")
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        synchronized(lock) { foreground = inForeground }
        val context = appContext ?: return
        if (foreground || sessionActive || hostActive) {
            onNetworkChanged(context, "foreground_changed")
        } else {
            stopDiscovery("app_background")
        }
    }

    fun setSessionActive(active: Boolean) = onBackgroundActivityChanged(sessionActive = active)

    fun setHostActive(active: Boolean) = onBackgroundActivityChanged(hostActive = active)

    private fun onBackgroundActivityChanged(sessionActive: Boolean = this.sessionActive, hostActive: Boolean = this.hostActive) {
        synchronized(lock) {
            this.sessionActive = sessionActive
            this.hostActive = hostActive
        }
        val context = appContext ?: return
        if (foreground || this.sessionActive || this.hostActive) {
            onNetworkChanged(context, "background_activity_changed")
        } else {
            stopDiscovery("background_activity_stopped")
        }
    }

    fun onNetworkChanged(context: Context, reason: String, network: Network? = null) {
        start(context)
        synchronized(lock) {
            activeNetwork = network ?: connectivityManager?.activeNetwork
            restartJob?.cancel()
            restartJob = scope.launch {
                delay(RESTART_DEBOUNCE_MS)
                refreshDiscovery(reason)
            }
        }
    }

    fun onNetworkLost(context: Context) {
        synchronized(lock) {
            activeNetwork = null
            restartJob?.cancel()
        }
        stopDiscovery("network_lost")
    }

    private fun refreshDiscovery(reason: String) {
        synchronized(lock) {
            val context = appContext ?: return
            val network = activeNetwork ?: connectivityManager?.activeNetwork
            if (!foreground && !sessionActive && !hostActive || !isLanNetwork(network)) {
                stopDiscoveryLocked("no_lan_route:$reason")
                return
            }
            val handle = network!!.networkHandle
            if (discovering && networkHandle == handle) return
            startDiscoveryLocked(context, handle, reason)
        }
    }

    private fun isLanNetwork(network: Network?): Boolean {
        if (network == null) return false
        val cm = connectivityManager ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull() ?: return false
        return !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    }

    private fun startDiscoveryLocked(context: Context, handle: Long, reason: String) {
        val nsd = nsdManager ?: return
        stopDiscoveryLocked("restart:$reason")
        val callbackGeneration = ++generation
        networkHandle = handle
        discovering = true
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                synchronized(lock) {
                    if (callbackGeneration != generation) return
                    discovering = false
                    discoveryListener = null
                }
                Log.w(TAG, "Discovery start failed: $errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Discovery stop failed: $errorCode")
            }

            override fun onDiscoveryStarted(serviceType: String) {
                Log.i(TAG, "Discovery started (${Build.VERSION.RELEASE}, handle=$handle)")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                synchronized(lock) {
                    if (callbackGeneration != generation || !discovering) return
                    if (!isRabbitService(serviceInfo)) return
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        registerServiceInfoCallbackLocked(serviceInfo, callbackGeneration)
                    } else {
                        if (resolveQueue.none { it.serviceName == serviceInfo.serviceName }) {
                            resolveQueue.addLast(serviceInfo)
                        }
                        pumpResolveQueueLocked(callbackGeneration)
                    }
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                synchronized(lock) { removeServiceLocked(serviceInfo.serviceName) }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit
        }
        discoveryListener = listener
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { err ->
                discovering = false
                discoveryListener = null
                Log.w(TAG, "Could not start mDNS discovery", err)
            }
    }

    private fun stopDiscovery(reason: String) {
        synchronized(lock) { stopDiscoveryLocked(reason) }
    }

    private fun stopDiscoveryLocked(reason: String) {
        generation++
        discovering = false
        networkHandle = null
        discoveryListener?.let { listener ->
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val callbacks = serviceCallbacks.values.filterIsInstance<NsdManager.ServiceInfoCallback>()
            serviceCallbacks.clear()
            callbacks.forEach { callback ->
                runCatching { nsdManager?.unregisterServiceInfoCallback(callback) }
            }
        }
        resolveQueue.clear()
        resolving = false
        removeAllPeersLocked()
        Log.i(TAG, "Discovery stopped ($reason)")
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerServiceInfoCallbackLocked(serviceInfo: NsdServiceInfo, callbackGeneration: Int) {
        if (serviceCallbacks.containsKey(serviceInfo.serviceName)) return
        val serviceName = serviceInfo.serviceName
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceUpdated(info: NsdServiceInfo) {
                synchronized(lock) {
                    if (callbackGeneration == generation && discovering) acceptServiceLocked(info)
                }
            }

            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                synchronized(lock) {
                    serviceCallbacks.remove(serviceName)
                    if (callbackGeneration == generation) {
                        Log.w(TAG, "Service callback registration failed for $serviceName: $errorCode")
                    }
                }
            }

            override fun onServiceInfoCallbackUnregistered() {
                synchronized(lock) { serviceCallbacks.remove(serviceName) }
            }

            override fun onServiceLost() {
                synchronized(lock) {
                    if (callbackGeneration == generation) removeServiceLocked(serviceName)
                    serviceCallbacks.remove(serviceName)
                    runCatching { nsdManager?.unregisterServiceInfoCallback(this) }
                }
            }
        }
        serviceCallbacks[serviceName] = callback
        runCatching {
            nsdManager?.registerServiceInfoCallback(serviceInfo, executor, callback)
        }.onFailure { err ->
            serviceCallbacks.remove(serviceName)
            Log.w(TAG, "Could not register service callback for $serviceName", err)
        }
    }

    private fun pumpResolveQueueLocked(callbackGeneration: Int) {
        if (resolving || !discovering || callbackGeneration != generation) return
        val serviceInfo = resolveQueue.removeFirstOrNull() ?: return
        val nsd = nsdManager ?: return
        resolving = true
        val listener = object : NsdManager.ResolveListener {
            override fun onServiceResolved(resolved: NsdServiceInfo) {
                synchronized(lock) {
                    resolving = false
                    if (callbackGeneration == generation && discovering) acceptServiceLocked(resolved)
                    pumpResolveQueueLocked(callbackGeneration)
                }
            }

            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                synchronized(lock) {
                    resolving = false
                    if (callbackGeneration == generation && discovering) {
                        Log.w(TAG, "Resolve failed for ${info.serviceName}: $errorCode")
                        pumpResolveQueueLocked(callbackGeneration)
                    }
                }
            }
        }
        runCatching { nsd.resolveService(serviceInfo, listener) }
            .onFailure { err ->
                resolving = false
                Log.w(TAG, "Could not resolve ${serviceInfo.serviceName}", err)
                pumpResolveQueueLocked(callbackGeneration)
            }
    }

    private fun acceptServiceLocked(serviceInfo: NsdServiceInfo) {
        if (!isRabbitService(serviceInfo)) return
        val metadata = LanPeerCodec.parseTxt(serviceInfo.attributes) ?: return
        val addresses = serviceAddresses(serviceInfo)
        if (addresses.isEmpty()) return
        val peer = LanPeer(
            instanceId = metadata.instanceId,
            name = metadata.name ?: serviceInfo.serviceName,
            addresses = addresses,
            requiresPassword = metadata.requiresPassword,
            deviceId = metadata.deviceId,
        )
        peers[peer.instanceId] = peer
        serviceInstanceIds[serviceInfo.serviceName] = peer.instanceId
        injectPeerLocked(peer)
        Log.i(TAG, "Discovered ${peer.name} iid=${peer.instanceId} addrs=${peer.addresses.joinToString()}")
    }

    private fun serviceAddresses(serviceInfo: NsdServiceInfo): List<String> {
        val hosts: List<InetAddress> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            serviceInfo.hostAddresses
        } else {
            @Suppress("DEPRECATION")
            listOfNotNull(serviceInfo.host)
        }
        val port = serviceInfo.port
        if (port !in 1..65535) return emptyList()
        return hosts
            .sortedBy { host -> if (host !is Inet6Address) 0 else if (NetworkAddressFormat.isIpv6Ula(host.hostAddress.orEmpty())) 2 else 1 }
            .mapNotNull { host -> formatSocketAddress(host, port) }
            .distinct()
    }

    private fun formatSocketAddress(host: InetAddress, port: Int): String? {
        if (host.isAnyLocalAddress || host.isLoopbackAddress || host.isLinkLocalAddress || host.isMulticastAddress) {
            return null
        }
        val raw = host.hostAddress?.substringBefore('%')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.startsWith("::ffff:", ignoreCase = true)) return null
        if (host is Inet6Address && NetworkAddressFormat.isIpv6LinkLocal(raw)) return null
        return NetworkAddressFormat.authority(raw, port)
    }

    private fun injectCachedPeersLocked() {
        if (!NativeRuntimeBootstrap.isReady) return
        peers.values.forEach(::injectPeerLocked)
    }

    private fun injectPeerLocked(peer: LanPeer) {
        if (!NativeRuntimeBootstrap.isReady) return
        runCatching { Core.upsertExternalLanPeer(LanPeerCodec.toJson(peer)) }
            .onSuccess { accepted ->
                if (!accepted) Log.w(TAG, "Native peer table rejected ${peer.name} iid=${peer.instanceId}")
            }
            .onFailure { err -> Log.w(TAG, "Could not inject peer ${peer.instanceId}", err) }
    }

    private fun removeServiceLocked(serviceName: String) {
        val instanceId = serviceInstanceIds.remove(serviceName) ?: return
        if (serviceInstanceIds.values.any { it == instanceId }) return
        peers.remove(instanceId)
        if (NativeRuntimeBootstrap.isReady) {
            runCatching { Core.removeExternalLanPeer(instanceId.toLong()) }
                .onFailure { err -> Log.w(TAG, "Could not remove peer $instanceId", err) }
        }
        Log.i(TAG, "Removed peer iid=$instanceId")
    }

    private fun removeAllPeersLocked() {
        val removed = peers.keys.toList()
        peers.clear()
        serviceInstanceIds.clear()
        if (NativeRuntimeBootstrap.isReady) {
            removed.forEach { instanceId ->
                runCatching { Core.removeExternalLanPeer(instanceId.toLong()) }
            }
        }
    }

    private fun isRabbitService(serviceInfo: NsdServiceInfo): Boolean =
        serviceInfo.serviceType.trim().trimEnd('.').equals(SERVICE_TYPE.trim().trimEnd('.'), ignoreCase = true)
}
