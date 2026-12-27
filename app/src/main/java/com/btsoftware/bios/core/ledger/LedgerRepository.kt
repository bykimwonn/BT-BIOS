package com.btsoftware.bios.core.ledger

import androidx.room.withTransaction
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.data.LedgerEntryEntity
import com.btsoftware.bios.core.data.TransactionAuditEntity
import com.btsoftware.bios.core.event.RawSensorEvent
import java.util.UUID

/** Persists ledger entries and their audit trail in one transaction. */
class LedgerRepository(private val db: AppDatabase) {

    sealed interface SaveResult {
        data class Saved(val entryId: String, val duplicate: Boolean) : SaveResult
        data class Failed(val reason: String) : SaveResult
    }

    suspend fun save(
        classification: Classification,
        event: RawSensorEvent?,
        actor: String = "rule:engine",
    ): SaveResult = try {
        db.withTransaction { saveLocked(classification, event, actor) }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        SaveResult.Failed(e.message ?: e.javaClass.simpleName)
    }

    /** Must be called inside a Room transaction; callers can add related writes atomically. */
    private suspend fun saveLocked(
        classification: Classification,
        event: RawSensorEvent?,
        actor: String,
        reversalOfEntryId: String? = null,
    ): SaveResult {
        val now = System.currentTimeMillis()
        val existing = db.ledgerDao().byDedupeHash(classification.dedupeHash)
            ?: if (classification.state == "REVERSED") {
                // A reversal has its own dedupe key and must not be collapsed
                // into the original provider reference.
                null
            } else {
                classification.provider?.let { provider ->
                    classification.reference?.let { ref -> db.ledgerDao().byReference(provider, ref) }
                }
            }
        if (existing != null) {
            if (classification.state == "FAILED" && existing.state != "FAILED") {
                // A later provider failure is new evidence, not a duplicate to
                // discard. Never erase the prior audit history.
                val updated = existing.copy(
                    state = "FAILED",
                    status = "FAILED",
                    reviewReason = classification.reviewReason,
                    updatedAtUtcMillis = now,
                )
                db.ledgerDao().update(updated)
                db.ledgerDao().insertAudit(
                    TransactionAuditEntity(
                        entryId = existing.entryId,
                        actor = actor,
                        action = "STATUS",
                        beforeState = existing.state,
                        afterState = updated.state,
                        reason = classification.reviewReason,
                        createdAtUtcMillis = now,
                    )
                )
                return SaveResult.Saved(existing.entryId, duplicate = false)
            }
            return SaveResult.Saved(existing.entryId, duplicate = true)
        }

        val entryId = UUID.randomUUID().toString()
        db.ledgerDao().insert(
            LedgerEntryEntity(
                entryId = entryId,
                eventId = event?.eventId,
                sourcePackage = event?.sourcePackage,
                senderKey = event?.senderKey,
                senderDisplay = event?.senderDisplay,
                provider = classification.provider,
                currencyCode = classification.currencyCode,
                currencyExponent = classification.currencyExponent,
                amountMinor = classification.amountMinor,
                // UNKNOWN is only used for an unverified review row; it is
                // never included in a confirmed total.
                direction = classification.direction ?: "UNKNOWN",
                rawAmount = classification.rawAmount,
                rawCurrency = classification.rawCurrency,
                reference = classification.reference,
                dedupeHash = classification.dedupeHash,
                transactionTimeUtcMillis = event?.eventTimeUtcMillis ?: now,
                status = classification.status,
                state = classification.state,
                confidence = when (classification.state) {
                    "PARSED" -> 0.6
                    "UNVERIFIED" -> 0.2
                    else -> 0.0
                },
                reviewReason = classification.reviewReason,
                reversalOfEntryId = reversalOfEntryId,
                createdAtUtcMillis = now,
                updatedAtUtcMillis = now,
            )
        )
        db.ledgerDao().insertAudit(
            TransactionAuditEntity(
                entryId = entryId,
                actor = actor,
                action = "CREATE",
                beforeState = null,
                afterState = classification.state,
                reason = classification.reviewReason,
                createdAtUtcMillis = now,
            )
        )
        return SaveResult.Saved(entryId, duplicate = false)
    }

    /** Explicit user confirmation; failed/reversed/unknown rows cannot become verified. */
    suspend fun confirm(entryId: String, actor: String = "user:local"): Boolean = try {
        db.withTransaction {
            val entry = db.ledgerDao().byId(entryId) ?: return@withTransaction false
            // Only a fully parsed review row can be confirmed. UNVERIFIED rows
            // may retain known fields for display, but are not confirmation-ready.
            if (entry.state != "PARSED") {
                return@withTransaction false
            }
            if (entry.currencyCode == null || entry.amountMinor == null ||
                entry.direction !in setOf("CREDIT", "DEBIT")
            ) {
                return@withTransaction false
            }
            val pendingNotice = entry.reviewReason?.contains("Pending", ignoreCase = true) == true
            val updated = entry.copy(
                state = "USER_CONFIRMED",
                status = if (pendingNotice) "PENDING" else "COMPLETED",
                updatedAtUtcMillis = System.currentTimeMillis(),
            )
            db.ledgerDao().update(updated)
            db.ledgerDao().insertAudit(
                TransactionAuditEntity(
                    entryId = entryId,
                    actor = actor,
                    action = "CONFIRM",
                    beforeState = entry.state,
                    afterState = updated.state,
                    reason = if (pendingNotice) "User confirmed a pending notice; not marked completed" else "User confirmed parsed entry",
                    createdAtUtcMillis = System.currentTimeMillis(),
                )
            )
            true
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    suspend fun reject(entryId: String, reason: String, actor: String = "user:local"): Boolean = try {
        db.withTransaction {
            val entry = db.ledgerDao().byId(entryId) ?: return@withTransaction false
            val updated = entry.copy(state = "REJECTED", status = "CANCELLED", updatedAtUtcMillis = System.currentTimeMillis())
            db.ledgerDao().update(updated)
            db.ledgerDao().insertAudit(
                TransactionAuditEntity(
                    entryId = entryId,
                    actor = actor,
                    action = "REJECT",
                    beforeState = entry.state,
                    afterState = updated.state,
                    reason = reason,
                    createdAtUtcMillis = System.currentTimeMillis(),
                )
            )
            true
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    suspend fun findByReference(provider: String?, reference: String?) =
        if (!provider.isNullOrBlank() && !reference.isNullOrBlank()) {
            db.ledgerDao().byReference(provider, reference)
        } else {
            null
        }

    /** Links a reversal and reverses the original in the same database transaction. */
    suspend fun applyReversal(
        originalEntryId: String,
        reversal: Classification,
        event: RawSensorEvent? = null,
    ): SaveResult {
        val reversalDedupe = reversal.dedupeHash + "|reversal:" + (event?.eventId ?: "manual")
        return try {
            db.withTransaction {
                val original = db.ledgerDao().byId(originalEntryId)
                    ?: error("Original entry not found")
                val existingReversal = db.ledgerDao().byDedupeHash(reversalDedupe)
                if (existingReversal != null && existingReversal.state != "REVERSED") {
                    error("Reversal dedupe key belongs to a non-reversal entry")
                }
                if (existingReversal?.reversalOfEntryId != null &&
                    existingReversal.reversalOfEntryId != originalEntryId
                ) {
                    error("Reversal is already linked to another entry")
                }
                if (original.state == "REVERSED" && existingReversal == null) {
                    return@withTransaction SaveResult.Saved(original.entryId, duplicate = true)
                }

                val result = saveLocked(
                    reversal.copy(dedupeHash = reversalDedupe),
                    event,
                    "rule:reversal",
                    reversalOfEntryId = originalEntryId,
                )
                val saved = when (result) {
                    is SaveResult.Saved -> result
                    is SaveResult.Failed -> error(result.reason)
                }
                val reversalEntry = db.ledgerDao().byId(saved.entryId)
                    ?: error("Reversal row was not persisted")
                if (reversalEntry.reversalOfEntryId != originalEntryId) {
                    db.ledgerDao().update(
                        reversalEntry.copy(
                            reversalOfEntryId = originalEntryId,
                            updatedAtUtcMillis = System.currentTimeMillis(),
                        )
                    )
                    db.ledgerDao().insertAudit(
                        TransactionAuditEntity(
                            entryId = saved.entryId,
                            actor = "rule:reversal",
                            action = "LINK",
                            beforeState = reversalEntry.state,
                            afterState = reversalEntry.state,
                            reason = "Linked reversal to original entry",
                            createdAtUtcMillis = System.currentTimeMillis(),
                        )
                    )
                }

                val currentOriginal = db.ledgerDao().byId(originalEntryId)
                    ?: error("Original entry disappeared during reversal")
                if (currentOriginal.state != "REVERSED") {
                    db.ledgerDao().update(
                        currentOriginal.copy(
                            state = "REVERSED",
                            status = "REVERSED",
                            updatedAtUtcMillis = System.currentTimeMillis(),
                        )
                    )
                    db.ledgerDao().insertAudit(
                        TransactionAuditEntity(
                            entryId = originalEntryId,
                            actor = "rule:reversal",
                            action = "REVERSE",
                            beforeState = currentOriginal.state,
                            afterState = "REVERSED",
                            reason = reversal.reviewReason,
                            createdAtUtcMillis = System.currentTimeMillis(),
                        )
                    )
                }
                SaveResult.Saved(saved.entryId, duplicate = existingReversal != null)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            SaveResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    fun reviewQueue() = db.ledgerDao().reviewQueue()
    fun recent(limit: Int = 100) = db.ledgerDao().recent(limit)
}
