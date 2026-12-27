package com.btsoftware.bios.core.commitment

import androidx.room.withTransaction
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.data.CommitmentEntity
import com.btsoftware.bios.core.data.ReminderHistoryEntity
import com.btsoftware.bios.core.event.RawSensorEvent
import java.time.ZoneId
import java.util.UUID

/** Durable commitment lifecycle. Scheduling is deliberately separate. */
class CommitmentManager(private val db: AppDatabase) {

    data class CreateResult(val commitment: CommitmentEntity, val duplicate: Boolean)

    suspend fun create(
        who: String,
        what: String,
        dueAtUtcMillis: Long,
        dueAtZone: String = ZoneId.systemDefault().id,
        sourceType: String = "MANUAL",
        sourceId: String? = null,
        sourceAttribution: String = "user:local",
        recurring: Boolean = false,
    ): CreateResult {
        require(who.isNotBlank() && who.length <= 80) { "Commitment who must contain 1..80 characters" }
        require(what.isNotBlank() && what.length <= 280) { "Commitment what must contain 1..280 characters" }
        require(sourceType.isNotBlank() && sourceType.length <= 40) { "Invalid commitment source type" }
        val normalized = listOf(who, what, dueAtUtcMillis.toString(), sourceType)
            .joinToString("|") { it.lowercase().replace(Regex("\\s+"), " ").trim() }
        val dedupe = RawSensorEvent.sha256Hex(normalized)
        if (!recurring) {
            db.commitmentDao().byDedupeHash(dedupe)?.let { return CreateResult(it, duplicate = true) }
        }
        val now = System.currentTimeMillis()
        val item = CommitmentEntity(
            commitmentId = UUID.randomUUID().toString(),
            who = who,
            what = what,
            dueAtUtcMillis = dueAtUtcMillis,
            dueAtZone = dueAtZone,
            state = "PENDING",
            sourceType = sourceType,
            sourceId = sourceId,
            sourceAttribution = sourceAttribution,
            recurring = recurring,
            dedupeHash = dedupe,
            reminderScheduled = false,
            createdAtUtcMillis = now,
            updatedAtUtcMillis = now,
        )
        return try {
            db.commitmentDao().insert(item)
            CreateResult(item, duplicate = false)
        } catch (e: Exception) {
            // A unique constraint means the same normalized commitment already
            // exists; other failures must remain visible to the caller.
            db.commitmentDao().byDedupeHash(dedupe)?.let { return CreateResult(it, duplicate = true) }
            throw e
        }
    }

    suspend fun confirm(id: String): Boolean = transitionAny(id, setOf("PENDING"), "CONFIRMED", "CONFIRM")

    suspend fun complete(id: String): Boolean = transitionAny(id, setOf("CONFIRMED"), "DONE", "DONE")

    suspend fun skip(id: String): Boolean = transitionAny(id, setOf("CONFIRMED"), "SKIPPED", "SKIP")

    suspend fun reschedule(
        id: String,
        dueAtUtcMillis: Long,
        zone: String = ZoneId.systemDefault().id,
    ): Boolean {
        val item = db.commitmentDao().byId(id) ?: return false
        if (item.state !in setOf("PENDING", "CONFIRMED", "EXPIRED")) return false
        val now = System.currentTimeMillis()
        return db.withTransaction {
            db.commitmentDao().update(
                item.copy(
                    state = if (item.state == "EXPIRED") "PENDING" else item.state,
                    dueAtUtcMillis = dueAtUtcMillis,
                    dueAtZone = zone,
                    reminderScheduled = false,
                    updatedAtUtcMillis = now,
                )
            )
            db.commitmentDao().insertReminder(
                ReminderHistoryEntity(
                    commitmentId = id,
                    action = "RESCHEDULE",
                    scheduledAtUtcMillis = dueAtUtcMillis,
                    detail = zone,
                    createdAtUtcMillis = now,
                )
            )
            true
        }
    }

    suspend fun snooze(id: String, dueAtUtcMillis: Long): Boolean {
        val item = db.commitmentDao().byId(id) ?: return false
        if (item.state != "CONFIRMED") return false
        val now = System.currentTimeMillis()
        return db.withTransaction {
            db.commitmentDao().update(
                item.copy(
                    dueAtUtcMillis = dueAtUtcMillis,
                    reminderScheduled = false,
                    updatedAtUtcMillis = now,
                )
            )
            db.commitmentDao().insertReminder(
                ReminderHistoryEntity(
                    commitmentId = id,
                    action = "SNOOZE",
                    scheduledAtUtcMillis = dueAtUtcMillis,
                    detail = null,
                    createdAtUtcMillis = now,
                )
            )
            true
        }
    }

    /**
     * Returns confirmed, not-yet-delivered due items. Delivery is marked by
     * [markReminderNotified] only after NotificationManager accepts the post.
     * Pending and confirmed items expire after a six-hour grace period.
     */
    suspend fun processDue(now: Long = System.currentTimeMillis()): List<CommitmentEntity> =
        db.withTransaction {
            val expiredBefore = now - 6 * 60 * 60 * 1000L
            db.commitmentDao().dueBefore(expiredBefore).forEach { item ->
                if (item.state in setOf("PENDING", "CONFIRMED")) {
                    val changedAt = now
                    db.commitmentDao().update(item.copy(state = "EXPIRED", updatedAtUtcMillis = changedAt))
                    db.commitmentDao().insertReminder(
                        ReminderHistoryEntity(
                            commitmentId = item.commitmentId,
                            action = "EXPIRE",
                            scheduledAtUtcMillis = item.dueAtUtcMillis,
                            detail = "Six-hour grace period elapsed",
                            createdAtUtcMillis = changedAt,
                        )
                    )
                }
            }
            db.commitmentDao().dueBefore(now)
                .filter { it.state == "CONFIRMED" && !it.reminderScheduled }
        }

    /** Records successful delivery, not merely an attempted notification. */
    suspend fun markReminderNotified(id: String): Boolean = db.withTransaction {
        val item = db.commitmentDao().byId(id) ?: return@withTransaction false
        if (item.state != "CONFIRMED" || item.reminderScheduled) return@withTransaction false
        val now = System.currentTimeMillis()
        val changed = db.commitmentDao().markReminderScheduled(id, now)
        if (changed == 0) return@withTransaction false
        db.commitmentDao().insertReminder(
            ReminderHistoryEntity(
                commitmentId = id,
                action = "REMINDER_DUE",
                scheduledAtUtcMillis = item.dueAtUtcMillis,
                detail = null,
                createdAtUtcMillis = now,
            )
        )
        true
    }

    private suspend fun transitionAny(
        id: String,
        from: Set<String>,
        to: String,
        action: String,
    ): Boolean = try {
        db.withTransaction {
            val item = db.commitmentDao().byId(id) ?: return@withTransaction false
            if (item.state !in from) return@withTransaction false
            val now = System.currentTimeMillis()
            db.commitmentDao().update(
                item.copy(
                    state = to,
                    reminderScheduled = if (to == "CONFIRMED") false else item.reminderScheduled,
                    updatedAtUtcMillis = now,
                )
            )
            db.commitmentDao().insertReminder(
                ReminderHistoryEntity(
                    commitmentId = id,
                    action = action,
                    scheduledAtUtcMillis = item.dueAtUtcMillis,
                    detail = null,
                    createdAtUtcMillis = now,
                )
            )
            true
        }
    } catch (_: Exception) {
        false
    }

    fun open() = db.commitmentDao().open()
    fun archive() = db.commitmentDao().archive()
    suspend fun byId(id: String) = db.commitmentDao().byId(id)
    suspend fun nextConfirmed() = db.commitmentDao().nextConfirmed()
    suspend fun nextUnscheduledConfirmed() = db.commitmentDao().nextUnscheduledConfirmed()
}
