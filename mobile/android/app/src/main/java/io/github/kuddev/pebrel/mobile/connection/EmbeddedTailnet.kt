package io.github.kuddev.pebrel.mobile.connection

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import tailnet.Node
import tailnet.Platform
import tailnet.Tailnet
import java.io.File
import java.io.IOException
import java.net.NetworkInterface

internal data class TailnetState(val enabled: Boolean = false, val phase: String = "stopped", val loginUrl: String = "")

/** Dialers wait for the node replacement instead of racing its startup. */
internal suspend fun awaitTailnetReady(state: StateFlow<TailnetState>, timeoutMs: Long = 20_000) {
    val ready = withTimeoutOrNull(timeoutMs) {
        state.first { !it.enabled || it.phase in setOf("running", "login", "error") }
    }
    if (ready == null || (ready.enabled && ready.phase != "running"))
        throw IOException("Embedded Tailscale is not ready")
}

/** One app-private node shared by pairing, desktop WebSocket and Pi HTTPS. No VpnService. */
internal class EmbeddedTailnet(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("embedded-tailnet", Context.MODE_PRIVATE)
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycle = Mutex()
    private val current = MutableStateFlow(TailnetState(preferences.getBoolean("enabled", false)))
    @Volatile private var requestedEnabled = current.value.enabled
    val state = current.asStateFlow()
    @Volatile private var node: Node? = null
    @Volatile private var network: Network? = null
    private var observing = false
    private var monitor: Job? = null
    private var networkUpdate: Job? = null
    private val platform = object : Platform {
        override fun interfaces(): String {
            val rows = JSONArray()
            val names = network?.let(connectivity::getLinkProperties)?.interfaceName
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "[]"
            for (entry in interfaces) {
                if (!entry.isUp || (names != null && entry.name != names && !entry.isLoopback)) continue
                val addresses = JSONArray()
                entry.interfaceAddresses.forEach { addresses.put("${it.address.hostAddress?.substringBefore('%')}/${it.networkPrefixLength}") }
                rows.put(JSONObject().put("Name", entry.name).put("Index", entry.index)
                    .put("MTU", entry.mtu.coerceAtLeast(1280)).put("Loopback", entry.isLoopback).put("Addresses", addresses))
            }
            return rows.toString()
        }
        override fun bind(fd: Long) {
            val selected = network ?: throw IOException("No underlying network")
            // A VPN without allowBypass forbids physical-network binding. Let Android
            // route these sockets through that VPN instead of forcing a forbidden exit.
            if (connectivity.getNetworkCapabilities(selected)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return
            ParcelFileDescriptor.fromFd(fd.toInt()).use { selected.bindSocket(it.fileDescriptor) }
        }
    }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = scheduleNetworkUpdate()
        override fun onLost(network: Network) = scheduleNetworkUpdate()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = scheduleNetworkUpdate()
    }

    init { if (current.value.enabled) setEnabled(true) }

    fun setEnabled(enabled: Boolean) {
        requestedEnabled = enabled
        preferences.edit().putBoolean("enabled", enabled).apply()
        current.value = TailnetState(enabled, if (enabled) "starting" else "stopped")
        scope.launch { lifecycle.withLock {
            if (requestedEnabled) {
                if (!observing) {
                    connectivity.registerDefaultNetworkCallback(callback)
                    observing = true
                }
                restart()
            } else {
                monitor?.cancel(); monitor = null
                node?.stop(); node = null
                if (observing) connectivity.unregisterNetworkCallback(callback)
                observing = false; network = null
            }
        } }
    }

    private fun selectNetwork(): Network? = connectivity.activeNetwork?.takeIf { n ->
        connectivity.getNetworkCapabilities(n)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    @Synchronized private fun scheduleNetworkUpdate() {
        if (requestedEnabled && network != selectNetwork()) current.value = TailnetState(true, "network")
        networkUpdate?.cancel()
        networkUpdate = scope.launch {
            delay(750)
            lifecycle.withLock {
                if (requestedEnabled && network != selectNetwork()) restart()
            }
        }
    }

    private fun restart() {
        monitor?.cancel(); monitor = null
        node?.stop(); node = null
        if (!requestedEnabled) return
        network = selectNetwork()
        android.util.Log.i("PebrelTailnet", "Carrier changed: " + when {
            network == null -> "none"
            connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "vpn"
            else -> "physical"
        })
        if (network == null) { current.value = TailnetState(true, "network"); return }
        current.value = TailnetState(true, "starting")
        try {
            val next = Tailnet.newNode(File(app.noBackupFilesDir, "tailnet").absolutePath, platform)
            if (!requestedEnabled) { next.stop(); return }
            node = next
            monitor = scope.launch {
                while (isActive && node === next && requestedEnabled) {
                    val status = runCatching { JSONObject(next.status()) }.getOrNull()
                    if (node === next && requestedEnabled && network == selectNetwork()) current.value = TailnetState(true,
                        status?.optString("state", "error") ?: "error", status?.optString("loginUrl").orEmpty())
                    delay(if (status?.optString("state") == "running") 30_000 else 2000)
                }
            }
        } catch (_: Exception) { if (requestedEnabled) current.value = TailnetState(true, "error") }
    }

    fun forward(host: String, port: Int): Int {
        if (!current.value.enabled || current.value.phase != "running") throw IOException("Embedded Tailscale is not connected")
        return node?.forward(host, port.toLong())?.toInt() ?: throw IOException("Embedded Tailscale stopped")
    }
}
