package dev.antomanc.tameki.core.model.budget

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Budget
import dev.antomanc.tameki.core.model.entity.BudgetPeriod
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Test

/** Pace on net spending, and one rollover for Today, Save and the widget. */
class RefundPaceRolloverTest {
    private val eur = CurrencyCode("EUR")
    private val budget = Budget(1, "Month", limit = Money(30_000, eur), period = BudgetPeriod.MONTH)
    private val start = LocalDate.of(2026, 11, 1)
    private val end = LocalDate.of(2026, 11, 30)

    @Test
    fun aPurchaseRefundedInFullOnDayOneIsNotAPace() {
        val pace = BudgetPace.evaluate(
            budget = budget,
            spentSoFar = Money(8_000, eur),
            periodStart = start,
            periodEnd = end,
            today = start,
            refunds = Money(8_000, eur),
        )
        assertThat(pace.projected).isEqualTo(Money(0, eur))
        assertThat(pace.status).isEqualTo(PaceStatus.ON_TRACK)
    }

    @Test
    fun theNetProjectionStillWarns() {
        // Day 10 of 30: €150 spent, €30 back → €120 net → €360 projected against €300.
        val pace = BudgetPace.evaluate(budget, Money(15_000, eur), start, end, LocalDate.of(2026, 11, 10), refunds = Money(3_000, eur))
        assertThat(pace.projected).isEqualTo(Money(36_000, eur))
        assertThat(pace.status).isEqualTo(PaceStatus.AT_RISK)
    }

    @Test
    fun overStillComparesWithWhatMayBeSpent() {
        val pace = BudgetPace.evaluate(budget, Money(35_000, eur), start, end, LocalDate.of(2026, 11, 30), refunds = Money(8_000, eur))
        assertThat(pace.status).isEqualTo(PaceStatus.ON_TRACK)
        val over = BudgetPace.evaluate(budget, Money(38_001, eur), start, end, LocalDate.of(2026, 11, 30), refunds = Money(8_000, eur))
        assertThat(over.status).isEqualTo(PaceStatus.OVER)
    }

    @Test
    fun rolloverCountsLastPeriodsRefundsAndNeverGoesNegative() {
        val rolling = budget.copy(rollover = true)
        assertThat(BudgetRollover.unspent(rolling, Money(25_000, eur), Money(8_000, eur))).isEqualTo(Money(13_000, eur))
        assertThat(BudgetRollover.unspent(rolling, Money(50_000, eur), Money(0, eur))).isEqualTo(Money(0, eur))
        assertThat(BudgetRollover.unspent(budget, Money(0, eur), Money(0, eur))).isEqualTo(Money(0, eur))
    }

    @Test
    fun todayUsesTheSameRolloverAsSave() {
        val rolling = budget.copy(rollover = true)
        val today = LocalDate.of(2026, 12, 10)
        val spent = Transaction(
            id = 5,
            kind = TransactionKind.EXPENSE,
            amount = Money(10_000, eur),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 12, 5, 12, 0),
        )
        val hero = AvailableToSpendCalculator.compute(
            budgets = listOf(rolling),
            transactionsThisMonth = listOf(spent),
            recurrings = emptyList(),
            today = today,
            baseCurrency = eur,
            previousMonth = PreviousPeriod(spent = Money(25_000, eur), refunds = Money(8_000, eur)),
        )
        // €300 + (€300 + €80 − €250) carried in − €100 spent.
        assertThat(hero.budgetLimit).isEqualTo(Money(43_000, eur))
        assertThat(hero.amount).isEqualTo(Money(33_000, eur))
        // Without the previous month nothing rolls over (no doubled limit by default).
        val plain = AvailableToSpendCalculator.compute(listOf(rolling), listOf(spent), emptyList(), today, eur)
        assertThat(plain.budgetLimit).isEqualTo(Money(30_000, eur))
    }
}
