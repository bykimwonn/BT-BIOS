package com.btsoftware.bios.core.security

import android.content.Context
import android.content.SharedPreferences
import java.security.SecureRandom
import java.util.Arrays

/**
 * Owns the SQLCipher database passphrase. The passphrase is random 32 bytes;
 * only its Keystore-encrypted form is stored, in a preferences file that is
 * excluded from Android backup.
 */
class DatabaseKeyManager(
    private val context: Context,
    private val keystore: KeystoreBox = KeystoreBox(),
    private val random: SecureRandom = SecureRandom(),
) {
    private val prefs: SharedPreferences
        get() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Returns the passphrase, generating and storing it on first use. */
    fun passphrase(): ByteArray {
        val stored = prefs.getString(KEY_BLOB, null)
        if (stored != null) {
            return keystore.decrypt(stored)
        }
        val pass = ByteArray(32).also { random.nextBytes(it) }
        try {
            val blob = keystore.encrypt(pass)
            prefs.edit().putString(KEY_BLOB, blob).apply()
            return pass
        } catch (error: Throwable) {
            Arrays.fill(pass, 0.toByte())
            throw error
        }
    }

    fun hasStoredPassphrase(): Boolean = prefs.getString(KEY_BLOB, null) != null

    fun clearForWipe() {
        prefs.edit().remove(KEY_BLOB).apply()
    }

    companion object {
        const val PREFS_NAME = "btbios_secure"
        const val KEY_BLOB = "db_passphrase_blob"
    }
}
