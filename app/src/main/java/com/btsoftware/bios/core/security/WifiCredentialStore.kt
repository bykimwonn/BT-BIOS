package com.btsoftware.bios.core.security

import android.content.Context
import android.util.Base64
import java.security.SecureRandom

/**
 * Optional encrypted store for a credential the user explicitly enters for a
 * network they own. It is write-only from the UI/logs and is used only for an
 * explicit ACTION_WIFI_ADD_NETWORKS request. It never performs password trials.
 */
class WifiCredentialStore(
    private val context: Context,
    private val keystore: KeystoreBox = KeystoreBox(),
    private val random: SecureRandom = SecureRandom(),
) {
    private val prefs get() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(ssid: String, passphrase: String): Result<Unit> = runCatching {
        require(ssid.isNotBlank() && ssid.length <= 64) { "Invalid SSID" }
        require(passphrase.length in 8..63) { "WPA2 passphrase must contain 8–63 characters" }
        val encrypted = keystore.encrypt(passphrase.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(key(ssid), encrypted).apply()
        passphrase.toCharArray().fill('\u0000')
    }

    /** Internal explicit-use read; never call this from a retry loop. */
    fun consumeForExplicitUse(ssid: String): String? {
        val encrypted = prefs.getString(key(ssid), null) ?: return null
        return runCatching { keystore.decrypt(encrypted).toString(Charsets.UTF_8) }.getOrNull()
    }

    fun hasCredential(ssid: String): Boolean = prefs.contains(key(ssid))

    fun delete(ssid: String) {
        prefs.edit().remove(key(ssid)).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun key(ssid: String): String = "wifi_" + RawSensorEventHash.sha256(ssid)

    companion object {
        const val PREFS_NAME = "btbios_wifi_credentials"
        const val MAX_PROFILES = 8
    }
}

private object RawSensorEventHash {
    fun sha256(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
