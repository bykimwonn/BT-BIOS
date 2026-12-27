package com.btsoftware.bios.core.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import androidx.core.content.ContextCompat
import com.btsoftware.bios.core.shizuku.ShizukuSavedNetworkBridge

/**
 * Local network awareness/recommendation. It does not claim that a normal app
 * can silently switch Wi-Fi or read/replay another app's saved password.
 */
class NetworkManager(private val context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifi = context.getSystemService(WifiManager::class.java)
    private val privileged = ShizukuSavedNetworkBridge()

    data class Snapshot(
        val current: NetworkSample?,
        val candidates: List<NetworkSample>,
        val recommendation: NetworkRecommendation,
        val shizukuAvailable: Boolean,
    )

    fun snapshot(): Snapshot {
        val samples = readSamples()
        val current = samples.firstOrNull { it.id == activeNetworkId() }
        return Snapshot(
            current = current,
            candidates = samples,
            recommendation = NetworkScoring.recommend(current, samples),
            shizukuAvailable = privileged.isAvailable(),
        )
    }

    fun readSamples(): List<NetworkSample> {
        val networks = connectivity.allNetworks
        val result = networks.mapNotNull { network -> sampleFor(network) }.toMutableList()
        activeNetwork()?.let { active ->
            val sample = sampleFor(active)
            if (sample != null && result.none { it.id == sample.id }) result.add(sample)
        }
        return result.distinctBy { it.id }
    }

    private fun sampleFor(network: Network): NetworkSample? {
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return null
        val transport = when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
            else -> "OTHER"
        }
        val wifiInfo = capabilities.transportInfo as? android.net.wifi.WifiInfo
        val ssid = wifiInfo?.ssid?.trim()?.removeSurrounding("\"")?.takeIf {
            it.isNotBlank() && !it.equals("<unknown ssid>", true)
        }
        return NetworkSample(
            id = network.networkHandle.toString(),
            ssid = ssid,
            transport = transport,
            signalRssi = wifiInfo?.rssi,
            internet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
        )
    }

    private fun activeNetwork(): Network? = if (Build.VERSION.SDK_INT >= 23) connectivity.activeNetwork else null
    private fun activeNetworkId(): String? = activeNetwork()?.networkHandle?.toString()

    /** Binds this app's sockets to a validated network; does not change system Wi-Fi. */
    fun bindBest(): Boolean {
        val best = NetworkScoring.rank(readSamples().filter { it.internet && it.validated }).firstOrNull() ?: return false
        val network = connectivity.allNetworks.firstOrNull { it.networkHandle.toString() == best.sample.id } ?: return false
        return connectivity.bindProcessToNetwork(network)
    }

    fun unbind() {
        connectivity.bindProcessToNetwork(null)
    }

    /** Registers a user-approved suggestion; the OS, not this app, chooses. */
    fun suggestNetwork(ssid: String, passphrase: String? = null): Int {
        require(Build.VERSION.SDK_INT >= 29) { "Wi-Fi suggestions require Android 10+" }
        require(ssid.isNotBlank() && ssid.length <= 64) { "Invalid SSID" }
        val builder = WifiNetworkSuggestion.Builder().setSsid(ssid)
        if (!passphrase.isNullOrEmpty()) builder.setWpa2Passphrase(passphrase)
        val status = wifi.addNetworkSuggestions(listOf(builder.build()))
        return status
    }

    /** Optional privileged saved-network reconnect by id; no password is used. */
    fun reconnectSaved(netId: Int): NetworkOperationResult = privileged.connectSavedNetwork(netId)

    fun shizukuAvailable(): Boolean = privileged.isAvailable()

    fun canReadScanResults(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

    fun lastScanResults(): List<android.net.wifi.ScanResult> =
        if (canReadScanResults()) runCatching { wifi.scanResults }.getOrDefault(emptyList()) else emptyList()

    companion object {
        const val WIFI_SUGGESTION_SUCCESS = WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS
    }
}

sealed interface NetworkOperationResult {
    data class Success(val message: String) : NetworkOperationResult
    data class Unsupported(val message: String) : NetworkOperationResult
    data class Failed(val message: String) : NetworkOperationResult
}
