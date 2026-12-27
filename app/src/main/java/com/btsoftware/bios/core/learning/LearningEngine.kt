package com.btsoftware.bios.core.learning

import androidx.room.withTransaction
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.data.HabitEntity
import com.btsoftware.bios.core.data.HabitObservationEntity
import com.btsoftware.bios.core.data.MetaEntity
import com.btsoftware.bios.core.data.NudgeLogEntity
import com.btsoftware.bios.core.event.RawSensorEvent
import java.time.ZoneId
import java.util.UUID

/**
 * Private, metadata-only learning engine. It never reads message bodies,
 * titles, or contact names for a learning signal.
 */
class LearningEngine(private val db: AppDatabase) {

    data class NudgeDecision(val show: Boolean, val reason: String)

    suspend fun recordSignal(
        event: RawSensorEvent,
        category: String,
        windowType: String = "DAILY",
        weight: Int = 1,
    ) {
        require(weight in 1..100) { "Learning weight must be in 1..100" }
        val safeCategory = category.take(80).ifBlank { "unspecified" }
        val normalizedWindow = when (windowType.uppercase()) {
            "DAILY" -> "DAILY"
            "WEEKLY", "8_WEEK" -> "WEEKLY"
            else -> return
        }
        val habitId = habitIdentifier(safeCategory, normalizedWindow)
        val tombstoneKey = "habit_tombstone:$habitId"
        // The same event may legitimately feed more than one metadata category.
        // Scope dedupe to the habit as well as the event; a marker for one
        // category must never suppress another category's observation.
        val dedupeKey = "learning_seen:$habitId:$normalizedWindow:${event.idempotencyKey}"

        // The dedupe marker, observation, and habit update commit together.
        // OnConflictStrategy.IGNORE makes the marker an atomic compare-and-set.
        db.withTransaction {
            val existing = db.habitDao().byId(habitId)
            if (existing?.state in setOf("BLOCKED", "SUPPRESSED") ||
                db.metaDao().value(tombstoneKey) != null
            ) return@withTransaction
            if (db.metaDao().putIfAbsent(MetaEntity(dedupeKey, event.eventId)) < 0) {
                return@withTransaction
            }

            val now = event.eventTimeUtcMillis
            val zone = ZoneId.systemDefault()
            val window = LearningMath.windowStart(now, normalizedWindow, zone)
            val observation = db.habitDao().observation(habitId, window)
            if (observation == null) {
                db.habitDao().insertObservation(
                    HabitObservationEntity(
                        habitId = habitId,
                        windowStartUtcMillis = window,
                        hitCount = weight,
                        createdAtUtcMillis = System.currentTimeMillis(),
                    )
                )
            } else {
                db.habitDao().incrementObservation(observation.observationId, weight)
            }
            val created = System.currentTimeMillis()
            val habit = existing ?: HabitEntity(
                habitId = habitId,
                category = safeCategory,
                label = null,
                windowType = normalizedWindow,
                baseConfidence = 0.0,
                feedbackAdjustment = 0.0,
                displayConfidence = 0.0,
                hits = 0,
                distinctWindows = 0,
                firstSeenUtcMillis = now,
                lastSeenUtcMillis = now,
                state = "LEARNING",
                blockedAtUtcMillis = null,
                explanation = "Cold start; observation windows are being collected.",
                createdAtUtcMillis = created,
                updatedAtUtcMillis = created,
            )
            db.habitDao().upsert(
                habit.copy(
                    firstSeenUtcMillis = habit.firstSeenUtcMillis ?: now,
                    lastSeenUtcMillis = maxOf(habit.lastSeenUtcMillis ?: now, now),
                    updatedAtUtcMillis = System.currentTimeMillis(),
                )
            )
            refreshHabit(habitId, now)
        }
    }

    suspend fun refreshAll(now: Long = System.currentTimeMillis()) {
        refreshHabits(now)
        // Retention is owned by RetentionManager; refreshing a model must not
        // shorten the documented 180-day observation retention window.
    }

    suspend fun refreshHabits(now: Long = System.currentTimeMillis()) {
        val habits = db.habitDao().snapshot()
        habits.forEach { refreshHabit(it.habitId, now) }
    }

    suspend fun refreshHabit(habitId: String, now: Long = System.currentTimeMillis()) {
        val habit = db.habitDao().byId(habitId) ?: return
        val tombstoneKey = "habit_tombstone:$habitId"
        if (habit.state in setOf("BLOCKED", "SUPPRESSED") || db.metaDao().value(tombstoneKey) != null) return
        val zone = ZoneId.systemDefault()
        ensureObservationWindows(habit, now, zone)

        val weekly = habit.windowType.uppercase() in setOf("WEEKLY", "8_WEEK")
        val maxWindows = if (weekly) 8 else 30
        val currentWindow = LearningMath.windowStart(now, habit.windowType, zone)
        var lowerWindow = currentWindow
        repeat(maxWindows - 1) {
            lowerWindow = LearningMath.previousWindow(lowerWindow, habit.windowType, zone)
        }
        val firstWindow = habit.firstSeenUtcMillis?.let {
            LearningMath.windowStart(it, habit.windowType, zone)
        }
        if (firstWindow != null && firstWindow > lowerWindow) lowerWindow = firstWindow
        // Scoring uses only the configured rolling window. Older observations
        // remain available to retention/audit until RetentionManager purges them.
        val observations = db.habitDao().observations(habitId, 256).filter {
            it.windowStartUtcMillis in lowerWindow..currentWindow
        }
        // Daily promotion is based on the latest seven distinct days; the
        // 30-day history remains available for explanations and retention.
        var scoringLower = if (weekly) lowerWindow else currentWindow
        if (!weekly) repeat(6) {
            scoringLower = LearningMath.previousWindow(scoringLower, habit.windowType, zone)
        }
        if (scoringLower < lowerWindow) scoringLower = lowerWindow
        val scoring = observations.filter { it.windowStartUtcMillis >= scoringLower }
        val hitWindows = scoring.filter { it.hitCount > 0 }
        val base = LearningMath.wilsonLowerBound(hitWindows.size, scoring.size)
        val canPromote = LearningMath.canPromote(
            LearningMath.PromotionInput(
                windowType = habit.windowType,
                hits = hitWindows.size,
                observationWindows = scoring.size,
                distinctHitWindows = hitWindows.size,
                baseConfidence = base,
                firstSeenUtcMillis = habit.firstSeenUtcMillis,
                nowUtcMillis = now,
                recentHits = hitWindows.size,
                zone = zone,
            )
        )
        val state = if (canPromote) "PROMOTED" else "LEARNING"
        val explanation = buildString {
            append("Window=").append(habit.windowType)
            append("; retained_observation_windows=").append(observations.size)
            append("; scoring_windows=").append(scoring.size)
            append("; hit_windows=").append(hitWindows.size)
            append("; Wilson_z=1.96; base=").append(String.format("%.3f", base))
            append("; feedback_is_display_only=true")
        }
        db.habitDao().upsert(
            habit.copy(
                baseConfidence = base,
                displayConfidence = LearningMath.displayConfidence(base, habit.feedbackAdjustment),
                hits = hitWindows.size,
                distinctWindows = hitWindows.size,
                state = state,
                explanation = explanation,
                updatedAtUtcMillis = System.currentTimeMillis(),
            )
        )
    }

    private suspend fun ensureObservationWindows(habit: HabitEntity, now: Long, zone: ZoneId) {
        val first = habit.firstSeenUtcMillis ?: return
        val windowType = habit.windowType
        val weekly = windowType.uppercase() in setOf("WEEKLY", "8_WEEK")
        val maxWindows = if (weekly) 8 else 30
        val current = LearningMath.windowStart(now, windowType, zone)
        var lower = current
        repeat(maxWindows - 1) {
            lower = LearningMath.previousWindow(lower, windowType, zone)
        }
        val firstWindow = LearningMath.windowStart(first, windowType, zone)
        if (firstWindow > lower) lower = firstWindow
        var cursor = lower
        while (cursor <= current) {
            if (db.habitDao().observation(habit.habitId, cursor) == null) {
                db.habitDao().insertObservation(
                    HabitObservationEntity(
                        habitId = habit.habitId,
                        windowStartUtcMillis = cursor,
                        hitCount = 0,
                        createdAtUtcMillis = System.currentTimeMillis(),
                    )
                )
            }
            cursor = LearningMath.nextWindow(cursor, windowType, zone)
        }
    }

    suspend fun recordFeedback(habitId: String, action: String): Boolean = db.withTransaction {
        val habit = db.habitDao().byId(habitId) ?: return@withTransaction false
        if (!LearningMath.isKnownFeedbackAction(action)) return@withTransaction false
        val adjustment = LearningMath.clampFeedback(habit.feedbackAdjustment + LearningMath.feedbackFor(action))
        val updated = habit.copy(
            feedbackAdjustment = adjustment,
            displayConfidence = LearningMath.displayConfidence(habit.baseConfidence, adjustment),
            state = if (action.equals("FALSE_POSITIVE", true)) "SUPPRESSED" else habit.state,
            blockedAtUtcMillis = if (action.equals("FALSE_POSITIVE", true)) System.currentTimeMillis() else habit.blockedAtUtcMillis,
            updatedAtUtcMillis = System.currentTimeMillis(),
        )
        db.habitDao().upsert(updated)
        db.nudgeLogDao().insert(
            NudgeLogEntity(
                habitId = habitId,
                category = habit.category,
                decision = "FEEDBACK_" + action.uppercase(),
                suppressionReason = if (action.equals("FALSE_POSITIVE", true)) "User reported false positive" else null,
                createdAtUtcMillis = System.currentTimeMillis(),
            )
        )
        true
    }

    suspend fun stopTracking(habitId: String): Boolean = db.withTransaction {
        val habit = db.habitDao().byId(habitId) ?: return@withTransaction false
        val now = System.currentTimeMillis()
        db.metaDao().put(MetaEntity("habit_tombstone:$habitId", now.toString()))
        db.habitDao().upsert(
            habit.copy(
                state = "BLOCKED",
                blockedAtUtcMillis = now,
                explanation = "Tracking stopped by user; permanent tombstone blocks relearning until explicitly re-enabled.",
                updatedAtUtcMillis = now,
            )
        )
        true
    }

    suspend fun reenableTracking(habitId: String): Boolean = db.withTransaction {
        val habit = db.habitDao().byId(habitId) ?: return@withTransaction false
        db.metaDao().delete("habit_tombstone:$habitId")
        db.habitDao().upsert(habit.copy(state = "LEARNING", blockedAtUtcMillis = null, updatedAtUtcMillis = System.currentTimeMillis()))
        true
    }

    suspend fun evaluateNudge(habitId: String, now: Long = System.currentTimeMillis()): NudgeDecision =
        db.withTransaction {
            val habit = db.habitDao().byId(habitId)
                ?: return@withTransaction NudgeDecision(false, "unknown habit")
            if (habit.state != "PROMOTED") {
                return@withTransaction NudgeDecision(false, "not promoted")
            }
            // The limit is per habit/window, not across every window type for
            // the same category. The check and insert share one transaction.
            val shown = db.nudgeLogDao().shownSinceHabit(
                habitId,
                now - 24 * 60 * 60 * 1000L,
            )
            if (shown >= 2) return@withTransaction NudgeDecision(false, "daily nudge limit")
            db.nudgeLogDao().insert(
                NudgeLogEntity(
                    habitId = habitId,
                    category = habit.category,
                    decision = "SHOWN",
                    suppressionReason = null,
                    createdAtUtcMillis = now,
                )
            )
            NudgeDecision(true, habit.explanation ?: "promoted habit")
        }

    fun habits() = db.habitDao().all()

    companion object {
        /** Stable, non-reversible category/window id; no message content is hashed. */
        fun habitIdentifier(category: String, windowType: String): String =
            categoryId(category + "|" + windowType.uppercase())

        fun categoryId(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
