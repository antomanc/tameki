package dev.antomanc.tameki.core.model.budget

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Budget
import dev.antomanc.tameki.core.model.entity.BudgetPeriod
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.refund.RefundLedger
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Test

/** Q22: a refund frees margin in the month it arrives; the limit stays what the user set. */
class RefundBudgetTest {
    private val eur = CurrencyCode("EUR")
    private val today = LocalDate.of(2026, 12, 1)

    private val lastMonthsExpense = Transaction(
        id = 1,
        kind = TransactionKind.EXPENSE,
        amount = Money(8_000, eur),
        accountId = 1,
        categoryId = 7,
        occurredAt = LocalDateTime.of(2026, 11, 20, 12, 0),
    )
    private val refund = Transaction(
        id = 2,
        kind = TransactionKind.INCOME,
        amount = Money(8_000, eur),
        accountId = 1,
        occurredAt = LocalDateTime.of(2026, 12, 1, 9, 0),
        refundOf = 1,
    )
    private val budget = Budget(1, "Month", limit = Money(30_000, eur), period = BudgetPeriod.MONTH)

    @Test
    fun aRefundForLastMonthsExpenseAddsToThisMonthsAvailable() {
        val credits = RefundLedger.credits(listOf(lastMonthsExpense, refund))
        val refunds = BudgetRefunds.inPeriod(credits, emptySet(), today, today.withDayOfMonth(31), eur)
        val hero = AvailableToSpendCalculator.compute(
            budgets = listOf(budget),
            transactionsThisMonth = listOf(refund),
            recurrings = emptyList(),
            today = today,
            baseCurrency = eur,
            refundsThisMonth = refunds,
        )
        assertThat(hero.amount).isEqualTo(Money(38_000, eur))
        assertThat(hero.budgetLimit).isEqualTo(Money(30_000, eur))
        assertThat(hero.refundsThisMonth).isEqualTo(Money(8_000, eur))
        // A linked refund is not income.
        assertThat(hero.incomeThisMonth).isEqualTo(Money(0, eur))
    }

    @Test
    fun withoutABudgetTheRefundIsMarginNotIncome() {
        val salary = Transaction(
            id = 3,
            kind = TransactionKind.INCOME,
            amount = Money(100_000, eur),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 12, 1, 8, 0),
        )
        val hero = AvailableToSpendCalculator.compute(
            budgets = emptyList(),
            transactionsThisMonth = listOf(salary, refund),
            recurrings = emptyList(),
            today = today,
            baseCurrency = eur,
            refundsThisMonth = Money(8_000, eur),
        )
        assertThat(hero.incomeThisMonth).isEqualTo(Money(100_000, eur))
        assertThat(hero.amount).isEqualTo(Money(108_000, eur))
    }

    @Test
    fun aRefundOnlyIsNotAPool() {
        val hero = AvailableToSpendCalculator.compute(
            budgets = emptyList(),
            transactionsThisMonth = listOf(refund),
            recurrings = emptyList(),
            today = today,
            baseCurrency = eur,
            refundsThisMonth = Money(8_000, eur),
        )
        assertThat(hero.mode).isEqualTo(HeroMode.SPENT_ONLY)
    }

    @Test
    fun aCategoryBudgetGetsBackOnlyWhatWasSpentInIt() {
        val credits = RefundLedger.credits(listOf(lastMonthsExpense, refund))
        val end = today.withDayOfMonth(31)
        assertThat(BudgetRefunds.inPeriod(credits, setOf(7L), today, end, eur)).isEqualTo(Money(8_000, eur))
        assertThat(BudgetRefunds.inPeriod(credits, setOf(8L), today, end, eur)).isEqualTo(Money(0, eur))
        // Arrived in December: November gets nothing back.
        assertThat(BudgetRefunds.inPeriod(credits, emptySet(), today.minusMonths(1), today.minusDays(1), eur))
            .isEqualTo(Money(0, eur))
    }

    @Test
    fun paceMeasuresSpendingAgainstLimitPlusRefunds() {
        val pace = BudgetPace.evaluate(
            budget = budget,
            spentSoFar = Money(33_000, eur),
            periodStart = today,
            periodEnd = today.withDayOfMonth(31),
            today = today.withDayOfMonth(31),
            refunds = Money(8_000, eur),
        )
        assertThat(pace.limit).isEqualTo(Money(30_000, eur))
        assertThat(pace.available).isEqualTo(Money(38_000, eur))
        assertThat(pace.status).isEqualTo(PaceStatus.ON_TRACK)
        val without = BudgetPace.evaluate(
            budget = budget,
            spentSoFar = Money(33_000, eur),
            periodStart = today,
            periodEnd = today.withDayOfMonth(31),
            today = today.withDayOfMonth(31),
        )
        assertThat(without.status).isEqualTo(PaceStatus.OVER)
    }
}
