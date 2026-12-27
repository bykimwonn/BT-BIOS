package com.btsoftware.bios.core.event

import java.security.MessageDigest
import java.util.UUID

/** Where an event came from. */
enum class SourceType {
    NOTIFICATION, CALL, USAGE, API, BT_BROADCAST, MANUAL, SYSTEM
}

/** Terminal ingest outcome. Every event ends in exactly one of these. */
enum class Outcome { ACCEPTED, DUPLICATE, REJECTED, DEFERRED }

/**
 * Normalised, immutable sensor event. Raw notification text is kept only for
 * the short retention window and is never exported by the ecosystem API.
 */
data class RawSensorEvent(
    val eventId: String = UUID.randomUUID().toString(),
    val idempotencyKey: String,
    val sourceType: SourceType,
    val sourcePackage: String? = null,
    val senderKey: String? = null,
    val senderDisplay: String? = null,
    val title: String? = null,
    val body: String? = null,
    val eventTimeUtcMillis: Long = System.currentTimeMillis(),
    val ingestTimeUtcMillis: Long = System.currentTimeMillis(),
    val truncated: Boolean = false,
    val rawExtras: Map<String, String> = emptyMap(),
) {
    val payloadHash: String by lazy {
        sha256Hex(
            listOf(
                sourceType.name,
                sourcePackage.orEmpty(),
                senderKey ?: senderDisplay.orEmpty(),
                title.orEmpty(),
                body.orEmpty(),
            ).joinToString("|")
        )
    }

    /** Bound input before it reaches a regex, database, or AI prompt. */
    fun bounded(maxBodyChars: Int = 4_096, maxExtras: Int = 32): RawSensorEvent {
        val boundedBody = body?.take(maxBodyChars)
        val boundedExtras = rawExtras.entries
            .filter { (key, value) -> key.length <= 128 && value.length <= 2_048 }
            .take(maxExtras)
            .associate { it.key to it.value }
        return copy(
            body = boundedBody,
            truncated = truncated || (body?.length ?: 0) > maxBodyChars || rawExtras.size > maxExtras,
            rawExtras = boundedExtras,
        )
    }

    companion object {
        fun sha256Hex(value: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
