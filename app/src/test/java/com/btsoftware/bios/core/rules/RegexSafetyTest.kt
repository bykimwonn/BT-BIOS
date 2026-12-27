package com.btsoftware.bios.core.rules

import org.junit.Assert.assertTrue
import org.junit.Test

class RegexSafetyTest {
    @Test
    fun rejectsLookaroundBackreferencesAndNestedRepetition() {
        listOf(
            "(?=abc)abc",
            "(a)\\1",
            "(a+)+",
            "(a|aa)+",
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
            "[0-9]{4,8}\\s+(otp|code)",
        ).forEach { pattern -> RegexSafety.validate(pattern) }
    }
}
