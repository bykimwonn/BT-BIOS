package com.btsoftware.bios.core.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class LearningMathTest {
    @Test
    fun wilsonHandlesColdStartAndBounds() {
        assertEquals(0.0, LearningMath.wilsonLowerBound(0, 0), 0.0001)
        assertEquals(0.0, LearningMath.wilsonLowerBound(0, 10), 0.0001)
        val confidence = LearningMath.wilsonLowerBound(8, 10)
        assertTrue(confidence in 0.0..1.0)
        assertEquals(0.4901568467, confidence, 0.0001)
        assertTrue(LearningMath.wilsonLowerBound(10, 10) > confidence)
    }

    @Test
    fun feedbackIsClampedAndDoesNotChangeBase() {
        assertEquals(-0.30, LearningMath.clampFeedback(-2.0), 0.0001)
        assertEquals(0.30, LearningMath.clampFeedback(2.0), 0.0001)
        assertEquals(0.68, LearningMath.displayConfidence(0.50, 0.18), 0.0001)
        assertEquals(0.0, LearningMath.displayConfidence(0.10, -0.30), 0.0001)
    }

    @Test
    fun dayBoundaryAttributesLateEventToPreviousDay() {
        val zone = ZoneId.of("UTC")
        val timestamp = Instant.parse("2026-01-02T02:00:00Z").toEpochMilli()
        val start = LearningMath.windowStart(timestamp, "DAILY", zone)
        assertEquals(Instant.parse("2026-01-01T04:00:00Z").toEpochMilli(), start)
    }

    @Test
    fun earlyMondayBelongsToPreviousObservationWeek() {
        val zone = ZoneId.of("UTC")
        val timestamp = Instant.parse("2026-01-05T02:00:00Z").toEpochMilli()
        val start = LearningMath.windowStart(timestamp, "WEEKLY", zone)
        assertEquals(Instant.parse("2025-12-29T04:00:00Z").toEpochMilli(), start)
    }

    @Test
    fun minimumObservationPopulationIsEnforced() {
        val now = Instant.parse("2026-01-08T00:00:00Z").toEpochMilli()
        val input = LearningMath.PromotionInput(
            windowType = "DAILY",
            hits = 4,
            observationWindows = 6,
            distinctHitWindows = 4,
            baseConfidence = 0.9,
            firstSeenUtcMillis = now - 8 * 24 * 60 * 60 * 1000L,
            nowUtcMillis = now,
        )
        assertFalse(LearningMath.canPromote(input))
    }

    @Test
    fun coldStartCannotPromote() {
        val now = Instant.parse("2026-01-08T00:00:00Z").toEpochMilli()
        val input = LearningMath.PromotionInput(
            windowType = "DAILY",
            hits = 4,
            observationWindows = 7,
            distinctHitWindows = 4,
            baseConfidence = 0.9,
            firstSeenUtcMillis = now - 2 * 24 * 60 * 60 * 1000L,
            nowUtcMillis = now,
        )
        assertFalse(LearningMath.canPromote(input))
        assertTrue(
            LearningMath.canPromote(input.copy(firstSeenUtcMillis = now - 8 * 24 * 60 * 60 * 1000L))
        )
    }
}
