package com.btsoftware.bios.core.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** AI output is evidence for review, never an automatic commitment. */
@Serializable
data class AiCommitmentDraft(
    val who: String,
    val what: String,
    @SerialName("due_at") val dueAt: String,
    val source: String,
    val confidence: Double,
    @SerialName("requires_review") val requiresReview: Boolean,
)

sealed interface AiValidation {
    data class Valid(val draft: AiCommitmentDraft) : AiValidation
    data class Invalid(val reason: String) : AiValidation
}

object AiOutputValidator {
    private val json = Json {
        ignoreUnknownKeys = false
        coerceInputValues = false
    }

    fun validateCommitment(
        output: String,
        verifiedPackages: Set<String> = emptySet(),
        expectedSource: String? = null,
        nowUtcMillis: Long = System.currentTimeMillis(),
    ): AiValidation {
        if (output.length > 4_096) return AiValidation.Invalid("Model output exceeds 4096 characters")
        val trimmed = output.trim()
        if (trimmed.isBlank()) return AiValidation.Invalid("Empty model output")
        val objectText = extractFirstJsonObject(trimmed)
            ?: return AiValidation.Invalid("No complete bounded JSON object; manual review required")
        val draft = try {
            json.decodeFromString(AiCommitmentDraft.serializer(), objectText)
        } catch (e: Exception) {
            return AiValidation.Invalid("Schema validation failed: ${(e.message ?: "invalid JSON").take(300)}")
        }
        val who = draft.who.trim()
        val what = draft.what.trim()
        val due = try {
            OffsetDateTime.parse(draft.dueAt, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
        } catch (_: Exception) {
            return AiValidation.Invalid("due_at must be an RFC-3339 date-time with an offset")
        }
        val now = nowUtcMillis
        val maxFuture = now + 365L * 24 * 60 * 60 * 1000L
        return when {
            who.isEmpty() || who.length > 80 -> AiValidation.Invalid("who must contain 1..80 characters")
            what.isEmpty() || what.length > 280 -> AiValidation.Invalid("what must contain 1..280 characters")
            draft.source.isBlank() || draft.source !in verifiedPackages ->
                AiValidation.Invalid("source is not a verified notification package")
            expectedSource != null && draft.source != expectedSource ->
                AiValidation.Invalid("source does not match the event source")
            !draft.confidence.isFinite() || draft.confidence !in 0.0..1.0 ->
                AiValidation.Invalid("confidence must be finite and in [0,1]")
            !draft.requiresReview -> AiValidation.Invalid("AI output must require user review")
            due <= now -> AiValidation.Invalid("due_at must be in the future")
            due > maxFuture -> AiValidation.Invalid("due_at exceeds one year")
            else -> AiValidation.Valid(draft.copy(who = who, what = what))
        }
    }

    /** Extracts one balanced object while ignoring braces inside JSON strings. */
    private fun extractFirstJsonObject(text: String): String? {
        var depth = 0
        var start = -1
        var inString = false
        var escaped = false
        text.forEachIndexed { index, char ->
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                return@forEachIndexed
            }
            when (char) {
                '"' -> if (depth > 0) inString = true
                '{' -> {
                    if (depth == 0) start = index
                    depth++
                }
                '}' -> {
                    if (depth == 0) return null
                    depth--
                    if (depth == 0 && start >= 0) return text.substring(start, index + 1)
                }
            }
        }
        return null
    }
}
