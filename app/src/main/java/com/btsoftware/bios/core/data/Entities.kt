package com.btsoftware.bios.core.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "event",
    indices = [
        Index(value = ["event_time_utc_millis"]),
        Index(value = ["source_package", "event_time_utc_millis"]),
        Index(value = ["outcome", "created_at_utc_millis"]),
        Index(value = ["created_at_utc_millis"]),
        Index(value = ["idempotency_key"], unique = true),
    ],
)
data class EventEntity(
    @ColumnInfo(name = "event_id")
    @PrimaryKey val eventId: String,
    @ColumnInfo(name = "idempotency_key")
    val idempotencyKey: String,
    @ColumnInfo(name = "source_type")
    val sourceType: String,
    @ColumnInfo(name = "source_package")
    val sourcePackage: String?,
    @ColumnInfo(name = "source_sender_key")
    val sourceSenderKey: String?,
    @ColumnInfo(name = "source_sender_display")
    val sourceSenderDisplay: String?,
    @ColumnInfo(name = "title")
    val title: String?,
    @ColumnInfo(name = "structured_summary")
    val structuredSummary: String?,
    @ColumnInfo(name = "payload_hash")
    val payloadHash: String,
    @ColumnInfo(name = "event_time_utc_millis")
    val eventTimeUtcMillis: Long,
    @ColumnInfo(name = "ingest_time_utc_millis")
    val ingestTimeUtcMillis: Long,
    @ColumnInfo(name = "truncated")
    val truncated: Boolean,
    @ColumnInfo(name = "outcome")
    val outcome: String,
    @ColumnInfo(name = "rejection_reason")
    val rejectionReason: String?,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
)

@Entity(tableName = "raw_notification", indices = [Index(value = ["received_at_utc_millis"])])
data class RawNotificationEntity(
    @ColumnInfo(name = "event_id")
    @PrimaryKey val eventId: String,
    @ColumnInfo(name = "extras_json")
    val extrasJson: String,
    @ColumnInfo(name = "received_at_utc_millis")
    val receivedAtUtcMillis: Long,
)

@Entity(
    tableName = "processing_queue",
    indices = [
        Index(value = ["state", "available_at_utc_millis"]),
        Index(value = ["event_id"]),
        Index(value = ["dedupe_key"], unique = true),
    ],
)
data class ProcessingQueueEntity(
    @ColumnInfo(name = "queue_id")
    @PrimaryKey(autoGenerate = true) val queueId: Long = 0,
    @ColumnInfo(name = "dedupe_key")
    val dedupeKey: String,
    @ColumnInfo(name = "event_id")
    val eventId: String,
    @ColumnInfo(name = "state")
    val state: String,
    @ColumnInfo(name = "attempts")
    val attempts: Int = 0,
    @ColumnInfo(name = "max_attempts")
    val maxAttempts: Int = 5,
    @ColumnInfo(name = "available_at_utc_millis")
    val availableAtUtcMillis: Long,
    @ColumnInfo(name = "last_error_code")
    val lastErrorCode: String?,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
    @ColumnInfo(name = "updated_at_utc_millis")
    val updatedAtUtcMillis: Long,
)

@Entity(
    tableName = "ledger_entry",
    indices = [
        Index(value = ["dedupe_hash"], unique = true),
        Index(value = ["transaction_time_utc_millis"]),
        Index(value = ["state", "status"]),
        Index(value = ["source_package", "transaction_time_utc_millis"]),
    ],
)
data class LedgerEntryEntity(
    @ColumnInfo(name = "entry_id")
    @PrimaryKey val entryId: String,
    @ColumnInfo(name = "event_id")
    val eventId: String?,
    @ColumnInfo(name = "source_package")
    val sourcePackage: String?,
    @ColumnInfo(name = "sender_key")
    val senderKey: String?,
    @ColumnInfo(name = "sender_display")
    val senderDisplay: String?,
    @ColumnInfo(name = "provider")
    val provider: String?,
    @ColumnInfo(name = "currency_code")
    val currencyCode: String?,
    @ColumnInfo(name = "currency_exponent")
    val currencyExponent: Int = 2,
    @ColumnInfo(name = "amount_minor")
    val amountMinor: Long?,
    @ColumnInfo(name = "direction")
    val direction: String,
    @ColumnInfo(name = "raw_amount")
    val rawAmount: String?,
    @ColumnInfo(name = "raw_currency")
    val rawCurrency: String?,
    @ColumnInfo(name = "reference")
    val reference: String?,
    @ColumnInfo(name = "dedupe_hash")
    val dedupeHash: String,
    @ColumnInfo(name = "transaction_time_utc_millis")
    val transactionTimeUtcMillis: Long?,
    @ColumnInfo(name = "status")
    val status: String,
    @ColumnInfo(name = "state")
    val state: String,
    @ColumnInfo(name = "confidence")
    val confidence: Double?,
    @ColumnInfo(name = "review_reason")
    val reviewReason: String?,
    @ColumnInfo(name = "reversal_of_entry_id")
    val reversalOfEntryId: String?,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
    @ColumnInfo(name = "updated_at_utc_millis")
    val updatedAtUtcMillis: Long,
)

@Entity(tableName = "transaction_audit", indices = [Index(value = ["entry_id", "created_at_utc_millis"])])
data class TransactionAuditEntity(
    @ColumnInfo(name = "audit_id")
    @PrimaryKey(autoGenerate = true) val auditId: Long = 0,
    @ColumnInfo(name = "entry_id")
    val entryId: String,
    @ColumnInfo(name = "actor")
    val actor: String,
    @ColumnInfo(name = "action")
    val action: String,
    @ColumnInfo(name = "before_state")
    val beforeState: String?,
    @ColumnInfo(name = "after_state")
    val afterState: String?,
    @ColumnInfo(name = "reason")
    val reason: String?,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
)

@Entity(
    tableName = "commitment",
    indices = [
        Index(value = ["state", "due_at_utc_millis"]),
        Index(value = ["source_type", "source_id"]),
    ],
)
data class CommitmentEntity(
    @ColumnInfo(name = "commitment_id")
    @PrimaryKey val commitmentId: String,
    @ColumnInfo(name = "who")
    val who: String,
    @ColumnInfo(name = "what")
    val what: String,
    @ColumnInfo(name = "due_at_utc_millis")
    val dueAtUtcMillis: Long,
    @ColumnInfo(name = "due_at_zone")
    val dueAtZone: String,
    @ColumnInfo(name = "state")
    val state: String,
    @ColumnInfo(name = "source_type")
    val sourceType: String,
    @ColumnInfo(name = "source_id")
    val sourceId: String?,
    @ColumnInfo(name = "source_attribution")
    val sourceAttribution: String?,
    @ColumnInfo(name = "recurring")
    val recurring: Boolean = false,
    @ColumnInfo(name = "dedupe_hash")
    val dedupeHash: String,
    @ColumnInfo(name = "reminder_scheduled")
    val reminderScheduled: Boolean = false,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
    @ColumnInfo(name = "updated_at_utc_millis")
    val updatedAtUtcMillis: Long,
)

@Entity(tableName = "reminder_history", indices = [Index(value = ["commitment_id", "created_at_utc_millis"])])
data class ReminderHistoryEntity(
    @ColumnInfo(name = "reminder_id")
    @PrimaryKey(autoGenerate = true) val reminderId: Long = 0,
    @ColumnInfo(name = "commitment_id")
    val commitmentId: String,
    @ColumnInfo(name = "action")
    val action: String,
    @ColumnInfo(name = "scheduled_at_utc_millis")
    val scheduledAtUtcMillis: Long?,
    @ColumnInfo(name = "detail")
    val detail: String?,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
)

@Entity(tableName = "habit", indices = [Index(value = ["state", "last_seen_utc_millis"])])
data class HabitEntity(
    @ColumnInfo(name = "habit_id")
    @PrimaryKey val habitId: String,
    @ColumnInfo(name = "category")
    val category: String,
    @ColumnInfo(name = "label")
    val label: String?,
    @ColumnInfo(name = "window_type")
    val windowType: String,
    @ColumnInfo(name = "base_confidence")
    val baseConfidence: Double,
    @ColumnInfo(name = "feedback_adjustment")
    val feedbackAdjustment: Double = 0.0,
    @ColumnInfo(name = "display_confidence")
    val displayConfidence: Double,
    @ColumnInfo(name = "hits")
    val hits: Int = 0,
    @ColumnInfo(name = "distinct_windows")
    val distinctWindows: Int = 0,
    @ColumnInfo(name = "first_seen_utc_millis")
    val firstSeenUtcMillis: Long?,
    @ColumnInfo(name = "last_seen_utc_millis")
    val lastSeenUtcMillis: Long?,
    @ColumnInfo(name = "state")
    val state: String,
    @ColumnInfo(name = "blocked_at_utc_millis")
    val blockedAtUtcMillis: Long?,
    @ColumnInfo(name = "explanation")
    val explanation: String?,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
    @ColumnInfo(name = "updated_at_utc_millis")
    val updatedAtUtcMillis: Long,
)

@Entity(
    tableName = "habit_observation",
    indices = [Index(value = ["habit_id", "window_start_utc_millis"], unique = true)],
)
data class HabitObservationEntity(
    @ColumnInfo(name = "observation_id")
    @PrimaryKey(autoGenerate = true) val observationId: Long = 0,
    @ColumnInfo(name = "habit_id")
    val habitId: String,
    @ColumnInfo(name = "window_start_utc_millis")
    val windowStartUtcMillis: Long,
    @ColumnInfo(name = "hit_count")
    val hitCount: Int = 1,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
)

@Entity(tableName = "contact_dossier")
data class ContactDossierEntity(
    @ColumnInfo(name = "contact_id")
    @PrimaryKey val contactId: String,
    @ColumnInfo(name = "contact_key_hash")
    val contactKeyHash: String,
    @ColumnInfo(name = "display_name")
    val displayName: String?,
    @ColumnInfo(name = "category")
    val category: String?,
    @ColumnInfo(name = "excluded")
    val excluded: Boolean = false,
    @ColumnInfo(name = "exclusion_reason")
    val exclusionReason: String?,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
    @ColumnInfo(name = "updated_at_utc_millis")
    val updatedAtUtcMillis: Long,
)

@Entity(
    tableName = "nudge_log",
    indices = [
        Index(value = ["created_at_utc_millis"]),
        Index(value = ["habit_id", "created_at_utc_millis"]),
        Index(value = ["category", "created_at_utc_millis"]),
    ],
)
data class NudgeLogEntity(
    @ColumnInfo(name = "nudge_id")
    @PrimaryKey(autoGenerate = true) val nudgeId: Long = 0,
    @ColumnInfo(name = "habit_id")
    val habitId: String?,
    @ColumnInfo(name = "category")
    val category: String,
    @ColumnInfo(name = "decision")
    val decision: String,
    @ColumnInfo(name = "suppression_reason")
    val suppressionReason: String?,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
)

@Entity(
    tableName = "debug_log",
    indices = [
        Index(value = ["created_at_utc_millis"]),
        Index(value = ["subsystem", "created_at_utc_millis"]),
        Index(value = ["level", "created_at_utc_millis"]),
    ],
)
data class DebugLogEntity(
    @ColumnInfo(name = "log_id")
    @PrimaryKey(autoGenerate = true) val logId: Long = 0,
    @ColumnInfo(name = "level")
    val level: String,
    @ColumnInfo(name = "subsystem")
    val subsystem: String,
    @ColumnInfo(name = "message")
    val message: String,
    @ColumnInfo(name = "trace_id")
    val traceId: String?,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
)

@Entity(
    tableName = "api_request_log",
    indices = [
        Index(value = ["created_at_utc_millis"]),
        Index(value = ["caller_package", "created_at_utc_millis"]),
        Index(value = ["endpoint", "status_code"]),
    ],
)
data class ApiRequestLogEntity(
    @ColumnInfo(name = "request_id")
    @PrimaryKey val requestId: String,
    @ColumnInfo(name = "caller_package")
    val callerPackage: String?,
    @ColumnInfo(name = "caller_cert_sha256")
    val callerCertSha256: String?,
    @ColumnInfo(name = "endpoint")
    val endpoint: String,
    @ColumnInfo(name = "method")
    val method: String,
    @ColumnInfo(name = "status_code")
    val statusCode: Int,
    @ColumnInfo(name = "bytes_in")
    val bytesIn: Int,
    @ColumnInfo(name = "bytes_out")
    val bytesOut: Int,
    @ColumnInfo(name = "latency_ms")
    val latencyMs: Long,
    @ColumnInfo(name = "error_code")
    val errorCode: String?,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
)

@Entity(tableName = "app_registration", indices = [Index(value = ["package_name"], unique = true)])
data class AppRegistrationEntity(
    @ColumnInfo(name = "registration_id")
    @PrimaryKey val registrationId: String,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "cert_sha256")
    val certSha256: String,
    @ColumnInfo(name = "app_label")
    val appLabel: String?,
    @ColumnInfo(name = "approved_at_utc_millis")
    val approvedAtUtcMillis: Long,
    @ColumnInfo(name = "revoked_at_utc_millis")
    val revokedAtUtcMillis: Long?,
    @ColumnInfo(name = "revoked_reason")
    val revokedReason: String?,
    @ColumnInfo(name = "is_active")
    val isActive: Boolean = true,
)

@Entity(tableName = "api_permission")
data class ApiPermissionEntity(
    @ColumnInfo(name = "permission_id")
    @PrimaryKey(autoGenerate = true) val permissionId: Long = 0,
    @ColumnInfo(name = "registration_id")
    val registrationId: String,
    @ColumnInfo(name = "permission")
    val permission: String,
    @ColumnInfo(name = "granted_at_utc_millis")
    val grantedAtUtcMillis: Long,
    @ColumnInfo(name = "revoked_at_utc_millis")
    val revokedAtUtcMillis: Long?,
)

@Entity(tableName = "model_metadata")
data class ModelMetadataEntity(
    @ColumnInfo(name = "model_id")
    @PrimaryKey val modelId: String,
    @ColumnInfo(name = "runtime")
    val runtime: String,
    @ColumnInfo(name = "version")
    val version: String,
    @ColumnInfo(name = "sha256")
    val sha256: String,
    @ColumnInfo(name = "licence")
    val licence: String?,
    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Long?,
    @ColumnInfo(name = "context_window")
    val contextWindow: Int?,
    @ColumnInfo(name = "loaded_at_utc_millis")
    val loadedAtUtcMillis: Long?,
    @ColumnInfo(name = "last_benchmark_json")
    val lastBenchmarkJson: String?,
    @ColumnInfo(name = "schema_valid_rate")
    val schemaValidRate: Double?,
    @ColumnInfo(name = "is_active")
    val isActive: Boolean = false,
)

@Entity(tableName = "backup_metadata", indices = [Index(value = ["created_at_utc_millis"])])
data class BackupMetadataEntity(
    @ColumnInfo(name = "backup_id")
    @PrimaryKey val backupId: String,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
    @ColumnInfo(name = "app_version")
    val appVersion: String,
    @ColumnInfo(name = "schema_version")
    val schemaVersion: Int,
    @ColumnInfo(name = "db_version")
    val dbVersion: Int,
    @ColumnInfo(name = "archive_sha256")
    val archiveSha256: String,
    @ColumnInfo(name = "entry_count")
    val entryCount: Int?,
    @ColumnInfo(name = "contains_financial")
    val containsFinancial: Boolean,
    @ColumnInfo(name = "destination_uri")
    val destinationUri: String?,
    @ColumnInfo(name = "verified_at_utc_millis")
    val verifiedAtUtcMillis: Long?,
)

@Entity(tableName = "health_heartbeat", indices = [Index(value = ["created_at_utc_millis"])])
data class HealthHeartbeatEntity(
    @ColumnInfo(name = "heartbeat_id")
    @PrimaryKey(autoGenerate = true) val heartbeatId: Long = 0,
    @ColumnInfo(name = "service_state")
    val serviceState: String,
    @ColumnInfo(name = "listener_state")
    val listenerState: String?,
    @ColumnInfo(name = "shizuku_state")
    val shizukuState: String?,
    @ColumnInfo(name = "api_state")
    val apiState: String?,
    @ColumnInfo(name = "ai_state")
    val aiState: String?,
    @ColumnInfo(name = "queue_depth")
    val queueDepth: Int = 0,
    @ColumnInfo(name = "created_at_utc_millis")
    val createdAtUtcMillis: Long,
)

@Entity(tableName = "rule_override")
data class RuleOverrideEntity(
    @ColumnInfo(name = "rule_id")
    @PrimaryKey val ruleId: String,
    @ColumnInfo(name = "ruleset")
    val ruleset: String,
    @ColumnInfo(name = "enabled")
    val enabled: Boolean,
    @ColumnInfo(name = "priority")
    val priority: Int?,
    @ColumnInfo(name = "actions_json")
    val actionsJson: String?,
    @ColumnInfo(name = "updated_at_utc_millis")
    val updatedAtUtcMillis: Long,
)

@Entity(tableName = "meta")
data class MetaEntity(
    @PrimaryKey @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "value") val value: String,
)
