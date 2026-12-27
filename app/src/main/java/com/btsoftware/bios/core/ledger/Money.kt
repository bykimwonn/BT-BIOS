package com.btsoftware.bios.core.ledger

import java.math.BigDecimal
import java.math.RoundingMode

/** Integer minor-unit money parsing. No Double/Float anywhere in the path. */
object Money {
    private val GROUPED_NUMBER = Regex("\\+?\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?")
    private val PLAIN_NUMBER = Regex("\\+?(?:\\d+(?:\\.\\d+)?|\\.\\d+)")

    fun parseMinor(raw: String, exponent: Int): Long? {
        require(exponent in 0..9)
        var cleaned = raw.trim()
            .replace(" ", "")
            .replace(" ", "")
        if (cleaned.isEmpty() || cleaned.startsWith("-")) return null
        if (cleaned.contains(',')) {
            // Commas are accepted only as unambiguous thousands grouping.
            // A decimal comma needs provider/locale evidence and is rejected.
            if (!GROUPED_NUMBER.matches(cleaned)) return null
            cleaned = cleaned.replace(",", "")
        }
        if (!PLAIN_NUMBER.matches(cleaned)) return null
        return try {
            val bd = BigDecimal(cleaned)
            if (bd.signum() < 0 || bd.scale() > exponent) return null
            bd.movePointRight(exponent)
                .setScale(0, RoundingMode.UNNECESSARY)
                .longValueExact()
        } catch (_: Exception) {
            null
        }
    }

    data class Currency(val code: String, val exponent: Int)

    val SUPPORTED = mapOf(
        "USD" to Currency("USD", 2),
        "ZWL" to Currency("ZWL", 2),
        "ZWG" to Currency("ZWG", 2),
        "ZAR" to Currency("ZAR", 2),
        "BWP" to Currency("BWP", 2),
    )
}

/** Explicit currency resolution. Ambiguity is preserved, never guessed. */
object CurrencyResolver {

    sealed interface Resolution {
        data class Known(val currency: Money.Currency, val evidence: String) : Resolution
        data class Ambiguous(val rawToken: String, val reason: String) : Resolution
    }

    fun resolve(rawToken: String?, provider: String? = null): Resolution {
        if (rawToken.isNullOrBlank()) {
            return Resolution.Ambiguous("", "No currency token in message")
        }
        val token = rawToken.trim().uppercase()
        return when (token) {
            "USD", "US$" -> known("USD", "explicit USD token")
            "ZWL" -> known("ZWL", "explicit ZWL token")
            "ZWG", "ZIG" -> known("ZWG", "explicit ZiG/ZWG token")
            "ZAR", "R" -> known("ZAR", "explicit ZAR token")
            "BWP" -> known("BWP", "explicit BWP token")
            "$" -> Resolution.Ambiguous(
                rawToken,
                "Ambiguous '$': could be USD, ZWL, or another dollar currency. No automatic conversion.",
            )
            else -> Resolution.Ambiguous(rawToken, "Unrecognised currency token")
        }
    }

    private fun known(code: String, evidence: String): Resolution =
        Money.SUPPORTED[code]?.let { Resolution.Known(it, evidence) }
            ?: Resolution.Ambiguous(code, "Unsupported currency code")
}
