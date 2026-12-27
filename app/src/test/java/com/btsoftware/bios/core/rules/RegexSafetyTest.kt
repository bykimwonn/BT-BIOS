package com.btsoftware.bios.core.rules

import org.junit.Assert.assertTrue
import org.junit.Test

class RegexSafetyTest {
    companion object {
        private const val ECO_CASH_PATTERN =
            "(received|sent|credited|paid\\s+you)\\s+(USD|US\\$|ZWL|ZiG|ZWG)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)"
    }

    @Test
    fun rejectsLookaroundBackreferencesAndNestedRepetition() {
        listOf(
            "(?=abc)abc",
            "(a)\\1",
            "(a+)+",
            "(a+)?",
            "(a+)*",
            "(a+){2,}",
            "(a|aa)+",
            "(a|aa)*",
            "(a|aa){2,}",
            "((a|b)?)+",
            "(a{2,})+",
        ).forEach { pattern ->
            assertTrue(pattern, runCatching { RegexSafety.validate(pattern) }.isFailure)
        }
    }

    @Test
    fun acceptsBoundedGroupsUsedByRules() {
        listOf(
            "(received|sent)\\s+(USD)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)",
            "(by|before|due)\\s+(today|tomorrow)",
            ECO_CASH_PATTERN,
            "(a|aa)?",
            "[0-9]{4,8}\\s+(otp|code)",
        ).forEach { pattern -> RegexSafety.validate(pattern) }
    }

    @Test
    fun ecoCashOptionalCurrencyGroupMatchesRealMessages() {
        RegexSafety.validate(ECO_CASH_PATTERN)
        val regex = Regex(ECO_CASH_PATTERN, RegexOption.IGNORE_CASE)
        assertTrue(regex.containsMatchIn("EcoCash received USD 12.50"))
        assertTrue(regex.containsMatchIn("EcoCash received 1,234.50"))
        assertTrue(regex.containsMatchIn("EcoCash paid you ZWG 20"))
    }
}
