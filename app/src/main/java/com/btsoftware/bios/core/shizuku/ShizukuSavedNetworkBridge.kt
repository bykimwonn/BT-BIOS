package com.btsoftware.bios.core.shizuku

import android.os.IBinder
import com.btsoftware.bios.core.network.NetworkOperationResult
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper

/**
 * Optional, narrow saved-network reconnect. It invokes only IWifiManager.connect(int)
 * through a Shizuku-wrapped system binder. No shell command, SSID, password, or
 * untrusted text is accepted. Hidden-API/OEM behaviour remains UNVERIFIED.
 */
class ShizukuSavedNetworkBridge {
    fun isAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun connectSavedNetwork(netId: Int): NetworkOperationResult {
        if (!isAvailable()) return NetworkOperationResult.Unsupported(
            "Shizuku is not running. Android will reconnect its own saved networks; no password trial is performed."
        )
        return try {
            val serviceManager = Class.forName("android.os.ServiceManager")
            val getService = serviceManager.getMethod("getService", String::class.java)
            val wifiBinder = getService.invoke(null, "wifi") as? IBinder
                ?: return NetworkOperationResult.Failed("Wi-Fi service binder is unavailable")
            val wrapper = ShizukuBinderWrapper(wifiBinder)
            val stub = Class.forName("android.net.wifi.IWifiManager\$Stub")
            val asInterface = stub.getMethod("asInterface", IBinder::class.java)
            val wifiManager = asInterface.invoke(null, wrapper)
            val connect = wifiManager.javaClass.getMethod("connect", Int::class.javaPrimitiveType)
            val result = connect.invoke(wifiManager, netId) as? Boolean ?: false
            if (result) NetworkOperationResult.Success("Requested saved network $netId; Android must confirm association")
            else NetworkOperationResult.Failed("Saved network id was rejected; verify the id in Android Wi-Fi settings")
        } catch (e: Exception) {
            NetworkOperationResult.Failed("Privileged reconnect is unavailable on this ROM: " + (e.message ?: e.javaClass.simpleName))
        }
    }
}
