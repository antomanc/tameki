package dev.antomanc.tameki.core.model.capture

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.money.ImportedAmount
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalTime

data class DeepLinkParseResult(
    val draft: TransactionDraft,
    val save: Boolean,
    val tags: Set<String> = emptySet(),
)

/**
 * Parses `tameki://add?...` automation deep links into a draft.
 * Rejects malformed input with a reason so Tasker/shortcuts can surface a clear failure.
 */
object DeepLinkRequest {
    private const val SCHEME = "tameki"
    private const val HOST = "add"

    fun parse(uriString: String, defaultCurrency: CurrencyCode = CurrencyCode("EUR")): Result<DeepLinkParseResult> {
        val uri = try {
            URI(uriString)
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException("Malformed URI: ${e.message}"))
        }
        if (!uri.scheme.equals(SCHEME, ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Expected scheme $SCHEME"))
        }
        val host = uri.host ?: uri.schemeSpecificPart?.substringBefore('?')?.trimStart('/')
        if (!host.equals(HOST, ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Expected host $HOST"))
        }
        val query = uri.rawQuery ?: ""
        val params = parseQuery(query)

        val currency = params["currency"]?.let { CurrencyCode.parse(it) } ?: defaultCurrency
        val read = readAmount(params["amount"], currency).getOrElse { return Result.failure(it) }
        val amount = read.money
        val kind = when (params["kind"]?.lowercase()) {
            null, "expense" -> TransactionKind.EXPENSE
            "income" -> TransactionKind.INCOME
            "transfer" -> TransactionKind.TRANSFER
            else -> return Result.failure(IllegalArgumentException("Invalid kind"))
        }
        val date = params["date"]?.let {
            try {
                LocalDate.parse(it)
            } catch (_: Exception) {
                return Result.failure(IllegalArgumentException("Invalid date"))
            }
        }
        val occurredAt = date?.atTime(LocalTime.NOON)
        val requestedSave = when (params["save"]?.lowercase()) {
            null, "0", "false", "no" -> false
            "1", "true", "yes" -> true
            else -> return Result.failure(IllegalArgumentException("Invalid save flag"))
        }
        // A refused amount is never saved on a guess: the sheet opens and the person types it.
        val save = requestedSave && !read.rejected
        val tags = params["tags"]
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()

        val draft = TransactionDraft(
            kind = kind,
            amount = amount,
            merchant = params["merchant"],
            categoryHint = params["category"],
            occurredAt = occurredAt,
            note = params["note"],
            accountHint = params["account"],
            toAccountHint = params["to_account"],
        )
        return Result.success(DeepLinkParseResult(draft = draft, save = save, tags = tags))
    }

    /** What [readAmount] made of an `amount` parameter or extra. */
    data class AmountRead(
        /** The amount, exactly as written; null when none was given or when it was [rejected]. */
        val money: Money?,
        /** The text was an amount but not one to trust (ambiguous, too precise, too large). */
        val rejected: Boolean = false,
    )

    /**
     * Reads the `amount` of a deep link or automation extra with [ImportedAmount.parseText]: the
     * same text means the same amount on every phone, and nothing is rounded. Text that is no
     * amount at all fails ("Invalid amount"); an amount that cannot be trusted ("1.234" for EUR,
     * "12.345", beyond the maximum) comes back [AmountRead.rejected] with no money, so the caller
     * opens the sheet empty and never saves it silently.
     */
    fun readAmount(raw: String?, currency: CurrencyCode): Result<AmountRead> {
        if (raw == null) return Result.success(AmountRead(money = null))
        return when (val parsed = ImportedAmount.parseText(raw, currency)) {
            is ImportedAmount.Result.Success -> Result.success(AmountRead(parsed.money))
            is ImportedAmount.Result.Failure -> when (parsed.reason) {
                ImportedAmount.Reason.UNREADABLE -> Result.failure(IllegalArgumentException("Invalid amount"))
                ImportedAmount.Reason.AMBIGUOUS,
                ImportedAmount.Reason.TOO_MANY_DECIMALS,
                ImportedAmount.Reason.TOO_LARGE,
                -> Result.success(AmountRead(money = null, rejected = true))
            }
        }
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        return raw.split('&')
            .mapNotNull { part ->
                if (part.isEmpty()) return@mapNotNull null
                val eq = part.indexOf('=')
                if (eq < 0) {
                    decode(part) to ""
                } else {
                    decode(part.substring(0, eq)) to decode(part.substring(eq + 1))
                }
            }
            .toMap()
    }

    private fun decode(value: String): String =
        URLDecoder.decode(value, StandardCharsets.UTF_8)
}
