package com.btsoftware.bios.core.security

import android.content.Context
import android.util.Base64
import java.security.SecureRandom

/**
 * Localhost API bearer token. 32 random bytes, base64url, stored encrypted.
 * Rotation invalidates previous tokens.
 */
class ApiTokenManager(
    private val context: Context,
    private val keystore: KeystoreBox = KeystoreBox(),
    private val random: SecureRandom = SecureRandom(),
) {
    private val prefs get() = context.getSharedPreferences(DatabaseKeyManager.PREFS_NAME, Context.MODE_PRIVATE)

    /** Returns the decrypted token, or null when no token has been created. */
    fun currentToken(): String? {
        val encrypted = prefs.getString(KEY_TOKEN, null) ?: return null
        return runCatching { keystore.decrypt(encrypted).toString(Charsets.UTF_8) }.getOrNull()
    }

    fun ensureToken(): String = currentToken() ?: rotateToken()

    fun rotateToken(): String {
        val bytes = ByteArray(32).also { random.nextBytes(it) }
        val token = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val encrypted = keystore.encrypt(token.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(KEY_TOKEN, encrypted).apply()
        return token
    }

    /** Constant-time comparison; never logs either token. */
    fun matches(provided: String?): Boolean {
        val expected = currentToken() ?: return false
        if (provided == null) return false
        return MessageDigestUtils.constantTimeEquals(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    fun delete() {
        prefs.edit().remove(KEY_TOKEN).apply()
    }

    companion object {
        const val KEY_TOKEN = "api_token_blob"
    }
}

object MessageDigestUtils {
    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var result = 0
        for (i in a.indices) result = result or (a[i].toInt() xor b[i].toInt())
        return result == 0
    }
}
