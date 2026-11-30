package dev.antomanc.tameki.core.model.money

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.money.ImportedAmount.Reason
import dev.antomanc.tameki.core.model.money.ImportedAmount.Result
import java.util.Locale
import org.junit.Test

class ImportedAmountTest {
    private val eur = CurrencyCode("EUR")
    private val jpy = CurrencyCode("JPY")
    private val kwd = CurrencyCode("KWD")

    private fun text(value: String, currency: CurrencyCode = eur) = ImportedAmount.parseText(value, currency)
    private fun number(value: String, currency: CurrencyCode = eur) = ImportedAmount.parseNumber(value, currency)
    private fun minor(result: Result): Long? = (result as? Result.Success)?.money?.minor
    private fun reason(result: Result): Reason? = (result as? Result.Failure)?.reason

    @Test
    fun eurWrittenThreeWaysIsOneAmount() {
        assertThat(minor(text("12.34"))).isEqualTo(1234L)
        assertThat(minor(text("12,34"))).isEqualTo(1234L)
        assertThat(minor(number("12.34"))).isEqualTo(1234L)
    }

    @Test
    fun groupedStringsKeepTheirValue() {
        assertThat(minor(text("1.234,56"))).isEqualTo(123_456L)
        assertThat(minor(text("1,234.56"))).isEqualTo(123_456L)
        assertThat(minor(text("1.234.567,89"))).isEqualTo(123_456_789L)
        assertThat(minor(text("1,234,567"))).isEqualTo(123_456_700L)
        assertThat(minor(text("1 234,56"))).isEqualTo(123_456L)
        assertThat(minor(text("1 234,56"))).isEqualTo(123_456L)
        assertThat(minor(text("1'234.56"))).isEqualTo(123_456L)
    }

    @Test
    fun lonelyThreeDigitTailIsAmbiguousUnlessTheCurrencySettlesIt() {
        // No decimals: the tail can only be a thousands group.
        assertThat(minor(text("1.234", jpy))).isEqualTo(1234L)
        assertThat(minor(text("1,234", jpy))).isEqualTo(1234L)
        // Three decimals: a dot is the decimal mark, a comma is not settled.
        assertThat(minor(text("1.234", kwd))).isEqualTo(1234L)
        assertThat(reason(text("1,234", kwd))).isEqualTo(Reason.AMBIGUOUS)
        // Two decimals: "1.234" is 1234 in Italy and 1.234 elsewhere. Refuse both.
        for (written in listOf("1.234", "1,234", "1,000", "12.345", "999,999", "12.340")) {
            assertThat(reason(text(written))).isEqualTo(Reason.AMBIGUOUS)
        }
        // Not shaped like a group: plain decimals, rejected for having too many.
        assertThat(reason(text("0.125"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(text("0,125"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(text("12345.678"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(minor(text("0.125", kwd))).isEqualTo(125L)
        // Two marks or a different mark before it settle it.
        assertThat(minor(text("1.000,00"))).isEqualTo(100_000L)
        assertThat(minor(text("1,000.00"))).isEqualTo(100_000L)
        assertThat(minor(text("1,000,000"))).isEqualTo(100_000_000L)
    }

    @Test
    fun resultDoesNotDependOnTheDeviceLocale() {
        val previous = Locale.getDefault()
        try {
            for (locale in listOf(Locale.US, Locale.ITALY, Locale.GERMANY, Locale.FRANCE)) {
                Locale.setDefault(locale)
                assertThat(minor(text("1,234.56"))).isEqualTo(123_456L)
                assertThat(minor(text("12,34"))).isEqualTo(1234L)
                assertThat(reason(text("1.234"))).isEqualTo(Reason.AMBIGUOUS)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun zeroDecimalCurrency() {
        assertThat(minor(number("1234", jpy))).isEqualTo(1234L)
        assertThat(minor(text("1234", jpy))).isEqualTo(1234L)
        assertThat(minor(number("1234.0", jpy))).isEqualTo(1234L)
        assertThat(reason(number("1.234", jpy))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(text("12,5", jpy))).isEqualTo(Reason.TOO_MANY_DECIMALS)
    }

    @Test
    fun threeDecimalCurrency() {
        assertThat(minor(number("1.234", kwd))).isEqualTo(1234L)
        assertThat(minor(text("1.234", kwd))).isEqualTo(1234L)
        assertThat(minor(number("1.2", kwd))).isEqualTo(1200L)
        assertThat(reason(number("1.2345", kwd))).isEqualTo(Reason.TOO_MANY_DECIMALS)
    }

    @Test
    fun jsonNumbersAreReadAsWritten() {
        assertThat(minor(number("19.99"))).isEqualTo(1999L)
        assertThat(minor(number("1.999e1"))).isEqualTo(1999L)
        assertThat(minor(number("1999E-2"))).isEqualTo(1999L)
        assertThat(minor(number("1.234e3", jpy))).isEqualTo(1234L)
        assertThat(minor(number("12.30"))).isEqualTo(1230L)
        assertThat(minor(number("0.1"))).isEqualTo(10L)
        assertThat(minor(number("0"))).isEqualTo(0L)
        assertThat(minor(number("1.0e0"))).isEqualTo(100L)
    }

    @Test
    fun jsonNumbersNeverUseGroupingHeuristics() {
        assertThat(reason(number("1.234"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(number("1.234", jpy))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(number("0.125"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(number("12,5"))).isEqualTo(Reason.UNREADABLE)
        assertThat(reason(number("1,234.5"))).isEqualTo(Reason.UNREADABLE)
    }

    @Test
    fun excessDecimalsAreRejectedNeverRounded() {
        assertThat(reason(number("12.345"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(number("12.3450001"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(text("12.3456"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(text("1.234,567"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(number("1e-9"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        assertThat(reason(number("1e-999999999"))).isEqualTo(Reason.TOO_MANY_DECIMALS)
        // Trailing zeros carry no information.
        assertThat(minor(number("12.3400"))).isEqualTo(1234L)
        assertThat(minor(text("12,3400"))).isEqualTo(1234L)
    }

    @Test
    fun hugeValuesAreAnExplicitError() {
        assertThat(reason(number("92233720368547758.07"))).isEqualTo(Reason.TOO_LARGE)
        assertThat(reason(number("9223372036854775807"))).isEqualTo(Reason.TOO_LARGE)
        assertThat(reason(number("1e30"))).isEqualTo(Reason.TOO_LARGE)
        assertThat(reason(number("1e999999999"))).isEqualTo(Reason.TOO_LARGE)
        assertThat(reason(number("-1e999999999"))).isEqualTo(Reason.TOO_LARGE)
        assertThat(reason(text("99999999999999999999,99"))).isEqualTo(Reason.TOO_LARGE)
        assertThat(reason(number("1000000000000.01"))).isEqualTo(Reason.TOO_LARGE)
        assertThat(minor(number("1000000000000"))).isEqualTo(ImportedAmount.MAX_MINOR)
        assertThat(minor(number("999999999999.99"))).isEqualTo(99_999_999_999_999L)
    }

    @Test
    fun negativeValuesKeepTheirSign() {
        assertThat(minor(number("-12.34"))).isEqualTo(-1234L)
        assertThat(minor(text("-12,34"))).isEqualTo(-1234L)
        assertThat(minor(text("−12,34"))).isEqualTo(-1234L)
        assertThat(minor(text("(12.34)"))).isEqualTo(-1234L)
        assertThat(minor(text("+12.34"))).isEqualTo(1234L)
        assertThat(minor(text("-1.234,56"))).isEqualTo(-123_456L)
    }

    @Test
    fun currencyMarksAreIgnoredButNothingElse() {
        assertThat(minor(text("€ 12,50"))).isEqualTo(1250L)
        assertThat(minor(text("12,50 €"))).isEqualTo(1250L)
        assertThat(minor(text("EUR 12.50"))).isEqualTo(1250L)
        assertThat(minor(text("12.50 EUR"))).isEqualTo(1250L)
        assertThat(minor(text("$12.50"))).isEqualTo(1250L)
    }

    @Test
    fun malformedTextIsUnreadable() {
        for (bad in listOf(
            "", " ", "-", "abc", "9-30", "1-2", "1.2.3", "1,2,3", "12e3", "1e2", "1.234,56,7",
            "1,23.456,78", "12 34", "1.,2", "12.", "12,", "--5", "1..2", "NaN", "Infinity", "0x10", "1_000",
        )) {
            assertThat(reason(text(bad))).isEqualTo(Reason.UNREADABLE)
        }
        for (bad in listOf("", "abc", "9-30", "NaN", "Infinity", "0x10", "1e", "--5", "1_000", "١٢")) {
            assertThat(reason(number(bad))).isEqualTo(Reason.UNREADABLE)
        }
    }
}
