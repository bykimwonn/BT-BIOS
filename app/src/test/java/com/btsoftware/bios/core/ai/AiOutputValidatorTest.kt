package com.btsoftware.bios.core.ai

import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneOffset

class AiOutputValidatorTest {
    private val now = OffsetDateTime.parse("2026-12-01T00:00:00Z").toInstant().toEpochMilli()
    private val future = OffsetDateTime.of(2027, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC)
        .toInstant().toEpochMilli()

    private fun validJson() = """
        {
          "who": "Alice",
          "what": "Pay rent",
          "due_at": "2027-01-02T03:04:05Z",
          "source": "example.app",
          "confidence": 0.25,
          "requires_review": true
        }
    """.trimIndent()

    @Test
    fun validDraftIsOnlyAReviewCandidate() {
        val result = AiOutputValidator.validateCommitment(
            validJson(),
            verifiedPackages = setOf("example.app"),
            expectedSource = "example.app",
            nowUtcMillis = now,
        )
        assertTrue(result is AiValidation.Valid)
        assertTrue(future > now)
    }

    @Test
    fun malformedOrMissingFieldsAreRejected() {
        assertTrue(
            AiOutputValidator.validateCommitment("not json") is AiValidation.Invalid
        )
        assertTrue(
            AiOutputValidator.validateCommitment(
                "{\"who\":\"Alice\"}",
                verifiedPackages = setOf("example.app"),
                nowUtcMillis = now,
            ) is AiValidation.Invalid
        )
    }

    @Test
    fun unverifiedSourceAndAutomaticReviewAreRejected() {
        val wrongSource = validJson().replace("example.app", "other.app")
        assertTrue(
            AiOutputValidator.validateCommitment(
                wrongSource,
                verifiedPackages = setOf("example.app"),
                nowUtcMillis = now,
            ) is AiValidation.Invalid
        )
        val autoReview = validJson().replace("true", "false")
        assertTrue(
            AiOutputValidator.validateCommitment(
                autoReview,
                verifiedPackages = setOf("example.app"),
                nowUtcMillis = now,
            ) is AiValidation.Invalid
        )
    }

    @Test
    fun bracesInsideStringsDoNotBreakObjectExtraction() {
        val output = validJson().replace("Pay rent", "Pay {rent}")
        val result = AiOutputValidator.validateCommitment(
            output,
            verifiedPackages = setOf("example.app"),
            expectedSource = "example.app",
            nowUtcMillis = now,
        )
        assertTrue(result is AiValidation.Valid)
    }
}
