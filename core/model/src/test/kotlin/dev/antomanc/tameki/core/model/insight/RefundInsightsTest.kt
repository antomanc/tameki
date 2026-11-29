package dev.antomanc.tameki.core.model.insight

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.refund.RefundLedger
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Test

/** A refund is neither spending nor income for an insight: it gives back part of an expense. */
class RefundInsightsTest {
    private val eur = CurrencyCode("EUR")
    private val today = LocalDate.of(2026, 11, 18)

    private fun expense(id: Long, minor: Long, day: Int, month: Int, merchant: String? = null) = Transaction(
        id = id,
        kind = TransactionKind.EXPENSE,
        amount = Money(minor, eur),
        accountId = 1,
        categoryId = 7,
        merchant = merchant,
        occurredAt = LocalDateTime.of(2026, month, day, 12, 0),
    )

    private fun refund(id: Long, minor: Long, of: Long, day: Int = 15) = Transaction(
        id = id,
        kind = TransactionKind.INCOME,
        amount = Money(minor, eur),
        accountId = 1,
        occurredAt = LocalDateTime.of(2026, 11, day, 12, 0),
        refundOf = of,
    )

    private val trailing = listOf(expense(11, 10_000, 5, 8), expense(12, 10_000, 5, 9), expense(13, 10_000, 5, 10))

    @Test
    fun aPurchaseRefundedThisMonthIsNoSpike() {
        val coat = expense(1, 30_000, 10, 11)
        val credits = RefundLedger.credits(listOf(coat, refund(2, 20_000, of = 1)))
        val spiking = SavingsInsights.compute(
            InsightInput(transactionsThisMonth = listOf(coat), transactionsTrailingThreeMonths = trailing),
            today,
        )
        assertThat(spiking.filterIsInstance<Insight.CategorySpike>()).hasSize(1)
        val netted = SavingsInsights.compute(
            InsightInput(
                transactionsThisMonth = listOf(coat),
                transactionsTrailingThreeMonths = trailing,
                refundsThisMonth = credits,
            ),
            today,
        )
        assertThat(netted.filterIsInstance<Insight.CategorySpike>()).isEmpty()
    }

    @Test
    fun aRefundedMonthLowersTheAverageItIsComparedWith() {
        // October's 100 was refunded in full: the average is 200/3, so 120 this month is a spike.
        val octoberRefund = refund(20, 10_000, of = 13).copy(occurredAt = LocalDateTime.of(2026, 10, 20, 12, 0))
        val credits = RefundLedger.credits(trailing + octoberRefund)
        val insights = SavingsInsights.compute(
            InsightInput(
                transactionsThisMonth = listOf(expense(1, 12_000, 10, 11)),
                transactionsTrailingThreeMonths = trailing,
                refundsTrailingThreeMonths = credits,
            ),
            today,
        )
        assertThat(insights.filterIsInstance<Insight.CategorySpike>().single().average).isEqualTo(Money(6_667, eur))
    }

    @Test
    fun aPurchaseRefundedInFullIsNotAHabit() {
        val coffees = (1..8).map { expense(it.toLong(), 250, it, 11, merchant = "CoffeeBar") }
        val refunded = coffees + refund(50, 250, of = 1)
        val fully = RefundLedger.credits(refunded).filter { it.closesExpense }.map { it.expense.id }.toSet()
        val insights = SavingsInsights.compute(
            InsightInput(transactionsThisMonth = coffees, fullyRefundedExpenseIds = fully),
            today,
        )
        // Seven left: below the eight a habit needs.
        assertThat(insights.filterIsInstance<Insight.SmallFrequentSpend>()).isEmpty()
    }

    @Test
    fun aPartlyRefundedPurchaseCountsForWhatItStillCosts() {
        val coffees = (1..8).map { expense(it.toLong(), 250, it, 11, merchant = "CoffeeBar") }
        val journal = coffees + refund(50, 100, of = 1)
        val credits = RefundLedger.credits(journal)
        val insights = SavingsInsights.compute(
            InsightInput(
                transactionsThisMonth = coffees,
                fullyRefundedExpenseIds = credits.filter { it.closesExpense }.map { it.expense.id }.toSet(),
                refundedByExpense = credits.groupBy { it.expense.id }
                    .mapValues { (_, list) -> Money(list.sumOf { it.amount.minor }, eur) },
            ),
            today,
        )
        // 8 × €2.50 − €1.00 back: €19.00 a month, not €20.00.
        val habit = insights.filterIsInstance<Insight.SmallFrequentSpend>().single()
        assertThat(habit.monthly).isEqualTo(Money(1_900, eur))
    }
}
