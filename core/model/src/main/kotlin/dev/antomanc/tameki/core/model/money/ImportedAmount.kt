package dev.antomanc.tameki.core.model.money

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import java.math.BigDecimal

/**
 * Exact, locale-independent amount parsing for data that arrives from outside the keyboard:
 * the AI exchange JSON, a receipt read by OCR or an on-device model. The result has the same
 * minor units as the amount written in the input, or a [Failure] saying why not. Nothing is
 * rounded, nothing goes through a binary floating point type and the device locale never matters
 * (unlike [MoneyParser], which is for what a person types).
 *
 * Two entry points:
 * - [parseNumber] reads the literal text of a JSON number: plain decimal notation with an
 *   optional exponent (`12.5`, `1.999e1`). A dot is always the decimal point.
 * - [parseText] reads a string: `"12.34"`, `"12,34"`, `"1.234,56"`, `"1,234.56"`, `"€ 12,50"`.
 *
 * More decimals than the currency has (`1.234` for JPY or EUR as a number, `12.345` for EUR) is a
 * [Failure.Reason.TOO_MANY_DECIMALS], never a rounding: half a cent is data nobody can recover.
 */
object ImportedAmount {
    /** Largest accepted magnitude in minor units: far above any real amount, far below `Long.MAX_VALUE`. */
    const val MAX_MINOR: Long = 100_000_000_000_000L

    sealed interface Result {
        data class Success(val money: Money) : Result
        data class Failure(val reason: Reason) : Result
    }

    enum class Reason {
        /** Not an amount at all, or an ambiguous / malformed one ("9-30", "1.2.3", "12e"). */
        UNREADABLE,

        /** A lone separator with three digits after it that reads as a decimal mark or a thousands mark ("1,234" EUR). */
        AMBIGUOUS,

        /** A valid number with more decimals than the currency allows. */
        TOO_MANY_DECIMALS,

        /** Larger than [MAX_MINOR] minor units. */
        TOO_LARGE,
    }

    /** The literal text of a JSON number. */
    fun parseNumber(literal: String, currency: CurrencyCode): Result {
        val value = literal.trim()
        if (!jsonNumber.matches(value)) return Result.Failure(Reason.UNREADABLE)
        val decimal = value.toBigDecimalOrNull() ?: return Result.Failure(Reason.UNREADABLE)
        return toMoney(decimal, currency)
    }

    /**
     * A string amount. Rules, in order:
     * - an optional sign (`-`, `+`, a Unicode minus) or accounting parentheses, and an optional
     *   currency symbol or code before or after the number;
     * - both `.` and `,`: the last one is the decimal mark, the other must group by threes;
     * - the same mark twice or more: grouping, in groups of three;
     * - one mark otherwise: a decimal mark. The exception is a mark followed by exactly three
     *   digits after one to three digits that are not zero (`1.234`, `12,345`): for a currency
     *   without decimals (JPY) that is a thousands group; for KWD-like currencies a dot is the
     *   decimal mark; anywhere else it is [Reason.AMBIGUOUS] and refused, because "1.234" is
     *   1234 in Italy and 1.234 elsewhere and nobody can tell which the writer meant;
     * - spaces, no-break spaces and apostrophes between groups of three digits group too.
     * Anything else (`9-30`, `1.2.3`, `12e3`) is unreadable.
     */
    fun parseText(text: String, currency: CurrencyCode): Result {
        val digits = Currencies.fractionDigits(currency)
        var working = MoneyParser.normalizeMinus(text).trim()
        var negative = false
        if (working.startsWith('(') && working.endsWith(')')) {
            negative = true
            working = working.substring(1, working.length - 1).trim()
        }
        if (working.startsWith('-') || working.startsWith('+')) {
            negative = negative || working.startsWith('-')
            working = working.drop(1).trim()
        }
        working = stripCurrencyMarks(working)
        val decimal = when (val read = decimalOf(working, digits)) {
            is Text.Value -> read.decimal
            Text.Ambiguous -> return Result.Failure(Reason.AMBIGUOUS)
            Text.Unreadable -> return Result.Failure(Reason.UNREADABLE)
        }
        return toMoney(if (negative) decimal.negate() else decimal, currency)
    }

    // JSON grammar plus the leading plus and zeros a lenient reader may hand over.
    private val jsonNumber = Regex("""[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?""")
    private val currencyMarks = Regex("""^(?:[€$£¥]|[A-Za-z]{3})\s*|\s*(?:[€$£¥]|[A-Za-z]{3})$""")
    private val spaceGroups = Regex("""\d{1,3}(?:[ '’  ]\d{3})+(?:[.,]\d+)?""")

    private fun stripCurrencyMarks(text: String): String {
        var out = text
        // Up to a symbol and a code ("EUR €12" is rare, but "€ 12 EUR" is not).
        repeat(2) { out = currencyMarks.replace(out, "").trim() }
        return out
    }

    private sealed interface Text {
        data class Value(val decimal: BigDecimal) : Text
        data object Unreadable : Text
        data object Ambiguous : Text
    }

    private fun decimalOf(text: String, fractionDigits: Int): Text {
        var body = text
        if (spaceGroups.matches(body)) body = body.filter { it.isDigit() || it == '.' || it == ',' }
        if (body.isEmpty() || !body.all { it.isDigit() || it == '.' || it == ',' }) return Text.Unreadable
        if (body.none { it.isDigit() }) return Text.Unreadable
        val lastComma = body.lastIndexOf(',')
        val lastDot = body.lastIndexOf('.')
        val normalized = when {
            lastComma >= 0 && lastDot >= 0 -> {
                val mark = if (lastComma > lastDot) ',' else '.'
                val group = if (mark == ',') '.' else ','
                val whole = body.substringBefore(mark)
                val fraction = body.substringAfter(mark)
                if (mark in fraction || group in fraction || fraction.isEmpty()) return Text.Unreadable
                if (!groupedByThrees(whole, group)) return Text.Unreadable
                whole.replace(group.toString(), "") + "." + fraction
            }
            lastComma >= 0 || lastDot >= 0 -> {
                val mark = if (lastComma >= 0) ',' else '.'
                singleMark(body, mark, fractionDigits) ?: return Text.Unreadable
            }
            else -> body
        }
        if (normalized == AMBIGUOUS_MARK) return Text.Ambiguous
        return normalized.toBigDecimalOrNull()?.let(Text::Value) ?: Text.Unreadable
    }

    private const val AMBIGUOUS_MARK = "ambiguous"

    private fun singleMark(body: String, mark: Char, fractionDigits: Int): String? {
        val parts = body.split(mark)
        if (parts.size > 2) {
            // A repeated mark can only be grouping.
            return if (groupedByThrees(body, mark)) body.replace(mark.toString(), "") else null
        }
        val whole = parts[0]
        val fraction = parts[1]
        if (fraction.isEmpty()) return null
        val groupShaped = fraction.length == 3 && whole.length in 1..3 && whole.any { it != '0' }
        return when {
            groupShaped && fractionDigits == 0 -> whole + fraction
            groupShaped && !(fractionDigits == 3 && mark == '.') -> AMBIGUOUS_MARK
            whole.isEmpty() -> "0.$fraction"
            else -> "$whole.$fraction"
        }
    }

    /** "1.234.567" with [mark] = '.': a first group of one to three digits, then groups of three. */
    private fun groupedByThrees(text: String, mark: Char): Boolean {
        val groups = text.split(mark)
        if (groups.any { group -> group.isEmpty() || group.any { !it.isDigit() } }) return false
        if (groups.size == 1) return true
        return groups.first().length in 1..3 && groups.drop(1).all { it.length == 3 }
    }

    private fun toMoney(value: BigDecimal, currency: CurrencyCode): Result {
        val digits = Currencies.fractionDigits(currency)
        if (value.signum() == 0) return Result.Success(Money.zero(currency))
        val stripped = value.stripTrailingZeros()
        if (stripped.scale() > digits) return Result.Failure(Reason.TOO_MANY_DECIMALS)
        // Bound the magnitude before shifting the point: an exponent can be arbitrarily large.
        val integerDigits = stripped.precision().toLong() - stripped.scale()
        if (integerDigits + digits > 18) return Result.Failure(Reason.TOO_LARGE)
        val minor = stripped.movePointRight(digits).toBigIntegerExact().toLong()
        if (kotlin.math.abs(minor) > MAX_MINOR) return Result.Failure(Reason.TOO_LARGE)
        return Result.Success(Money(minor, currency))
    }
}
