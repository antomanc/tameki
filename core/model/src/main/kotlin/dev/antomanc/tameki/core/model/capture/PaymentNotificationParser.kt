package dev.antomanc.tameki.core.model.capture

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.money.ImportedAmount
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Rule-table parser for banking/wallet notifications (IT + EN).
 * Returns null for OTP/security noise so the inbox stays actionable.
 */
object PaymentNotificationParser {
    private val otp = Regex(
        """(?i)\b(otp|one[-\s]?time|codice\s*(di\s*)?(sicurezza|verifica|autorizzativo)|security\s*code|verification\s*code|password\s*usa\s*e\s*getta|autorizza\s+l['’]operazione)\b""",
    )

    private val incomeHints = Regex(
        """(?i)\b(accredito|bonifico\s+ricevuto|hai\s+ricevuto|rimborso|rimborsat[oai]|storno|stornat[oai]|incoming|received\s+(?:a\s+)?(?:payment|transfer|credit)|credit\s+of|refund(?:ed)?)\b""",
    )

    /**
     * Money given back for a purchase (a refund or a reversed card payment). Booked as income in
     * the Refund category; the user links it to the expense in the sheet.
     */
    private val refundHints = Regex(
        """(?i)\b(rimborso|rimborsat[oai]|storno|stornat[oai]|refund(?:ed)?|reversal|reversed)\b""",
    )

    private data class Rule(
        val pattern: Regex,
        val amountGroup: Int,
        val currencyGroup: Int?,
        val trailingCurrencyGroup: Int? = null,
        val merchantGroup: Int?,
        val defaultCurrency: String = "EUR",
    )

    private val rules: List<Rule> = listOf(
        // Intesa Sanpaolo / Isybank / Italian banks with card & date metadata before merchant:
        // "💸 Hai pagato 105,99 € con la carta *1234 il 19.11 alle ore 09:25 da WWW.AMAZON.IT."
        // "Hai effettuato un pagamento di 14,90 € con carta *1234 presso ESSELUNGA."
        Rule(
            pattern = Regex(
                """(?i)(?:hai\s+pagato|hai\s+effettuato\s+un\s+pagamento\s+di|pagamento\s+di|spesa\s+di|acquisto\s+di|addebito\s+di)\s*(€|\$|£)?\s*([\d.,]+)\s*(€|\$|£|[A-Z]{3})?\s+.*?\b(?:da|presso)\s+(.+?)\s*$""",
            ),
            amountGroup = 2,
            currencyGroup = 1,
            trailingCurrencyGroup = 3,
            merchantGroup = 4,
        ),
        // Pagamento / Spesa / Acquisto / Addebito di 12,50 EUR presso/da/a X
        Rule(
            pattern = Regex(
                """(?i)(?:hai\s+effettuato\s+un\s+)?(?:pagamento|spesa|acquisto|addebito)\s+di\s*(€|\$|£)?\s*([\d.,]+)\s*([A-Z]{3}|€|\$|£)?(?:\s+(?:presso|da|a)\s+(.+))?""",
            ),
            amountGroup = 2,
            currencyGroup = 1,
            trailingCurrencyGroup = 3,
            merchantGroup = 4,
        ),
        // Hai pagato 12,50 € a/presso/da X (short form, e.g. Revolut / Satispay / Intesa short)
        Rule(
            pattern = Regex(
                """(?i)hai\s+pagato\s*(€|\$|£)?\s*([\d.,]+)\s*(€|EUR|\$|USD|£|GBP|[A-Z]{3})?(?:\s+(?:a|presso|da)\s+(.+))?""",
            ),
            amountGroup = 2,
            currencyGroup = 1,
            trailingCurrencyGroup = 3,
            merchantGroup = 4,
        ),
        // Addebito ... importo 12,50 EUR ... presso/da X
        Rule(
            pattern = Regex(
                """(?i)addebito.*?importo\s*(?:di\s*)?(€|\$|£)?\s*([\d.,]+)\s*([A-Z]{3}|€|\$|£)?(?:.*?\b(?:presso|da)\s+(.+))?""",
            ),
            amountGroup = 2,
            currencyGroup = 1,
            trailingCurrencyGroup = 3,
            merchantGroup = 4,
        ),
        // The amount right after the refund phrase: "Rimborsato 12,50 EUR", "Stornati 9,99 €",
        // "Refunded $5.00 from X", "Reversal of €3.20". Ahead of the generic scrape, so a card
        // number in the title ("Carta ****1234") is never read as the money.
        Rule(
            pattern = Regex(
                """(?i)(?:rimborsat[oai]|stornat[oai]|refunded|refund\s+of|reversal\s+of|reversed)(?:\s+(?:di|per|of))?\s*(€|\$|£)?\s*(\d[\d.,]*)\s*([A-Z]{3}|€|\$|£)?(?:.*?\b(?:da|from)\s+(.+))?""",
            ),
            amountGroup = 2,
            currencyGroup = 1,
            trailingCurrencyGroup = 3,
            merchantGroup = 4,
        ),
        // Bonifico ricevuto / Accredito / Hai ricevuto 100,00 EUR da X
        Rule(
            pattern = Regex(
                """(?i)(?:bonifico\s+ricevuto|accredito|hai\s+ricevuto|rimborso|storno)(?:\s+di)?\s*(€|\$|£)?\s*([\d.,]+)\s*([A-Z]{3}|€|\$|£)?(?:.*?\b(?:da|from)\s+(.+))?""",
            ),
            amountGroup = 2,
            currencyGroup = 1,
            trailingCurrencyGroup = 3,
            merchantGroup = 4,
        ),
        // You paid €12.50 to X / You spent €12.50 at X
        Rule(
            pattern = Regex(
                """(?i)you\s+(?:paid|spent)\s*(€|\$|£)?\s*([\d.,]+)\s*([A-Z]{3}|€|\$|£)?\s*(?:to|at)\s+(.+)""",
            ),
            amountGroup = 2,
            currencyGroup = 1,
            trailingCurrencyGroup = 3,
            merchantGroup = 4,
        ),
        // Payment of $3.20 at X / Payment of 3.20 EUR at X
        Rule(
            pattern = Regex(
                """(?i)payment\s+of\s*(€|\$|£)?\s*([\d.,]+)\s*([A-Z]{3}|€|\$|£)?\s*(?:at|to|for)\s+(.+)""",
            ),
            amountGroup = 2,
            currencyGroup = 1,
            trailingCurrencyGroup = 3,
            merchantGroup = 4,
        ),
        // Google Wallet style: €4.50 at X / 4,50 € presso X
        Rule(
            pattern = Regex(
                """(?i)^(€|\$|£)?\s*([\d.,]+)\s*(€|\$|£|[A-Z]{3})?\s+(?:at|presso|da)\s+(.+)$""",
            ),
            amountGroup = 2,
            currencyGroup = 1,
            trailingCurrencyGroup = 3,
            merchantGroup = 4,
        ),
        // Paid 12.50 EUR to X
        Rule(
            pattern = Regex(
                """(?i)(?:paid|pagamento)\s*(€|\$|£)?\s*([\d.,]+)\s*([A-Z]{3}|€|\$|£)\s*(?:to|at|a|presso|da)\s+(.+)""",
            ),
            amountGroup = 2,
            currencyGroup = 1,
            trailingCurrencyGroup = 3,
            merchantGroup = 4,
        ),
    )

    fun parse(
        packageName: String,
        title: String,
        text: String,
        postedAt: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
    ): TransactionDraft? {
        val blob = listOf(title, text).filter { it.isNotBlank() }.joinToString("\n")
        if (blob.isBlank()) return null
        if (otp.containsMatchIn(blob)) return null

        val kind = if (incomeHints.containsMatchIn(blob) || refundHints.containsMatchIn(blob)) {
            TransactionKind.INCOME
        } else {
            TransactionKind.EXPENSE
        }
        val categoryHint = if (refundHints.containsMatchIn(blob)) REFUND_CATEGORY_HINT else null

        val candidates = listOf(blob) + blob.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (candidate in candidates) {
            for (rule in rules) {
                val match = rule.pattern.find(candidate) ?: continue
                val amountRaw = match.groupValues.getOrNull(rule.amountGroup)?.trim().orEmpty()
                if (amountRaw.isEmpty()) continue
                val leadingCurrency = rule.currencyGroup?.let { match.groupValues.getOrNull(it) }?.trim()
                val trailingCurrency = rule.trailingCurrencyGroup?.let { match.groupValues.getOrNull(it) }?.trim()
                val currencyRaw = leadingCurrency?.takeIf { it.isNotEmpty() }
                    ?: trailingCurrency?.takeIf { it.isNotEmpty() }
                val currency = resolveCurrency(currencyRaw, rule.defaultCurrency) ?: continue
                val amount = (ImportedAmount.parseText(amountRaw, currency) as? ImportedAmount.Result.Success)?.money ?: continue
                val absolute = if (amount.minor < 0) amount.negate() else amount
                val merchant = rule.merchantGroup
                    ?.let { match.groupValues.getOrNull(it) }
                    ?.let(::cleanMerchant)
                return TransactionDraft(
                    kind = kind,
                    amount = absolute,
                    merchant = merchant,
                    categoryHint = categoryHint,
                    occurredAt = LocalDateTime.ofInstant(postedAt, zone),
                    note = "from:$packageName",
                )
            }
        }

        // Income without a matching rule: scrape an amount, but only one written next to a
        // currency ("12,50 EUR", "€ 12,50"). A bare number is more likely a card, an IBAN tail
        // or a date than the money.
        if (kind == TransactionKind.INCOME) {
            for (match in currencyAmount.findAll(blob)) {
                val rawCur = match.groupValues[1].ifBlank { match.groupValues[4] }
                val rawAmount = match.groupValues[2].ifBlank { match.groupValues[3] }
                val currency = resolveCurrency(rawCur, "EUR") ?: continue
                val amount = (ImportedAmount.parseText(rawAmount, currency) as? ImportedAmount.Result.Success)?.money ?: continue
                if (amount.minor == 0L) continue
                return TransactionDraft(
                    kind = TransactionKind.INCOME,
                    amount = if (amount.minor < 0) amount.negate() else amount,
                    categoryHint = categoryHint,
                    occurredAt = LocalDateTime.ofInstant(postedAt, zone),
                    note = "from:$packageName",
                )
            }
        }
        return null
    }

    /**
     * An amount with its currency beside it, on the same line: a symbol or code before it
     * (groups 1, 2) or after it (groups 3, 4). Codes are a known list, standing alone ("EUR", not
     * "EURO"), so an "ATM 50" or "PIN 1234" is not money.
     */
    private const val CODES = "EUR|USD|GBP|CHF|JPY|RSD|BAM|HUF|PLN|CZK|SEK|NOK|DKK|RON|BGN|TRY|CAD|AUD"
    private val currencyAmount = Regex(
        """(?:(€|\$|£|\b(?:$CODES)\b)[ \t]*(\d[\d.,]*\d|\d))|(?:(\d[\d.,]*\d|\d)[ \t]*(€|\$|£|(?:$CODES)\b))""",
    )

    /** Resolved by [dev.antomanc.tameki.core.model.entity.CategoryMatcher] to the seeded Refund category. */
    const val REFUND_CATEGORY_HINT: String = "refund"

    private fun cleanMerchant(raw: String): String? {
        val cleaned = raw
            .lineSequence()
            .firstOrNull()
            .orEmpty()
            .trim()
            .trimEnd('.', ',', ';', '!', ' ')
            .trim()
        // Never treat card/date filler clauses as a merchant name.
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("con la carta", ignoreCase = true) ||
            cleaned.startsWith("con carta", ignoreCase = true)
        ) {
            return null
        }
        return cleaned
    }

    private fun resolveCurrency(raw: String?, defaultCode: String): CurrencyCode? {
        if (raw.isNullOrBlank()) return CurrencyCode.parse(defaultCode)
        return when (raw.trim()) {
            "€" -> CurrencyCode("EUR")
            "$" -> CurrencyCode("USD")
            "£" -> CurrencyCode("GBP")
            "¥" -> CurrencyCode("JPY")
            else -> CurrencyCode.parse(raw)
        }
    }
}
