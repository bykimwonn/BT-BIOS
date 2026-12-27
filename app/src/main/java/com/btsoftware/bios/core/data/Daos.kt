package com.btsoftware.bios.core.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface EventDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(event: EventEntity)

    @Query("SELECT * FROM event WHERE event_id = :eventId LIMIT 1")
    suspend fun byId(eventId: String): EventEntity?

    @Query("SELECT * FROM event WHERE idempotency_key = :key LIMIT 1")
    suspend fun byIdempotencyKey(key: String): EventEntity?

    @Query("SELECT * FROM event ORDER BY event_time_utc_millis DESC LIMIT :limit")
    fun recent(limit: Int): Flow<List<EventEntity>>

    @Query("SELECT * FROM event ORDER BY event_time_utc_millis DESC LIMIT :limit")
    suspend fun recentSnapshot(limit: Int): List<EventEntity>

    @Query("SELECT * FROM event WHERE event_time_utc_millis BETWEEN :from AND :to ORDER BY event_time_utc_millis")
    suspend fun between(from: Long, to: Long): List<EventEntity>

    @Query("DELETE FROM event WHERE event_id IN (SELECT e.event_id FROM event e WHERE e.created_at_utc_millis < :cutoff AND NOT EXISTS (SELECT 1 FROM processing_queue q WHERE q.event_id = e.event_id AND q.state IN ('PENDING','PROCESSING','FAILED','DEFERRED')) LIMIT :limit)")
    suspend fun purgeOlderThan(cutoff: Long, limit: Int): Int
}

@Dao
interface RawNotificationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(raw: RawNotificationEntity)

    @Query("SELECT * FROM raw_notification WHERE event_id = :eventId LIMIT 1")
    suspend fun byEventId(eventId: String): RawNotificationEntity?

    @Query("DELETE FROM raw_notification WHERE event_id IN (SELECT r.event_id FROM raw_notification r WHERE r.received_at_utc_millis < :cutoff AND NOT EXISTS (SELECT 1 FROM processing_queue q WHERE q.event_id = r.event_id AND q.state IN ('PENDING','PROCESSING','FAILED','DEFERRED')) LIMIT :limit)")
    suspend fun purgeOlderThan(cutoff: Long, limit: Int): Int
}

@Dao
interface ProcessingQueueDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun enqueue(item: ProcessingQueueEntity): Long

    @Query("SELECT * FROM processing_queue WHERE state = 'PENDING' AND available_at_utc_millis <= :now ORDER BY available_at_utc_millis LIMIT :limit")
    suspend fun due(now: Long, limit: Int): List<ProcessingQueueEntity>

    @Query("SELECT * FROM processing_queue WHERE state IN ('PENDING','PROCESSING','FAILED','DEFERRED') ORDER BY queue_id LIMIT :limit")
    suspend fun recoverable(limit: Int): List<ProcessingQueueEntity>

    @Query("SELECT * FROM processing_queue WHERE state IN ('PENDING','PROCESSING','FAILED','DEFERRED') AND available_at_utc_millis <= :now AND attempts < max_attempts ORDER BY available_at_utc_millis, queue_id LIMIT :limit")
    suspend fun recoverableDue(now: Long, limit: Int): List<ProcessingQueueEntity>

    @Query("SELECT * FROM processing_queue WHERE event_id = :eventId LIMIT 1")
    suspend fun byEvent(eventId: String): ProcessingQueueEntity?

    @Query("SELECT COUNT(*) FROM processing_queue WHERE state IN ('PENDING','PROCESSING','FAILED','DEFERRED')")
    suspend fun recoverableCount(): Int

    @Query("UPDATE processing_queue SET state = :state, attempts = attempts + 1, last_error_code = :error, updated_at_utc_millis = :now WHERE queue_id = :id")
    suspend fun updateState(id: Long, state: String, error: String?, now: Long)

    @Query("UPDATE processing_queue SET state = 'PROCESSING', attempts = attempts + 1, updated_at_utc_millis = :now WHERE event_id = :eventId AND state IN ('PENDING','PROCESSING','FAILED','DEFERRED') AND attempts < max_attempts")
    suspend fun markProcessingByEvent(eventId: String, now: Long): Int

    @Query("UPDATE processing_queue SET state = 'DEFERRED', available_at_utc_millis = :retryAt, last_error_code = :error, updated_at_utc_millis = :now WHERE event_id = :eventId AND state IN ('PENDING','PROCESSING','FAILED','DEFERRED')")
    suspend fun markDeferredByEvent(eventId: String, error: String, now: Long, retryAt: Long)

    @Query("UPDATE processing_queue SET state = 'DONE', updated_at_utc_millis = :now WHERE event_id = :eventId")
    suspend fun markDoneByEvent(eventId: String, now: Long)

    @Query("UPDATE processing_queue SET state = 'FAILED', last_error_code = :error, updated_at_utc_millis = :now WHERE event_id = :eventId AND state IN ('PENDING','PROCESSING','FAILED','DEFERRED')")
    suspend fun markFailedByEvent(eventId: String, error: String, now: Long)

    @Query("UPDATE processing_queue SET state = 'TERMINAL_FAILED', available_at_utc_millis = 9223372036854775807, last_error_code = :error, updated_at_utc_millis = :now WHERE event_id = :eventId")
    suspend fun markFailedTerminalByEvent(eventId: String, error: String, now: Long)

    @Query("SELECT COUNT(*) FROM processing_queue WHERE state IN ('PENDING','PROCESSING','FAILED','DEFERRED')")
    fun pendingCount(): Flow<Int>

    @Query("DELETE FROM processing_queue WHERE queue_id IN (SELECT queue_id FROM processing_queue WHERE state = 'DONE' AND updated_at_utc_millis < :cutoff LIMIT :limit)")
    suspend fun purgeDone(cutoff: Long, limit: Int): Int

    @Query("DELETE FROM processing_queue WHERE queue_id IN (SELECT queue_id FROM processing_queue WHERE state = 'TERMINAL_FAILED' AND updated_at_utc_millis < :cutoff LIMIT :limit)")
    suspend fun purgeTerminal(cutoff: Long, limit: Int): Int
}

@Dao
interface LedgerDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entry: LedgerEntryEntity)

    @Update
    suspend fun update(entry: LedgerEntryEntity)

    @Query("SELECT * FROM ledger_entry WHERE provider = :provider AND reference = :reference AND state != 'REVERSED' ORDER BY created_at_utc_millis ASC, entry_id ASC LIMIT 1")
    suspend fun byReference(provider: String, reference: String): LedgerEntryEntity?

    @Query("SELECT * FROM ledger_entry WHERE entry_id = :entryId LIMIT 1")
    suspend fun byId(entryId: String): LedgerEntryEntity?

    @Query("SELECT * FROM ledger_entry WHERE dedupe_hash = :hash LIMIT 1")
    suspend fun byDedupeHash(hash: String): LedgerEntryEntity?

    @Query("SELECT * FROM ledger_entry WHERE state IN ('DETECTED','PARSED','UNVERIFIED','FAILED','REVERSED') ORDER BY created_at_utc_millis DESC")
    fun reviewQueue(): Flow<List<LedgerEntryEntity>>

    @Query("SELECT * FROM ledger_entry ORDER BY transaction_time_utc_millis DESC LIMIT :limit")
    fun recent(limit: Int): Flow<List<LedgerEntryEntity>>

    @Query("SELECT * FROM ledger_entry WHERE transaction_time_utc_millis BETWEEN :from AND :to")
    suspend fun between(from: Long, to: Long): List<LedgerEntryEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAudit(audit: TransactionAuditEntity)

    @Query("SELECT * FROM transaction_audit WHERE entry_id = :entryId ORDER BY created_at_utc_millis")
    suspend fun auditFor(entryId: String): List<TransactionAuditEntity>
}

@Dao
interface CommitmentDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: CommitmentEntity)

    @Update
    suspend fun update(item: CommitmentEntity)

    @Query("SELECT * FROM commitment WHERE state IN ('PENDING','CONFIRMED') ORDER BY due_at_utc_millis")
    fun open(): Flow<List<CommitmentEntity>>

    @Query("SELECT * FROM commitment WHERE state IN ('DONE','SKIPPED','EXPIRED') ORDER BY updated_at_utc_millis DESC")
    fun archive(): Flow<List<CommitmentEntity>>

    @Query("SELECT * FROM commitment WHERE commitment_id = :id LIMIT 1")
    suspend fun byId(id: String): CommitmentEntity?

    @Query("SELECT * FROM commitment WHERE dedupe_hash = :hash AND recurring = 0 LIMIT 1")
    suspend fun byDedupeHash(hash: String): CommitmentEntity?

    @Query("SELECT * FROM commitment WHERE state IN ('PENDING','CONFIRMED') AND due_at_utc_millis <= :now ORDER BY due_at_utc_millis")
    suspend fun dueBefore(now: Long): List<CommitmentEntity>

    @Query("SELECT * FROM commitment WHERE state = 'CONFIRMED' ORDER BY due_at_utc_millis LIMIT 1")
    suspend fun nextConfirmed(): CommitmentEntity?

    @Query("SELECT * FROM commitment WHERE state = 'CONFIRMED' AND reminder_scheduled = 0 ORDER BY due_at_utc_millis LIMIT 1")
    suspend fun nextUnscheduledConfirmed(): CommitmentEntity?

    @Query("UPDATE commitment SET reminder_scheduled = 0, updated_at_utc_millis = :now WHERE state = 'CONFIRMED' AND due_at_utc_millis > :now")
    suspend fun resetFutureReminderFlags(now: Long)

    @Query("UPDATE commitment SET reminder_scheduled = 1, updated_at_utc_millis = :now WHERE commitment_id = :id AND state = 'CONFIRMED' AND reminder_scheduled = 0")
    suspend fun markReminderScheduled(id: String, now: Long): Int

    @Query("UPDATE commitment SET state = :state, updated_at_utc_millis = :now WHERE commitment_id = :id")
    suspend fun updateState(id: String, state: String, now: Long)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReminder(item: ReminderHistoryEntity)

    @Query("SELECT * FROM reminder_history WHERE commitment_id = :id ORDER BY created_at_utc_millis")
    suspend fun remindersFor(id: String): List<ReminderHistoryEntity>

    @Query("DELETE FROM commitment WHERE commitment_id IN (SELECT commitment_id FROM commitment WHERE state IN ('DONE','SKIPPED','EXPIRED') AND updated_at_utc_millis < :cutoff LIMIT :limit)")
    suspend fun purgeArchive(cutoff: Long, limit: Int): Int

    @Query("DELETE FROM reminder_history WHERE reminder_id IN (SELECT reminder_id FROM reminder_history r WHERE NOT EXISTS (SELECT 1 FROM commitment c WHERE c.commitment_id = r.commitment_id) LIMIT :limit)")
    suspend fun purgeOrphanReminders(limit: Int): Int
}

@Dao
interface HabitDao {
    @Upsert
    suspend fun upsert(habit: HabitEntity)

    @Query("SELECT * FROM habit ORDER BY display_confidence DESC")
    fun all(): Flow<List<HabitEntity>>

    @Query("SELECT * FROM habit ORDER BY display_confidence DESC")
    suspend fun snapshot(): List<HabitEntity>

    @Query("SELECT * FROM habit WHERE habit_id = :id LIMIT 1")
    suspend fun byId(id: String): HabitEntity?

    @Insert
    suspend fun insertObservation(obs: HabitObservationEntity)

    @Query("SELECT * FROM habit_observation WHERE habit_id = :id ORDER BY window_start_utc_millis DESC LIMIT :limit")
    suspend fun observations(id: String, limit: Int): List<HabitObservationEntity>

    @Query("SELECT * FROM habit_observation WHERE habit_id = :habitId AND window_start_utc_millis = :windowStart LIMIT 1")
    suspend fun observation(habitId: String, windowStart: Long): HabitObservationEntity?

    @Query("UPDATE habit_observation SET hit_count = hit_count + :weight WHERE observation_id = :id")
    suspend fun incrementObservation(id: Long, weight: Int)

    @Query("DELETE FROM habit_observation WHERE observation_id IN (SELECT observation_id FROM habit_observation WHERE window_start_utc_millis < :cutoff LIMIT :limit)")
    suspend fun purgeObservations(cutoff: Long, limit: Int): Int

    @Query("DELETE FROM habit_observation WHERE observation_id IN (SELECT observation_id FROM habit_observation o WHERE NOT EXISTS (SELECT 1 FROM habit h WHERE h.habit_id = o.habit_id) LIMIT :limit)")
    suspend fun purgeOrphanObservations(limit: Int): Int

    @Query("DELETE FROM habit WHERE habit_id IN (SELECT habit_id FROM habit WHERE last_seen_utc_millis < :cutoff AND state NOT IN ('BLOCKED','SUPPRESSED') LIMIT :limit)")
    suspend fun purgeStaleHabits(cutoff: Long, limit: Int): Int
}

@Dao
interface NudgeLogDao {
    @Insert
    suspend fun insert(log: NudgeLogEntity)

    @Query("SELECT COUNT(*) FROM nudge_log WHERE category = :category AND created_at_utc_millis > :since")
    suspend fun countSince(category: String, since: Long): Int

    @Query("SELECT COUNT(*) FROM nudge_log WHERE category = :category AND decision = 'SHOWN' AND created_at_utc_millis > :since")
    suspend fun shownSince(category: String, since: Long): Int

    @Query("SELECT COUNT(*) FROM nudge_log WHERE habit_id = :habitId AND decision = 'SHOWN' AND created_at_utc_millis > :since")
    suspend fun shownSinceHabit(habitId: String, since: Long): Int

    @Query("DELETE FROM nudge_log WHERE nudge_id IN (SELECT nudge_id FROM nudge_log WHERE created_at_utc_millis < :cutoff LIMIT :limit)")
    suspend fun purge(cutoff: Long, limit: Int): Int
}

@Dao
interface DebugLogDao {
    @Insert
    suspend fun insert(log: DebugLogEntity)

    @Query("SELECT * FROM debug_log ORDER BY created_at_utc_millis DESC LIMIT :limit")
    fun recent(limit: Int): Flow<List<DebugLogEntity>>

    @Query("DELETE FROM debug_log WHERE log_id IN (SELECT log_id FROM debug_log WHERE created_at_utc_millis < :cutoff LIMIT :limit)")
    suspend fun purge(cutoff: Long, limit: Int): Int
}

@Dao
interface ApiRequestLogDao {
    @Insert
    suspend fun insert(log: ApiRequestLogEntity)

    @Query("DELETE FROM api_request_log WHERE request_id IN (SELECT request_id FROM api_request_log WHERE created_at_utc_millis < :cutoff LIMIT :limit)")
    suspend fun purge(cutoff: Long, limit: Int): Int
}

@Dao
interface AppRegistrationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(reg: AppRegistrationEntity)

    @Query("SELECT * FROM app_registration WHERE is_active = 1")
    fun active(): Flow<List<AppRegistrationEntity>>

    @Query("SELECT * FROM app_registration WHERE package_name = :pkg LIMIT 1")
    suspend fun byPackage(pkg: String): AppRegistrationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPermission(perm: ApiPermissionEntity)

    @Query("SELECT * FROM api_permission WHERE registration_id = :id AND revoked_at_utc_millis IS NULL")
    suspend fun permissionsFor(id: String): List<ApiPermissionEntity>

    @Query("DELETE FROM app_registration WHERE registration_id IN (SELECT registration_id FROM app_registration WHERE revoked_at_utc_millis < :cutoff AND is_active = 0 LIMIT :limit)")
    suspend fun purgeRevoked(cutoff: Long, limit: Int): Int

    @Query("DELETE FROM api_permission WHERE permission_id IN (SELECT permission_id FROM api_permission p WHERE NOT EXISTS (SELECT 1 FROM app_registration r WHERE r.registration_id = p.registration_id) LIMIT :limit)")
    suspend fun purgeOrphanPermissions(limit: Int): Int
}

@Dao
interface ModelMetadataDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(meta: ModelMetadataEntity)

    @Query("UPDATE model_metadata SET is_active = 0")
    suspend fun clearActive()

    @androidx.room.Transaction
    suspend fun replaceActive(meta: ModelMetadataEntity) {
        clearActive()
        upsert(meta.copy(isActive = true))
    }

    @Query("SELECT * FROM model_metadata WHERE model_id = :modelId LIMIT 1")
    suspend fun byId(modelId: String): ModelMetadataEntity?

    @Query("SELECT * FROM model_metadata WHERE is_active = 1 LIMIT 1")
    suspend fun active(): ModelMetadataEntity?

    @Query("SELECT * FROM model_metadata ORDER BY loaded_at_utc_millis DESC")
    fun all(): Flow<List<ModelMetadataEntity>>
}

@Dao
interface BackupMetadataDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(meta: BackupMetadataEntity)

    @Query("SELECT * FROM backup_metadata ORDER BY created_at_utc_millis DESC")
    fun all(): Flow<List<BackupMetadataEntity>>
}

@Dao
interface HealthHeartbeatDao {
    @Insert
    suspend fun insert(heartbeat: HealthHeartbeatEntity)

    @Query("SELECT * FROM health_heartbeat ORDER BY created_at_utc_millis DESC LIMIT 1")
    suspend fun latest(): HealthHeartbeatEntity?

    @Query("SELECT * FROM health_heartbeat ORDER BY created_at_utc_millis DESC LIMIT :limit")
    fun recent(limit: Int): Flow<List<HealthHeartbeatEntity>>

    @Query("DELETE FROM health_heartbeat WHERE heartbeat_id IN (SELECT heartbeat_id FROM health_heartbeat WHERE created_at_utc_millis < :cutoff LIMIT :limit)")
    suspend fun purge(cutoff: Long, limit: Int): Int
}

@Dao
interface MetaDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(meta: MetaEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertNew(meta: MetaEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun putIfAbsent(meta: MetaEntity): Long

    @Query("SELECT * FROM meta WHERE `key` = :key LIMIT 1")
    suspend fun get(key: String): MetaEntity?

    @Query("SELECT value FROM meta WHERE `key` = :key LIMIT 1")
    suspend fun value(key: String): String?

    @Query("DELETE FROM meta WHERE `key` = :key")
    suspend fun delete(key: String)
}

@Dao
interface RuleOverrideDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(override: RuleOverrideEntity)

    @Query("SELECT * FROM rule_override")
    suspend fun all(): List<RuleOverrideEntity>
}
