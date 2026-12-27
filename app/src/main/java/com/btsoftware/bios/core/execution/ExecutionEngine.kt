package com.btsoftware.bios.core.execution

import android.content.Context
import com.btsoftware.bios.core.ai.AiGateway
import com.btsoftware.bios.core.ai.AiOutputValidator
import com.btsoftware.bios.core.ai.AiValidation
import com.btsoftware.bios.core.commitment.CommitmentManager
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.data.DebugLogEntity
import com.btsoftware.bios.core.data.HealthHeartbeatEntity
import com.btsoftware.bios.core.event.RawSensorEvent
import com.btsoftware.bios.core.event.SourceType
import com.btsoftware.bios.core.ingest.IngestController
import com.btsoftware.bios.core.ledger.LedgerClassifier
import com.btsoftware.bios.core.ledger.LedgerRepository
import com.btsoftware.bios.core.learning.LearningEngine
import com.btsoftware.bios.core.offline.OfflineEngine
import com.btsoftware.bios.core.rules.NotificationSourceRepository
import com.btsoftware.bios.core.rules.Rule
import com.btsoftware.bios.core.rules.RuleAction
import com.btsoftware.bios.core.rules.RuleDecision
import com.btsoftware.bios.core.rules.RuleEvaluator
import com.btsoftware.bios.core.rules.RuleStore
import com.btsoftware.bios.core.rules.AiTask
import com.btsoftware.bios.core.retention.RetentionManager
import com.btsoftware.bios.service.ExecutionScheduler
import com.btsoftware.bios.service.NotificationHelper
import com.btsoftware.bios.service.WatchdogWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.Executors

/**
 * Single-threaded execution pipeline. Ingest is durable before rules run;
 * processing failures stay in the queue and are visible in Health/Events.
 */
class ExecutionEngine(
    private val context: Context,
    private val db: AppDatabase,
    private val appScope: CoroutineScope,
    private val ruleStore: RuleStore,
    private val sources: NotificationSourceRepository,
    private val offline: OfflineEngine,
    private val ledger: LedgerRepository,
    private val commitments: CommitmentManager,
    private val learning: LearningEngine,
    private val notifications: NotificationHelper,
    private val scheduler: ExecutionScheduler,
    private val ai: AiGateway,
) {
    private val workerDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "btbios-execution").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val mutex = Mutex()
    private val retention = RetentionManager(db)

    /** Fire-and-forget ingress for Android callbacks. */
    fun submit(event: RawSensorEvent) {
        appScope.launch(workerDispatcher) {
            try {
                submitAndWait(event)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                // Native/database linkage errors are runtime failures too; keep
                // them in the durable diagnostic path instead of crashing.
                log("ERROR", "ingest", (error.message ?: error.javaClass.simpleName).take(300), event.eventId)
            }
        }
    }

    /** Durable ingress plus processing; returns the actual ingest result. */
    suspend fun submitAndWait(event: RawSensorEvent): IngestController.Result = mutex.withLock {
        val bounded = event.bounded()
        val acceptance = offline.accept(bounded)
        when (val result = acceptance.ingest) {
            is IngestController.Result.Accepted -> {
                process(bounded, acceptance.decision)
                result
            }
            is IngestController.Result.Duplicate -> {
                log("INFO", "ingest", "Duplicate suppressed: ${event.eventId}")
                result
            }
            is IngestController.Result.Rejected -> {
                log("WARN", "ingest", result.reason, event.eventId)
                result
            }
        }
    }

    /** Replays durable work after process death/boot; bounded to 100 items. */
    suspend fun resume() = mutex.withLock { resumeLocked() }

    private suspend fun process(event: RawSensorEvent, knownDecision: RuleDecision?) {
        try {
            val started = db.processingQueueDao().markProcessingByEvent(
                event.eventId,
                System.currentTimeMillis(),
            )
            if (started == 0) {
                val item = db.processingQueueDao().byEvent(event.eventId)
                when {
                    item == null -> {
                        val reason = "Event has no processing-queue row; manual reconciliation required"
                        log("ERROR", "execution", reason, event.eventId)
                        notifications.showHud("BT BIOS manual review", reason)
                    }
                    item.state == "DONE" || item.state == "TERMINAL_FAILED" -> return
                    item.attempts >= item.maxAttempts ->
                        failTerminal(event, "Retry limit exhausted; manual review required")
                }
                return
            }
            val decision = knownDecision ?: offline.evaluate(event)
            when (decision) {
                is RuleDecision.Resolved -> {
                    val rules = listOf(decision.rule) + decision.additionalRules
                    rules.forEach { rule -> rule.actions.forEach { apply(it, rule, event) } }
                    // Deterministic work wins. AI is considered only by the
                    // DeferredToAi branch when no deterministic match exists.
                    db.processingQueueDao().markDoneByEvent(
                        event.eventId,
                        System.currentTimeMillis(),
                    )
                }
                RuleDecision.NoMatch ->
                    db.processingQueueDao().markDoneByEvent(event.eventId, System.currentTimeMillis())
                is RuleDecision.NeedsReview -> {
                    val posted = notifications.showHud("BT BIOS review", decision.reason.take(500))
                    log("INFO", "rules", decision.reason, event.eventId)
                    if (posted) {
                        db.processingQueueDao().markDoneByEvent(event.eventId, System.currentTimeMillis())
                    } else {
                        db.processingQueueDao().markFailedByEvent(
                            event.eventId,
                            "Review notification could not be posted; granting notifications and retrying",
                            System.currentTimeMillis(),
                        )
                    }
                }
                is RuleDecision.DeferredToAi -> {
                    when (val outcome = deferToAi(decision.task, event)) {
                        is AiDeferOutcome.Completed ->
                            db.processingQueueDao().markDoneByEvent(
                                event.eventId,
                                System.currentTimeMillis(),
                            )
                        is AiDeferOutcome.Retry -> defer(event, outcome.reason)
                        is AiDeferOutcome.Invalid -> failTerminal(event, outcome.reason)
                    }
                }
            }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException || e is OutOfMemoryError) throw e
            val message = (e.message ?: e.javaClass.simpleName).take(500)
            try {
                val item = db.processingQueueDao().byEvent(event.eventId)
                if (item != null && item.attempts >= item.maxAttempts) {
                    failTerminal(event, "$message; retry limit exhausted")
                } else {
                    db.processingQueueDao().markFailedByEvent(
                        event.eventId,
                        message,
                        System.currentTimeMillis(),
                    )
                }
            } catch (nested: Throwable) {
                if (nested is kotlinx.coroutines.CancellationException || nested is OutOfMemoryError) throw nested
                log("ERROR", "execution", "Could not record processing failure: ${nested.message}", event.eventId)
            }
            log("ERROR", "execution", message, event.eventId)
        }
    }

    private suspend fun defer(event: RawSensorEvent, reason: String) {
        val item = db.processingQueueDao().byEvent(event.eventId)
        if (item == null) {
            failTerminal(event, "Cannot defer an event without a queue row")
            return
        }
        if (item.attempts >= item.maxAttempts) {
            failTerminal(event, "$reason; retry limit exhausted")
            return
        }
        val retryAt = System.currentTimeMillis() + AI_RETRY_DELAY_MS
        db.processingQueueDao().markDeferredByEvent(
            event.eventId,
            reason.take(500),
            System.currentTimeMillis(),
            retryAt,
        )
        log("WARN", "ai", reason.take(300), event.eventId)
    }

    private suspend fun failTerminal(event: RawSensorEvent, reason: String) =
        failTerminal(event.eventId, reason)

    private suspend fun failTerminal(eventId: String, reason: String) {
        val bounded = reason.take(500)
        db.processingQueueDao().markFailedTerminalByEvent(
            eventId,
            bounded,
            System.currentTimeMillis(),
        )
        log("ERROR", "execution", bounded, eventId)
        notifications.showHud("BT BIOS manual review", bounded)
    }

    private suspend fun apply(action: RuleAction, rule: Rule, event: RawSensorEvent) {
        when (action.type) {
            "ledger_entry" -> {
                val captures = RuleEvaluator.captures(rule, event)
                val classification = LedgerClassifier.classify(event, action, captures, rule)
                val result = if (classification.state == "REVERSED") {
                    val original = ledger.findByReference(classification.provider, classification.reference)
                    if (original != null) {
                        ledger.applyReversal(original.entryId, classification, event)
                    } else {
                        // Preserve an unlinked reversal for review; never invent
                        // an original transaction or mark one reversed.
                        ledger.save(
                            classification.copy(
                                // Use the same event-scoped key as applyReversal so a
                            // later linked reversal updates this row instead of inserting another.
                            dedupeHash = classification.dedupeHash + "|reversal:" + event.eventId,
                            ),
                            event,
                        )
                    }
                } else {
                    ledger.save(classification, event)
                }
                if (result is LedgerRepository.SaveResult.Failed) error(result.reason)
            }
            "commitment_create" -> createFromRule(action, rule, event)
            "habit_signal", "noop_learn" -> {
                val category = action.category ?: if (action.type == "habit_signal") "app_usage" else "learning_signal"
                learning.recordSignal(
                    event,
                    category,
                    if (event.sourceType == SourceType.CALL) "WEEKLY" else "DAILY",
                    action.weight ?: 1,
                )
                log(
                    "INFO",
                    "learning",
                    "Recorded metadata-only signal category=$category",
                    event.eventId,
                )
            }
            "notification_hud" -> {
                val posted = notifications.showHud(
                    (action.title ?: action.args["title"] ?: "BT BIOS review").take(100),
                    (action.body ?: action.args["message"] ?: "A user review is required").take(500),
                )
                if (!posted) error("HUD notification could not be posted; event remains queued")
            }
            "bt_intent" -> error("BT intent actions are disabled until an explicit permissioned executor exists")
            // Dynamic privileged commands are rejected by RuleStore as well.
            "shizuku_exec" -> error("Dynamic privileged actions are disabled")
            else -> error("Unknown or disabled rule action: ${action.type}")
        }
    }

    private suspend fun createFromRule(action: RuleAction, rule: Rule, event: RawSensorEvent) {
        val captures = RuleEvaluator.captures(rule, event)
        val who = action.whoGroup?.let { captures.getOrNull(it) }
            ?: event.senderDisplay ?: event.sourcePackage ?: "Unspecified"
        val what = action.whatGroup?.let { captures.getOrNull(it) }
            ?: event.body?.take(280) ?: "Review required"
        val dueText = action.dueGroup?.let { captures.getOrNull(it) }
        val due = DueDateParser.parse(dueText, event.eventTimeUtcMillis, ZoneId.systemDefault())
            ?: (event.eventTimeUtcMillis + 24 * 60 * 60 * 1000L)
        commitments.create(
            who = who.take(80),
            what = what.take(280),
            dueAtUtcMillis = due,
            sourceType = "RULE",
            sourceId = rule.ruleId,
            sourceAttribution = "rule:${rule.ruleId}; due default/ambiguous values require user review",
        )
        scheduler.scheduleNext()
    }

    private sealed interface AiDeferOutcome {
        data object Completed : AiDeferOutcome
        data class Retry(val reason: String) : AiDeferOutcome
        data class Invalid(val reason: String) : AiDeferOutcome
    }

    private suspend fun deferToAi(task: AiTask, event: RawSensorEvent): AiDeferOutcome {
        if (task.kind != "commitment") {
            return AiDeferOutcome.Invalid("Unsupported AI task '${task.kind}'; deterministic review required")
        }
        if (!ai.available) {
            return AiDeferOutcome.Retry("AI unavailable; deferred work remains queued for a later retry")
        }
        val first = ai.ask(
            task.promptContext,
            maxOutputTokens = task.maxOutputTokens.coerceIn(1, 256),
        )
        if (first.isFailure) {
            return AiDeferOutcome.Retry(first.exceptionOrNull()?.message?.take(300) ?: "AI request failed")
        }
        val verifiedPackages = sources.resolvedSources(sources.load()).keys
        val firstValidation = validateAi(first.getOrThrow(), verifiedPackages, event)
        if (firstValidation is AiValidation.Valid) {
            return createAiCommitment(firstValidation.draft, event)
        }

        // One stricter retry for malformed/schema-invalid output, not for a
        // temporary runtime failure. A second invalid result becomes visible
        // manual-review work instead of being silently discarded.
        val retryPrompt = task.promptContext +
            "\nReturn exactly the required JSON object; no prose or markdown."
        val second = ai.ask(
            retryPrompt,
            maxOutputTokens = task.maxOutputTokens.coerceIn(1, 128),
        )
        if (second.isFailure) {
            return AiDeferOutcome.Retry(second.exceptionOrNull()?.message?.take(300) ?: "AI retry failed")
        }
        val secondValidation = validateAi(second.getOrThrow(), verifiedPackages, event)
        return when (secondValidation) {
            is AiValidation.Valid -> createAiCommitment(secondValidation.draft, event)
            is AiValidation.Invalid ->
                AiDeferOutcome.Invalid("AI output failed validation after one retry: ${secondValidation.reason}")
        }
    }

    private fun validateAi(
        output: String,
        verifiedPackages: Set<String>,
        event: RawSensorEvent,
    ): AiValidation = AiOutputValidator.validateCommitment(
        output,
        verifiedPackages = verifiedPackages,
        expectedSource = event.sourcePackage,
        nowUtcMillis = System.currentTimeMillis(),
    )

    private suspend fun createAiCommitment(
        draft: com.btsoftware.bios.core.ai.AiCommitmentDraft,
        event: RawSensorEvent,
    ): AiDeferOutcome {
        val due = try {
            OffsetDateTime.parse(draft.dueAt).toInstant().toEpochMilli()
        } catch (_: Exception) {
            return AiDeferOutcome.Invalid("AI due_at could not be parsed")
        }
        commitments.create(
            who = draft.who,
            what = draft.what,
            dueAtUtcMillis = due,
            sourceType = "AI",
            sourceId = event.eventId,
            sourceAttribution = "AI output validated as a Pending draft; source=${draft.source}",
        )
        scheduler.scheduleNext()
        return AiDeferOutcome.Completed
    }

    suspend fun handleAlarm() = mutex.withLock {
        notifyDueCommitments()
        scheduler.scheduleNext()
    }

    private suspend fun notifyDueCommitments() {
        commitments.processDue().forEach { item ->
            if (notifications.showReminder(item)) {
                commitments.markReminderNotified(item.commitmentId)
            } else {
                log(
                    "WARN",
                    "reminder",
                    "Notification was not posted; commitment remains pending delivery: ${item.commitmentId}",
                    item.commitmentId,
                )
            }
        }
    }

    suspend fun onRecovery() = mutex.withLock {
        recoveryStep("rules") {
            ruleStore.reload(db.ruleOverrideDao().all()).onFailure { throw it }
        }
        recoveryStep("commitments") {
            db.commitmentDao().resetFutureReminderFlags(System.currentTimeMillis())
        }
        recoveryStep("learning") { learning.refreshAll() }
        recoveryStep("retention") { retention.run() }
        recoveryStep("reminders") { notifyDueCommitments() }
        recoveryStep("scheduler") { scheduler.scheduleNext() }
        // Replay is independent of optional maintenance failures.
        recoveryStep("replay") { resumeLocked() }
        recoveryStep("watchdog") { WatchdogWorker.enqueue(context) }
        recoveryStep("heartbeat") { heartbeat("RECOVERED") }
    }

    suspend fun onWatchdog() = mutex.withLock {
        recoveryStep("heartbeat") { heartbeat("WATCHDOG") }
        recoveryStep("learning") { learning.refreshAll() }
        recoveryStep("retention") { retention.run() }
        recoveryStep("reminders") { notifyDueCommitments() }
        recoveryStep("scheduler") { scheduler.scheduleNext() }
        recoveryStep("replay") { resumeLocked() }
    }

    private suspend fun recoveryStep(name: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (e is OutOfMemoryError) throw e
            log("ERROR", "recovery:$name", (e.message ?: e.javaClass.simpleName).take(500))
        }
    }

    private suspend fun resumeLocked() {
        val items = db.processingQueueDao().recoverableDue(System.currentTimeMillis(), 100)
        items.forEach { item ->
            val stored = db.eventDao().byId(item.eventId)
            if (stored == null) {
                failTerminal(item.eventId, "Durable event row is missing; manual reconciliation required")
                return@forEach
            }
            val event = restoreEvent(stored.eventId, stored.idempotencyKey, stored.sourceType)
            if (event == null) {
                failTerminal(
                    item.eventId,
                    "Durable event payload is missing or unreadable; manual reconciliation required",
                )
                return@forEach
            }
            process(event, null)
        }
    }

    suspend fun onListenerBound() {
        setListenerState("BOUND")
        heartbeat("LISTENER_BOUND")
        resume()
    }

    suspend fun onListenerDisconnected() {
        setListenerState("DISCONNECTED")
        heartbeat("LISTENER_DISCONNECTED")
        log("WARN", "sensor", "Notification listener disconnected; recovery required")
    }

    suspend fun onListenerRecoveryRequested() {
        setListenerState("RECOVERY_REQUESTED")
        log("INFO", "sensor", "Notification listener unbind/rebind requested")
    }

    suspend fun createCommitment(who: String, what: String, dueAtUtcMillis: Long) {
        commitments.create(who, what, dueAtUtcMillis, sourceType = "MANUAL")
        scheduler.scheduleNext()
    }

    suspend fun confirmCommitment(id: String) {
        if (commitments.confirm(id)) scheduler.scheduleNext()
    }

    suspend fun completeCommitment(id: String): Boolean {
        val changed = commitments.complete(id)
        if (changed) scheduler.scheduleNext()
        return changed
    }

    suspend fun skipCommitment(id: String): Boolean {
        val changed = commitments.skip(id)
        if (changed) scheduler.scheduleNext()
        return changed
    }

    suspend fun snoozeCommitment(id: String, dueAtUtcMillis: Long): Boolean {
        val changed = commitments.snooze(id, dueAtUtcMillis)
        if (changed) scheduler.scheduleNext()
        return changed
    }

    suspend fun rescheduleCommitment(id: String, dueAtUtcMillis: Long) {
        if (commitments.reschedule(id, dueAtUtcMillis)) scheduler.scheduleNext()
    }

    private suspend fun restoreEvent(
        eventId: String,
        idempotencyKey: String,
        sourceType: String,
    ): RawSensorEvent? {
        val stored = db.eventDao().byId(eventId) ?: return null
        val raw = db.rawNotificationDao().byEventId(eventId) ?: return null
        val extras = runCatching { JSONObject(raw.extrasJson) }.getOrNull() ?: return null
        val body = if (extras.has("body") && !extras.isNull("body")) {
            extras.optString("body").take(4_096)
        } else {
            null
        }
        return RawSensorEvent(
            eventId = stored.eventId,
            idempotencyKey = idempotencyKey,
            sourceType = runCatching { SourceType.valueOf(sourceType) }.getOrDefault(SourceType.SYSTEM),
            sourcePackage = stored.sourcePackage,
            senderKey = stored.sourceSenderKey,
            senderDisplay = stored.sourceSenderDisplay,
            title = stored.title,
            body = body,
            eventTimeUtcMillis = stored.eventTimeUtcMillis,
            ingestTimeUtcMillis = stored.ingestTimeUtcMillis,
            truncated = stored.truncated,
            rawExtras = extras.keys().asSequence().mapNotNull { key ->
                if (extras.isNull(key)) null else key to extras.optString(key)
            }.toMap(),
        )
    }

    private suspend fun heartbeat(state: String) {
        val prefs = context.getSharedPreferences("btbios_health", Context.MODE_PRIVATE)
        db.healthHeartbeatDao().insert(
            HealthHeartbeatEntity(
                serviceState = state,
                listenerState = prefs.getString("listener", "UNKNOWN"),
                shizukuState = if (runCatching { Class.forName("rikka.shizuku.Shizuku") }.isSuccess) {
                    "OPTIONAL"
                } else {
                    "UNAVAILABLE"
                },
                apiState = prefs.getString("api", "STOPPED"),
                aiState = if (ai.available) "LOADED" else "NOOP",
                queueDepth = db.processingQueueDao().recoverableCount(),
                createdAtUtcMillis = System.currentTimeMillis(),
            )
        )
    }

    private fun setListenerState(state: String) {
        context.getSharedPreferences("btbios_health", Context.MODE_PRIVATE).edit()
            .putString("listener", state).apply()
    }

    private suspend fun log(
        level: String,
        subsystem: String,
        message: String,
        traceId: String? = null,
    ) {
        runCatching {
            db.debugLogDao().insert(
                DebugLogEntity(
                    level = level.take(20),
                    subsystem = subsystem.take(80),
                    // Do not include raw notification/AI payloads in diagnostics.
                    message = message.take(500),
                    traceId = traceId,
                    createdAtUtcMillis = System.currentTimeMillis(),
                )
            )
        }
    }

    companion object {
        const val AI_RETRY_DELAY_MS = 5 * 60_000L
    }
}

/** Small deterministic due-date parser; ambiguous numeric dates stay Pending. */
object DueDateParser {
    fun parse(text: String?, nowUtcMillis: Long, zone: ZoneId): Long? {
        if (text.isNullOrBlank()) return null
        val now = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowUtcMillis), zone)
        val value = text.lowercase().trim()
        val candidate = when (value) {
            "today" -> now.toLocalDate().atTime(18, 0).atZone(zone)
            "tomorrow" -> now.toLocalDate().plusDays(1).atTime(18, 0).atZone(zone)
            else -> return parseDate(value, now, zone)
        }
        return candidate.toInstant().toEpochMilli()
    }

    private fun parseDate(value: String, now: ZonedDateTime, zone: ZoneId): Long? {
        val weekdays = mapOf(
            "monday" to java.time.DayOfWeek.MONDAY,
            "tuesday" to java.time.DayOfWeek.TUESDAY,
            "wednesday" to java.time.DayOfWeek.WEDNESDAY,
            "thursday" to java.time.DayOfWeek.THURSDAY,
            "friday" to java.time.DayOfWeek.FRIDAY,
            "saturday" to java.time.DayOfWeek.SATURDAY,
            "sunday" to java.time.DayOfWeek.SUNDAY,
        )
        weekdays[value]?.let { day ->
            var days = (day.value - now.dayOfWeek.value + 7) % 7
            if (days == 0) days = 7
            return now.toLocalDate().plusDays(days.toLong()).atTime(18, 0)
                .atZone(zone).toInstant().toEpochMilli()
        }

        // RFC-3339/local ISO values are accepted without guessing a locale.
        try {
            return OffsetDateTime.parse(value, java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                .toInstant().toEpochMilli()
        } catch (_: Exception) {
            // Try a local ISO date below.
        }
        try {
            return java.time.LocalDate.parse(value).atTime(18, 0).atZone(zone)
                .toInstant().toEpochMilli()
        } catch (_: Exception) {
            // Numeric dates are handled only when one component disambiguates them.
        }

        val match = Regex("(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{2,4}))?").find(value) ?: return null
        val first = match.groupValues[1].toInt()
        val second = match.groupValues[2].toInt()
        val year = match.groupValues[3].ifBlank { now.year.toString() }.toInt()
        val (day, month) = when {
            first > 12 && second in 1..12 -> first to second
            second > 12 && first in 1..12 -> second to first
            else -> return null
        }
        return try {
            java.time.LocalDate.of(if (year < 100) 2000 + year else year, month, day)
                .atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }
}
