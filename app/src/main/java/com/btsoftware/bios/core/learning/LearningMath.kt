package com.btsoftware.bios.core.learning

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.sqrt

/** Pure statistical/window functions; no Android or database dependency. */
object LearningMath {
    const val Z = 1.96
    const val MIN_FEEDBACK = -0.30
    const val MAX_FEEDBACK = 0.30
    const val DAILY_PROMOTION = 0.55
    const val WEEKLY_PROMOTION = 0.50
    private val DAY_BOUNDARY: LocalTime = LocalTime.of(4, 0)

    /** Wilson lower bound for hits/n. n is distinct observation windows. */
    fun wilsonLowerBound(hits: Int, n: Int, z: Double = Z): Double {
        if (n <= 0) return 0.0
        val safeHits = hits.coerceIn(0, n)
        val p = safeHits.toDouble() / n
        val z2 = z * z
        val denominator = 1.0 + z2 / n
        val centre = p + z2 / (2.0 * n)
        val margin = z * sqrt(p * (1.0 - p) / n + z2 / (4.0 * n * n))
        return ((centre - margin) / denominator).coerceIn(0.0, 1.0)
    }

    fun clampFeedback(value: Double): Double = value.coerceIn(MIN_FEEDBACK, MAX_FEEDBACK)

    fun displayConfidence(base: Double, adjustment: Double): Double =
        (base + clampFeedback(adjustment)).coerceIn(0.0, 1.0)

    /** Start of the local observation window, using the 04:00 day boundary. */
    fun windowStart(timestampUtcMillis: Long, windowType: String, zone: ZoneId): Long {
        val dateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(timestampUtcMillis), zone)
        val candidate = LocalDateTime.of(dateTime.toLocalDate(), DAY_BOUNDARY)
        val start = when (windowType.uppercase()) {
            "WEEKLY", "8_WEEK" -> {
                val monday = LocalDateTime.of(dateTime.toLocalDate().with(DayOfWeek.MONDAY), DAY_BOUNDARY)
                if (dateTime.isBefore(monday)) monday.minusWeeks(1) else monday
            }
            else -> if (dateTime.isBefore(candidate)) candidate.minusDays(1) else candidate
        }
        return start.atZone(zone).toInstant().toEpochMilli()
    }

    fun nextWindow(startUtcMillis: Long, windowType: String, zone: ZoneId): Long {
        val start = LocalDateTime.ofInstant(Instant.ofEpochMilli(startUtcMillis), zone)
        val next = if (isWeekly(windowType)) start.plusWeeks(1) else start.plusDays(1)
        return next.atZone(zone).toInstant().toEpochMilli()
    }

    fun previousWindow(startUtcMillis: Long, windowType: String, zone: ZoneId): Long {
        val start = LocalDateTime.ofInstant(Instant.ofEpochMilli(startUtcMillis), zone)
        val previous = if (isWeekly(windowType)) start.minusWeeks(1) else start.minusDays(1)
        return previous.atZone(zone).toInstant().toEpochMilli()
    }

    /** Calendar-day age, rather than a floor of elapsed 24-hour periods across DST. */
    fun daysBetween(fromUtcMillis: Long, toUtcMillis: Long, zone: ZoneId = ZoneId.of("UTC")): Long =
        ChronoUnit.DAYS.between(
            Instant.ofEpochMilli(fromUtcMillis).atZone(zone).toLocalDate(),
            Instant.ofEpochMilli(toUtcMillis).atZone(zone).toLocalDate(),
        )

    private fun isWeekly(windowType: String): Boolean =
        windowType.uppercase() in setOf("WEEKLY", "8_WEEK")

    data class PromotionInput(
        val windowType: String,
        val hits: Int,
        val observationWindows: Int,
        val distinctHitWindows: Int,
        val baseConfidence: Double,
        val firstSeenUtcMillis: Long?,
        val nowUtcMillis: Long,
        /** Daily promotion uses the last seven days; weekly uses the full window. */
        val recentHits: Int? = null,
        val zone: ZoneId = ZoneId.of("UTC"),
    )

    /** Structural gate; feedback never changes this decision. */
    fun canPromote(input: PromotionInput): Boolean {
        if (input.firstSeenUtcMillis == null || input.observationWindows <= 0) return false
        val ageDays = daysBetween(input.firstSeenUtcMillis, input.nowUtcMillis, input.zone)
        val weekly = isWeekly(input.windowType)
        val minimumObservationWindows = if (weekly) 4 else 7
        val recentHits = input.recentHits ?: input.hits
        return when {
            weekly ->
                ageDays >= 28 && input.observationWindows >= minimumObservationWindows &&
                    input.hits >= 4 && input.distinctHitWindows >= 4 &&
                    input.baseConfidence >= WEEKLY_PROMOTION
            else ->
                ageDays >= 7 && input.observationWindows >= minimumObservationWindows &&
                    recentHits >= 4 && input.distinctHitWindows >= 4 &&
                    input.baseConfidence >= DAILY_PROMOTION
        }
    }

    fun isKnownFeedbackAction(action: String): Boolean = action.uppercase() in setOf(
        "DONE", "LATER", "SWIPE_AWAY", "FALSE_POSITIVE", "SKIP_TODAY", "NO_RESPONSE",
    )

    fun feedbackFor(action: String): Double = when (action.uppercase()) {
        "DONE", "LATER" -> 0.08
        "SWIPE_AWAY" -> -0.05
        "FALSE_POSITIVE" -> -0.30
        "SKIP_TODAY", "NO_RESPONSE" -> 0.0
        else -> 0.0
    }
}
