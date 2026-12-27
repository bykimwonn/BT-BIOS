package com.btsoftware.bios.core.ingest

import android.content.Context
import androidx.room.withTransaction
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.data.EventEntity
import com.btsoftware.bios.core.data.ProcessingQueueEntity
import com.btsoftware.bios.core.data.RawNotificationEntity
import com.btsoftware.bios.core.event.Outcome
import com.btsoftware.bios.core.event.RawSensorEvent
import com.btsoftware.bios.core.event.SourceType
import org.json.JSONObject
import java.util.UUID

/** Serialised, durable event ingest with database-enforced idempotency. */
class IngestController(
    @Suppress("UNUSED_PARAMETER") private val context: Context,
    private val db: AppDatabase,
) {
    sealed interface Result {
        data class Accepted(val eventId: String) : Result
        data class Duplicate(val eventId: String) : Result
        data class Rejected(val reason: String) : Result
    }

    suspend fun submit(input: RawSensorEvent): Result {
        val event = input.bounded()
        val now = System.currentTimeMillis()
        val rejection = validate(event)
        return try {
            db.withTransaction {
                db.eventDao().insert(
                    event.toEntity(now, if (rejection == null) Outcome.ACCEPTED else Outcome.REJECTED, rejection)
                )
                if (rejection != null) return@withTransaction Result.Rejected(rejection)

                val queued = db.processingQueueDao().enqueue(
                    ProcessingQueueEntity(
                        dedupeKey = event.idempotencyKey,
                        eventId = event.eventId,
                        state = "PENDING",
                        availableAtUtcMillis = now,
                        lastErrorCode = null,
                        createdAtUtcMillis = now,
                        updatedAtUtcMillis = now,
                    )
                )
                if (queued < 0) return@withTransaction Result.Duplicate(event.eventId)
                // Keep a payload record for every accepted event, even when
                // empty. Recovery can then distinguish an empty event from a
                // missing/purged payload instead of retrying forever.
                val extras = event.rawExtras.toMutableMap()
                event.body?.let { extras["body"] = it }
                db.rawNotificationDao().insert(
                    RawNotificationEntity(
                        eventId = event.eventId,
                        extrasJson = JSONObject(extras).toString(),
                        receivedAtUtcMillis = now,
                    )
                )
                Result.Accepted(event.eventId)
            }
        } catch (e: Exception) {
            // A constraint violation rolls back the transaction. Check the
            // durable key before reporting a duplicate; other errors remain visible.
            val existing = runCatching { db.eventDao().byIdempotencyKey(event.idempotencyKey) }.getOrNull()
            if (existing != null || isConstraint(e)) Result.Duplicate(event.eventId)
            else Result.Rejected(e.javaClass.simpleName + ": " + (e.message ?: "ingest failed"))
        }
    }

    private fun validate(event: RawSensorEvent): String? = when {
        event.idempotencyKey.isBlank() -> "Missing idempotency key"
        event.idempotencyKey.length > 512 -> "Idempotency key too long"
        (event.sourcePackage?.length ?: 0) > 512 -> "Source package too long"
        (event.senderKey?.length ?: 0) > 512 -> "Sender key too long"
        else -> null
    }

    private fun isConstraint(error: Exception): Boolean {
        val text = (error.javaClass.name + " " + error.message).lowercase()
        return "constraint" in text || "unique" in text || "sqlite" in text && "duplicate" in text
    }

    private fun RawSensorEvent.toEntity(
        now: Long,
        outcome: Outcome,
        rejection: String?,
    ) = EventEntity(
        eventId = eventId,
        idempotencyKey = idempotencyKey,
        sourceType = sourceType.name,
        sourcePackage = sourcePackage,
        sourceSenderKey = senderKey,
        sourceSenderDisplay = senderDisplay,
        title = title?.take(500),
        // Do not duplicate message bodies into the long-retention event table.
        structuredSummary = title?.take(200),
        payloadHash = payloadHash,
        eventTimeUtcMillis = eventTimeUtcMillis,
        ingestTimeUtcMillis = now,
        truncated = truncated,
        outcome = outcome.name,
        rejectionReason = rejection,
        createdAtUtcMillis = now,
    )
}

fun newEventId(): String = UUID.randomUUID().toString()
