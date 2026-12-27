package com.btsoftware.bios.core.rules

import com.btsoftware.bios.core.event.RawSensorEvent
import com.btsoftware.bios.core.event.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEvaluatorTest {
    private fun event(packageName: String? = "example.app", body: String = "hello") = RawSensorEvent(
        idempotencyKey = "test:${System.nanoTime()}",
        sourceType = SourceType.NOTIFICATION,
        sourcePackage = packageName,
        title = "title",
        body = body,
    )

    private fun rule(
        id: String = "rule",
        refs: List<String> = emptyList(),
        packages: List<String> = emptyList(),
        body: Matcher? = Matcher("contains", "hello"),
        types: List<String> = emptyList(),
    ) = Rule(
        ruleId = id,
        schemaVersion = 1,
        ruleset = "default",
        priority = 100,
        sourceRefs = refs,
        sourcePackages = packages,
        eventTypes = types,
        bodyMatch = body,
        actions = listOf(RuleAction("noop_learn", category = "test")),
        version = 1,
        description = "test",
    )

    private fun context(resolved: Map<String, String> = emptyMap()) = EvaluationContext(
        nowUtcMillis = 0,
        androidApi = 34,
        grantedPermissions = emptySet(),
        resolvedSources = resolved,
    )

    @Test
    fun unresolvedSourceNeverMatches() {
        val decision = RuleEvaluator.evaluate(
            event("wrong.package"),
            listOf(rule(refs = listOf("@bank"))),
            context(resolved = mapOf("bank" to "other.package")),
        )
        assertEquals(RuleDecision.NoMatch, decision)
    }

    @Test
    fun verifiedSourceMatchesAndCapturesKeepGroupZero() {
        val matched = RuleEvaluator.evaluate(
            event("bank.app", "Amount USD 12.34"),
            listOf(rule(refs = listOf("@bank"), body = Matcher("regex", "Amount (USD) ([0-9.]+)"))),
            context(resolved = mapOf("bank.app" to "bank")),
        )
        assertTrue(matched is RuleDecision.Resolved)
        val captures = RuleEvaluator.captures((matched as RuleDecision.Resolved).rule, event("bank.app", "Amount USD 12.34"))
        assertEquals("Amount USD 12.34", captures[0])
        assertEquals("USD", captures[1])
        assertEquals("12.34", captures[2])
    }

    @Test
    fun deterministicLearningActionWinsOverDeferredAi() {
        val decision = RuleEvaluator.evaluate(
            event(),
            listOf(rule().copy(deferToAi = true)),
            context(),
        )
        assertTrue(decision is RuleDecision.Resolved)
    }

    @Test
    fun aiOnlyRuleDefersWhenItMatches() {
        val decision = RuleEvaluator.evaluate(
            event(),
            listOf(rule().copy(actions = emptyList(), deferToAi = true)),
            context(),
        )
        assertTrue(decision is RuleDecision.DeferredToAi)
    }

    @Test
    fun eventTypeRestrictionIsHonoured() {
        val decision = RuleEvaluator.evaluate(
            event(),
            listOf(rule(types = listOf("USAGE"))),
            context(),
        )
        assertEquals(RuleDecision.NoMatch, decision)
    }
}
