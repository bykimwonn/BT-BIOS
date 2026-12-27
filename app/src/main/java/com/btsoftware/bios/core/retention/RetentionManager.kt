package com.btsoftware.bios.core.retention

import androidx.room.withTransaction
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.data.DebugLogEntity

/** Applies the documented retention windows without touching active queue work. */
class RetentionManager(private val db: AppDatabase) {
    suspend fun run(now: Long = System.currentTimeMillis()) {
        val day = 24 * 60 * 60 * 1_000L
        purge("raw_notification") { limit ->
            db.rawNotificationDao().purgeOlderThan(now - 30 * day, limit)
        }
        purge("event") { limit ->
            db.eventDao().purgeOlderThan(now - 60 * day, limit)
        }
        purge("processing_queue_done") { limit ->
            db.processingQueueDao().purgeDone(now - 7 * day, limit)
        }
        purge("processing_queue_terminal") { limit ->
            db.processingQueueDao().purgeTerminal(now - 7 * day, limit)
        }
        purge("commitment_archive") { limit ->
            db.commitmentDao().purgeArchive(now - 90 * day, limit)
        }
        purge("reminder_history_orphans") { limit ->
            db.commitmentDao().purgeOrphanReminders(limit)
        }
        purge("nudge_log") { limit ->
            db.nudgeLogDao().purge(now - 30 * day, limit)
        }
        purge("debug_log") { limit ->
            db.debugLogDao().purge(now - 7 * day, limit)
        }
        purge("api_request_log") { limit ->
            db.apiRequestLogDao().purge(now - 14 * day, limit)
        }
        purge("health_heartbeat") { limit ->
            db.healthHeartbeatDao().purge(now - 14 * day, limit)
        }
        purge("habit_stale") { limit ->
            db.habitDao().purgeStaleHabits(now - 180 * day, limit)
        }
        purge("habit_observation_orphans") { limit ->
            db.habitDao().purgeOrphanObservations(limit)
        }
        purge("habit_observation") { limit ->
            db.habitDao().purgeObservations(now - 180 * day, limit)
        }
        purge("api_permission_orphans") { limit ->
            db.appRegistrationDao().purgeOrphanPermissions(limit)
        }
        purge("app_registration_revoked") { limit ->
            db.appRegistrationDao().purgeRevoked(now - 30 * day, limit)
        }
    }

    /** Each batch is committed independently so a large table does not hold one long lock. */
    private suspend fun purge(name: String, block: suspend (Int) -> Int) {
        var total = 0
        while (true) {
            val count = db.withTransaction { block(BATCH_SIZE) }
            total += count
            if (count < BATCH_SIZE) break
        }
        if (total > 0) {
            runCatching {
                db.debugLogDao().insert(
                    DebugLogEntity(
                        level = "INFO",
                        subsystem = "retention",
                        message = "Purged $total row(s) from $name",
                        traceId = null,
                        createdAtUtcMillis = System.currentTimeMillis(),
                    )
                )
            }
        }
    }

    private companion object {
        const val BATCH_SIZE = 500
    }
}
