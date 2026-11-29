package dev.antomanc.tameki.core.model.refund

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Split
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.countsAsIncome
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Test

class RefundLedgerTest {
    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")

    private fun expense(id: Long, minor: Long, day: Int = 5, currency: CurrencyCode = eur, categoryId: Long? = 7) =
        Transaction(
            id = id,
            kind = TransactionKind.EXPENSE,
            amount = Money(minor, currency),
            accountId = 1,
            categoryId = categoryId,
            merchant = "Zalando",
            occurredAt = LocalDateTime.of(2026, 10, day, 12, 0),
        )

    private fun refund(id: Long, minor: Long, of: Long?, day: Int = 20, month: Int = 11, currency: CurrencyCode = eur) =
        Transaction(
            id = id,
            kind = TransactionKind.INCOME,
            amount = Money(minor, currency),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, month, day, 9, 0),
            refundOf = of,
        )

    @Test
    fun netCostIsTheExpenseMinusItsRefunds() {
        val journal = listOf(expense(1, 8_000), refund(2, 3_000, of = 1))
        val net = RefundLedger.netCost(journal[0], journal)
        assertThat(net.expense).isEqualTo(Money(8_000, eur))
        assertThat(net.refunded).isEqualTo(Money(3_000, eur))
        assertThat(net.net).isEqualTo(Money(5_000, eur))
        assertThat(net.hasRefunds).isTrue()
    }

    @Test
    fun anExpenseWithoutRefundsCostsItsAmount() {
        val journal = listOf(expense(1, 8_000), refund(2, 3_000, of = null))
        val net = RefundLedger.netCost(journal[0], journal)
        assertThat(net.hasRefunds).isFalse()
        assertThat(net.net).isEqualTo(Money(8_000, eur))
    }

    @Test
    fun refundsNeverGiveBackMoreThanTheExpenseInArrivalOrder() {
        // Written around the rule (an old import): 50 + 50 against 80 credits 50, then 30.
        val journal = listOf(
            expense(1, 8_000),
            refund(3, 5_000, of = 1, day = 25),
            refund(2, 5_000, of = 1, day = 20),
            refund(4, 1_000, of = 1, day = 28),
        )
        val credits = RefundLedger.credits(journal)
        assertThat(credits.map { it.refundId to it.amount.minor }).containsExactly(2L to 5_000L, 3L to 3_000L).inOrder()
        assertThat(credits.map { it.closesExpense }).containsExactly(false, true).inOrder()
        assertThat(RefundLedger.netCost(journal[0], journal).net).isEqualTo(Money(0, eur))
    }

    @Test
    fun malformedLinksAreIgnored() {
        val journal = listOf(
            expense(1, 8_000),
            expense(5, 2_000, currency = usd),
            // The expense was deleted.
            refund(2, 1_000, of = 99),
            // Another currency.
            refund(3, 1_000, of = 5),
            // An expense pointing at an expense.
            expense(4, 500).copy(refundOf = 1),
            // Pointing at itself.
            refund(6, 500, of = 6),
        )
        assertThat(RefundLedger.credits(journal)).isEmpty()
    }

    @Test
    fun aCreditIsDatedOnItsRefundAndSharesTheExpensesCategories() {
        val split = expense(1, 10_000).copy(
            splits = listOf(Split(7, Money(7_500, eur)), Split(8, Money(2_500, eur))),
        )
        val credit = RefundLedger.credits(listOf(split, refund(2, 4_000, of = 1))).single()
        assertThat(credit.on).isEqualTo(LocalDate.of(2026, 11, 20))
        assertThat(credit.categoryShares()).containsExactly(7L to Money(3_000, eur), 8L to Money(1_000, eur))
        assertThat(credit.amountFor(setOf(8L))).isEqualTo(Money(1_000, eur))
        assertThat(credit.amountFor(emptySet())).isEqualTo(Money(4_000, eur))
        assertThat(credit.amountFor(setOf(99L))).isEqualTo(Money(0, eur))
    }

    @Test
    fun aConvertedCreditKeepsItsSharesInProportion() {
        val split = expense(1, 10_000, currency = usd).copy(
            splits = listOf(Split(7, Money(5_000, usd)), Split(8, Money(5_000, usd))),
        )
        val credit = RefundLedger.credits(listOf(split, refund(2, 2_000, of = 1, currency = usd))).single()
        val converted = credit.withAmount(Money(1_800, eur))
        assertThat(converted.categoryShares()).containsExactly(7L to Money(900, eur), 8L to Money(900, eur))
    }

    @Test
    fun linkedTotalLeavesTheEditedRefundOut() {
        val journal = listOf(expense(1, 8_000), refund(2, 3_000, of = 1), refund(3, 1_000, of = 1))
        assertThat(RefundLedger.linkedTotal(journal[0], journal)).isEqualTo(Money(4_000, eur))
        assertThat(RefundLedger.linkedTotal(journal[0], journal, excludingRefundId = 2)).isEqualTo(Money(1_000, eur))
    }

    @Test
    fun aLinkedRefundIsNotIncome() {
        assertThat(refund(1, 100, of = 5).countsAsIncome()).isFalse()
        assertThat(refund(1, 100, of = null).countsAsIncome()).isTrue()
        assertThat(refund(1, 100, of = null).copy(source = TransactionSource.OPENING_BALANCE).countsAsIncome()).isFalse()
    }
}
