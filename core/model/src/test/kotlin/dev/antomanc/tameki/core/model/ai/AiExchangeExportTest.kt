package dev.antomanc.tameki.core.model.ai

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Test

class AiExchangeExportTest {
    private val eur = CurrencyCode("EUR")
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val accounts = mapOf(1L to "Card", 2L to "Bank")
    private val categories = mapOf(7L to "Groceries")

    @Test
    fun exportedJournalComesBackThroughTheImportWithItsTransferDestination() {
        val transfer = Transaction(
            id = 1,
            kind = TransactionKind.TRANSFER,
            amount = Money(5_000, eur),
            accountId = 1,
            toAccountId = 2,
            note = "Savings",
            occurredAt = LocalDateTime.of(2026, 11, 18, 9, 30),
        )
        val expense = Transaction(
            id = 2,
            kind = TransactionKind.EXPENSE,
            amount = Money(1_234, eur),
            accountId = 1,
            categoryId = 7,
            merchant = "Esselunga",
            occurredAt = LocalDateTime.of(2026, 11, 17, 18, 5),
        )
        val yen = expense.copy(id = 3, amount = Money(1_200, CurrencyCode("JPY")), categoryId = null)
        val text = AiExchangeExport.transactions(listOf(transfer, expense, yen), accounts, categories)

        // The importer reads amounts with the device's separator; the export must not depend on it.
        for (locale in listOf(Locale.ITALY, Locale.US)) {
            val previous = Locale.getDefault()
            Locale.setDefault(locale)
            try {
                val result = AiExchangeFormat.parse(text, clock = clock)
                assertThat(result.problems).isEmpty()
                val (t, e, y) = result.transactions
                assertThat(t.kind).isEqualTo(TransactionKind.TRANSFER)
                assertThat(t.amount).isEqualTo(Money(5_000, eur))
                assertThat(t.accountHint).isEqualTo("Card")
                assertThat(t.toAccountHint).isEqualTo("Bank")
                assertThat(t.note).isEqualTo("Savings")
                assertThat(t.occurredAt).isEqualTo(LocalDateTime.of(2026, 11, 18, 9, 30))
                assertThat(e.amount).isEqualTo(Money(1_234, eur))
                assertThat(e.categoryHint).isEqualTo("Groceries")
                assertThat(e.merchant).isEqualTo("Esselunga")
                assertThat(e.toAccountHint).isNull()
                assertThat(y.amount).isEqualTo(Money(1_200, CurrencyCode("JPY")))
            } finally {
                Locale.setDefault(previous)
            }
        }
    }

    @Test
    fun plainAmountUsesTheCurrencysMinorDigits() {
        assertThat(AiExchangeExport.plainAmount(Money(5, eur))).isEqualTo("0.05")
        assertThat(AiExchangeExport.plainAmount(Money(-123_456, eur))).isEqualTo("-1234.56")
        assertThat(AiExchangeExport.plainAmount(Money(1_200, CurrencyCode("JPY")))).isEqualTo("1200")
    }

    @Test
    fun everyExportedAmountReadsBackToTheSameMinorUnits() {
        val cases = listOf("EUR", "USD", "JPY", "KWD", "BHD").flatMap { code ->
            listOf(0L, 1L, 5L, 99L, 100L, 999L, 1_000L, 1_234L, 123_456L, 999_999_999L, 99_999_999_999_999L)
                .map { Money(it, CurrencyCode(code)) }
        }
        for (money in cases) {
            val written = AiExchangeExport.plainAmount(money)
            val result = AiExchangeFormat.parse(
                """{"tameki":1,"transactions":[{"amount":"$written","currency":"${money.currency.value}"}]}""",
                clock = clock,
            )
            assertThat(result.problems).isEmpty()
            assertThat(result.transactions.single().amount).isEqualTo(money)
            // The same text as a bare JSON number reads back identically.
            val asNumber = AiExchangeFormat.parse(
                """{"tameki":1,"transactions":[{"amount":$written,"currency":"${money.currency.value}"}]}""",
                clock = clock,
            )
            assertThat(asNumber.transactions.single().amount).isEqualTo(money)
        }
    }

    @Test
    fun plainAmountHandlesThreeDecimalsAndMinLong() {
        assertThat(AiExchangeExport.plainAmount(Money(1_234, CurrencyCode("KWD")))).isEqualTo("1.234")
        assertThat(AiExchangeExport.plainAmount(Money(Long.MIN_VALUE, eur))).isEqualTo("-92233720368547758.08")
    }
}
