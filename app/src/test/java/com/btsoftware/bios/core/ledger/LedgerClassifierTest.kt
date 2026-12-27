package com.btsoftware.bios.core.ledger

import com.btsoftware.bios.core.event.RawSensorEvent
import com.btsoftware.bios.core.event.SourceType
import com.btsoftware.bios.core.rules.Rule
import com.btsoftware.bios.core.rules.RuleAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LedgerClassifierTest {
    private fun event(body: String) = RawSensorEvent(
        idempotencyKey = "ledger-test",
        sourceType = SourceType.NOTIFICATION,
        sourcePackage = "bank.app",
        body = body,
        eventTimeUtcMillis = 1_700_000_000_000L,
    )

    private val action = RuleAction(
        type = "ledger_entry",
        provider = "ecocash",
        direction = "credit",
        amountGroup = 2,
        currencyGroup = 1,
    )

    private fun financialRule(
        currencyHints: List<String> = listOf("USD"),
        amountClass: String? = null,
        amountValue: Long? = null,
    ) = Rule(
        ruleId = "financial-test",
        schemaVersion = 1,
        ruleset = "default",
        priority = 100,
        direction = "credit",
        currencyHints = currencyHints,
        amountClass = amountClass,
        amountValue = amountValue,
        actions = listOf(action),
        version = 1,
        description = "test",
    )

    @Test
    fun moneyUsesMinorUnitsAndRejectsExtraPrecision() {
        assertEquals(1234L, Money.parseMinor("12.34", 2))
        assertEquals(123400L, Money.parseMinor("1,234", 2))
        assertNull(Money.parseMinor("12.345", 2))
        assertNull(Money.parseMinor("-12.34", 2))
        assertNull(Money.parseMinor("1e3", 2))
        assertNull(Money.parseMinor("12,34", 2))
        assertNull(Money.parseMinor("1,23.45", 2))
        assertEquals(123456L, Money.parseMinor("1,234.56", 2))
    }

    @Test
    fun explicitCurrencyParsesButRemainsPendingReview() {
        val result = LedgerClassifier.classify(
            event("received USD 12.34 ref ABC123"),
            action,
            listOf("received USD 12.34 ref ABC123", "USD", "12.34"),
        )
        assertEquals("PARSED", result.state)
        assertEquals("PENDING", result.status)
        assertEquals(1234L, result.amountMinor)
        assertEquals("USD", result.currencyCode)
    }

    @Test
    fun ambiguousDollarIsNotGuessed() {
        val result = LedgerClassifier.classify(
            event("received $ 12.34"),
            action,
            listOf("received $ 12.34", "$", "12.34"),
        )
        assertEquals("UNVERIFIED", result.state)
        assertNull(result.amountMinor)
    }

    @Test
    fun conflictingDirectionAndConstraintViolationsStayUnverified() {
        val sent = LedgerClassifier.classify(
            event("sent USD 12.34"),
            action,
            listOf("sent USD 12.34", "USD", "12.34"),
            financialRule(),
        )
        assertEquals("UNVERIFIED", sent.state)

        val wrongCurrency = LedgerClassifier.classify(
            event("received ZWL 12.34"),
            action,
            listOf("received ZWL 12.34", "ZWL", "12.34"),
            financialRule(),
        )
        assertEquals("UNVERIFIED", wrongCurrency.state)

        val wrongAmount = LedgerClassifier.classify(
            event("received USD 12.34"),
            action,
            listOf("received USD 12.34", "USD", "12.34"),
            financialRule(amountClass = "exact", amountValue = 1000L),
        )
        assertEquals("UNVERIFIED", wrongAmount.state)
    }

    @Test
    fun failedNoticeNeverBecomesSuccessful() {
        val result = LedgerClassifier.classify(
            event("transaction failed USD 12.34"),
            action,
            listOf("transaction failed USD 12.34", "USD", "12.34"),
        )
        assertEquals("FAILED", result.state)
        assertEquals("FAILED", result.status)
    }
}
