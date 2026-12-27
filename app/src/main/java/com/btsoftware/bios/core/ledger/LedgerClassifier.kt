package com.btsoftware.bios.core.ledger

import com.btsoftware.bios.core.event.RawSensorEvent
import com.btsoftware.bios.core.rules.Rule
import com.btsoftware.bios.core.rules.RuleAction

/** Result of classifying a financial-looking event. */
data class Classification(
    val state: String,          // DETECTED | PARSED | UNVERIFIED | FAILED | REVERSED
    val status: String,         // PENDING | COMPLETED | FAILED | REVERSED | CANCELLED
    val provider: String?,
    val direction: String?,     // CREDIT | DEBIT
    val currencyCode: String?,
    val currencyExponent: Int,
    val amountMinor: Long?,
    val rawAmount: String?,
    val rawCurrency: String?,
    val reference: String?,
    val dedupeHash: String,
    val reviewReason: String?,
)

/** Deterministic financial classifier. It never invents a missing field. */
object LedgerClassifier {
    private val REVERSAL_WORDS = Regex("(reversed|reversal|refund|charged\\s+back)", RegexOption.IGNORE_CASE)
    private val FAILURE_WORDS = Regex(
        "(failed|declined|unsuccessful|not\\s+successful|cancelled|canceled|voided|rejected)",
        RegexOption.IGNORE_CASE,
    )
    private val PENDING_WORDS = Regex("(pending|processing|in\\s+progress)", RegexOption.IGNORE_CASE)
    private val REFERENCE_WORDS = Regex("(ref|reference|transaction\\s*id|receipt)\\s*[#:]?\\s*([A-Za-z0-9-]+)", RegexOption.IGNORE_CASE)
    private val PAID_YOU = Regex("paid\\s+you", RegexOption.IGNORE_CASE)
    private val CREDIT_WORDS = Regex("(received|credited|deposited)", RegexOption.IGNORE_CASE)
    private val DEBIT_WORDS = Regex("(sent|debited|withdrawn|purchased|paid)", RegexOption.IGNORE_CASE)

    fun classify(
        event: RawSensorEvent,
        action: RuleAction,
        captures: List<String>,
        rule: Rule? = null,
    ): Classification {
        val body = event.body.orEmpty()
        val provider = action.provider
        val actionDirection = action.direction?.uppercase()
        val ruleDirection = rule?.direction?.uppercase()?.takeUnless { it == "ANY" }
        val direction = actionDirection ?: ruleDirection
        val reference = action.referenceGroup?.let { captures.getOrNull(it) }
            ?: extractReference(body)
        val failure = FAILURE_WORDS.containsMatchIn(body)
        val reversal = REVERSAL_WORDS.containsMatchIn(body)
        val pending = PENDING_WORDS.containsMatchIn(body)

        val rawAmount = action.amountGroup?.let { captures.getOrNull(it) }
        val rawCurrency = action.currencyGroup?.let { captures.getOrNull(it) }
        val resolution = CurrencyResolver.resolve(rawCurrency, provider)
        val knownCurrency = (resolution as? CurrencyResolver.Resolution.Known)?.currency
        val parsedAmount = knownCurrency?.let { Money.parseMinor(rawAmount.orEmpty(), it.exponent) }
        val currency = knownCurrency?.code ?: "UNKNOWN"
        val exponent = knownCurrency?.exponent ?: 2
        val dedupe = dedupeHash(event, provider, reference, rawAmount, currency, direction, parsedAmount)

        if (failure) {
            return Classification(
                state = "FAILED", status = "FAILED", provider = provider, direction = direction,
                currencyCode = knownCurrency?.code, currencyExponent = exponent,
                amountMinor = parsedAmount, rawAmount = rawAmount, rawCurrency = rawCurrency,
                reference = reference, dedupeHash = dedupe,
                reviewReason = "Provider reported failure/decline; this is not a successful entry.",
            )
        }
        if (reversal) {
            return Classification(
                state = "REVERSED", status = "REVERSED", provider = provider, direction = direction,
                currencyCode = knownCurrency?.code, currencyExponent = exponent,
                amountMinor = parsedAmount, rawAmount = rawAmount, rawCurrency = rawCurrency,
                reference = reference, dedupeHash = dedupe,
                reviewReason = "Reversal wording detected; link it to the original entry before applying.",
            )
        }
        if (direction == null) {
            return unverified(provider, reference, dedupe, "Rule did not declare CREDIT or DEBIT")
        }
        if (actionDirection != null && ruleDirection != null && actionDirection != ruleDirection) {
            return unverified(
                provider, reference, dedupe, "Rule and action declare conflicting directions",
                direction = direction, currencyCode = knownCurrency?.code, amountMinor = parsedAmount,
                rawAmount = rawAmount, rawCurrency = rawCurrency,
            )
        }
        val wordingDirection = wordingDirection(body)
        if (wordingDirection == "AMBIGUOUS" ||
            (wordingDirection != null && wordingDirection != direction)
        ) {
            return unverified(
                provider, reference, dedupe, "Message wording conflicts with the declared direction",
                direction = direction, currencyCode = knownCurrency?.code, amountMinor = parsedAmount,
                rawAmount = rawAmount, rawCurrency = rawCurrency,
            )
        }
        if (knownCurrency == null || parsedAmount == null) {
            val reason = when {
                rawAmount == null -> "No amount was captured by the rule"
                knownCurrency == null -> "Ambiguous currency: ${rawCurrency ?: "missing"}. No conversion applied."
                else -> "Unparseable amount '$rawAmount'"
            }
            return unverified(
                provider, reference, dedupe, reason, direction = direction,
                currencyCode = knownCurrency?.code, rawAmount = rawAmount, rawCurrency = rawCurrency,
            )
        }
        if (rule?.currencyHints?.isNotEmpty() == true &&
            knownCurrency.code !in rule.currencyHints.map { it.uppercase() }
        ) {
            return unverified(
                provider, reference, dedupe, "Currency is outside the rule's verified hints",
                direction = direction, currencyCode = knownCurrency.code, amountMinor = parsedAmount,
                rawAmount = rawAmount, rawCurrency = rawCurrency,
            )
        }
        val constraintReason = amountConstraintReason(rule, parsedAmount)
        if (constraintReason != null) {
            return unverified(
                provider, reference, dedupe, constraintReason, direction = direction,
                currencyCode = knownCurrency.code, amountMinor = parsedAmount,
                rawAmount = rawAmount, rawCurrency = rawCurrency,
            )
        }

        return Classification(
            state = "PARSED",
            status = "PENDING",
            provider = provider,
            direction = direction,
            currencyCode = knownCurrency.code,
            currencyExponent = knownCurrency.exponent,
            amountMinor = parsedAmount,
            rawAmount = rawAmount,
            rawCurrency = rawCurrency,
            reference = reference,
            dedupeHash = dedupe,
            reviewReason = if (pending) "Pending/processing notice; never silently completed." else null,
        )
    }

    private fun wordingDirection(body: String): String? {
        val paidYou = PAID_YOU.containsMatchIn(body)
        // Remove the credit phrase before looking for a generic "paid" debit.
        val debitBody = body.replace(PAID_YOU, "")
        val credit = paidYou || CREDIT_WORDS.containsMatchIn(body)
        val debit = DEBIT_WORDS.containsMatchIn(debitBody)
        return when {
            credit && debit -> "AMBIGUOUS"
            credit -> "CREDIT"
            debit -> "DEBIT"
            else -> null
        }
    }

    /** Rule amount limits are integer minor units, matching LedgerEntry.amountMinor. */
    private fun amountConstraintReason(rule: Rule?, amountMinor: Long): String? {
        if (rule == null) return null
        return when (rule.amountClass?.lowercase()) {
            null, "any" -> null
            "exact" -> when {
                rule.amountValue == null -> "Rule exact amount constraint has no value"
                amountMinor != rule.amountValue -> "Amount does not equal the rule's exact minor-unit limit"
                else -> null
            }
            "range" -> when {
                rule.amountMin == null && rule.amountMax == null ->
                    "Rule range amount constraint has no bounds"
                rule.amountMin != null && amountMinor < rule.amountMin ->
                    "Amount is below the rule's minimum minor-unit limit"
                rule.amountMax != null && amountMinor > rule.amountMax ->
                    "Amount is above the rule's maximum minor-unit limit"
                else -> null
            }
            else -> "Rule has an invalid amount constraint"
        }
    }

    private fun unverified(
        provider: String?,
        reference: String?,
        dedupe: String,
        reason: String,
        direction: String? = null,
        currencyCode: String? = null,
        amountMinor: Long? = null,
        rawAmount: String? = null,
        rawCurrency: String? = null,
    ) = Classification(
        state = "UNVERIFIED", status = "PENDING", provider = provider, direction = direction,
        currencyCode = currencyCode, currencyExponent = 2, amountMinor = amountMinor,
        rawAmount = rawAmount, rawCurrency = rawCurrency, reference = reference,
        dedupeHash = dedupe, reviewReason = reason,
    )

    fun extractReference(body: String): String? =
        REFERENCE_WORDS.find(body)?.groupValues?.getOrNull(2)

    /** Stable duplicate key; provider references win, otherwise use a 60-second window. */
    fun dedupeHash(
        event: RawSensorEvent,
        provider: String?,
        reference: String?,
        rawAmount: String?,
        currency: String,
        direction: String?,
        amountMinor: Long?,
    ): String {
        if (!provider.isNullOrBlank() && !reference.isNullOrBlank()) {
            return RawSensorEvent.sha256Hex("reference|$provider|$reference")
        }
        val bucket = event.eventTimeUtcMillis / 60_000L
        return RawSensorEvent.sha256Hex(
            listOf(
                event.sourcePackage.orEmpty(), event.senderKey.orEmpty(), provider.orEmpty(),
                amountMinor?.toString() ?: rawAmount.orEmpty(), currency, direction.orEmpty(),
                bucket.toString(), event.body.orEmpty().lowercase().replace(Regex("\\s+"), " ").trim(),
            ).joinToString("|")
        )
    }

    /** Legacy helper retained for callers that already have parsed fields. */
    fun duplicateHash(
        sourcePackage: String?,
        senderKey: String?,
        amountMinor: Long,
        currencyCode: String,
        direction: String,
        normalizedBody: String,
    ): String = RawSensorEvent.sha256Hex(
        listOf(sourcePackage.orEmpty(), senderKey.orEmpty(), amountMinor.toString(), currencyCode, direction, normalizedBody)
            .joinToString("|")
    )
}
