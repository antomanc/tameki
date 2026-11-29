package dev.antomanc.tameki.core.model.recurring

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.budget.AvailableToSpendCalculator
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Worth
import dev.antomanc.tameki.core.model.insight.Insight
import dev.antomanc.tameki.core.model.insight.InsightInput
import dev.antomanc.tameki.core.model.insight.SavingsInsights
import java.time.LocalDate
import org.junit.Test

/**
 * Cancelling is confirmed in Tameki, never inferred from opening the provider's page. With a
 * final charge left the plan keeps that one charge (calendar, reminder, auto-log), then closes.
 */
class RecurringCancellationTest {
    private val eur = CurrencyCode("EUR")
    private val today = LocalDate.of(2026, 11, 18)
    private val finalDay = LocalDate.of(2026, 12, 15)
    private val plan = Recurring(
        id = 1,
        type = RecurringType.SUBSCRIPTION,
        name = "Netflix",
        amount = Money(1399, eur),
        cycle = Cycle(1, CycleUnit.MONTH),
        startDate = LocalDate.of(2025, 1, 1),
        nextDate = LocalDate.of(2026, 12, 1),
        anchorDay = 1,
        remindDaysBefore = 2,
    )

    private fun finalCharge(on: LocalDate = finalDay, amount: Money? = Money(1399, eur)) =
        CancelConfirmation(finalChargeDue = true, finalChargeOn = on, finalChargeAmount = amount)

    private fun ending(on: LocalDate = finalDay): Recurring =
        checkNotNull(RecurringLifecycle.confirmCancel(plan, finalCharge(on), today))

    @Test fun theConfirmStepStartsWithNoChargeLeftAndOffersThePlansNextRenewal() {
        val start = RecurringLifecycle.cancelConfirmation(plan, today)
        assertThat(start.finalChargeDue).isFalse()
        assertThat(start.finalChargeOn).isEqualTo(LocalDate.of(2026, 12, 1))
        assertThat(start.finalChargeAmount).isEqualTo(Money(1399, eur))
    }

    @Test fun theOfferedFinalChargeIsNeverBeforeToday() {
        val stale = plan.copy(nextDate = LocalDate.of(2026, 9, 1))
        assertThat(RecurringLifecycle.cancelConfirmation(stale, today).finalChargeOn)
            .isEqualTo(LocalDate.of(2026, 12, 1))
    }

    @Test fun withNoChargeLeftThePlanClosesNowWithoutReminders() {
        val none = RecurringLifecycle.cancelConfirmation(plan, today)
        val closed = checkNotNull(RecurringLifecycle.confirmCancel(plan, none, today))
        assertThat(closed.status).isEqualTo(RecurringStatus.CANCELLED)
        assertThat(closed.endsOn).isNull()
        assertThat(RecurringLifecycle.reminders(closed, today)).isEqualTo(ReminderPlan(null, null))
    }

    @Test fun withAFinalChargeThePlanKeepsRunningForThatChargeAlone() {
        val ending = checkNotNull(RecurringLifecycle.confirmCancel(plan, finalCharge(amount = Money(1599, eur)), today))
        assertThat(ending.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(ending.isEnding).isTrue()
        assertThat(ending.nextDate).isEqualTo(finalDay)
        assertThat(ending.endsOn).isEqualTo(finalDay)
        assertThat(ending.amount).isEqualTo(Money(1599, eur))
        // The anchor stays: reactivating later renews on the 1st again.
        assertThat(ending.anchorDay).isEqualTo(1)
    }

    @Test fun aPausedPlanWithAFinalChargeRunsAgainForIt() {
        val paused = plan.copy(status = RecurringStatus.PAUSED)
        val ending = checkNotNull(RecurringLifecycle.confirmCancel(paused, finalCharge(), today))
        assertThat(ending.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(ending.endsOn).isEqualTo(finalDay)
    }

    @Test fun aFinalChargeInThePastWithoutAnAmountOrInAnotherCurrencyIsRejected() {
        assertThat(RecurringLifecycle.confirmCancel(plan, finalCharge(on = today.minusDays(1)), today)).isNull()
        assertThat(RecurringLifecycle.confirmCancel(plan, finalCharge(amount = null), today)).isNull()
        assertThat(RecurringLifecycle.confirmCancel(plan, finalCharge(amount = Money(0, eur)), today)).isNull()
        assertThat(RecurringLifecycle.confirmCancel(plan, finalCharge(amount = Money(1399, CurrencyCode("USD"))), today))
            .isNull()
        // Today itself is a valid final charge.
        assertThat(RecurringLifecycle.confirmCancel(plan, finalCharge(on = today), today)).isNotNull()
    }

    @Test fun onlyTheFinalChargeIsProjected() {
        val ending = ending()
        assertThat(RecurrenceCalculator.upcoming(ending, today, today.plusYears(1))).containsExactly(finalDay)
        assertThat(RecurrenceCalculator.occurrencesBetween(ending, today, today.plusYears(1))).containsExactly(finalDay)
        assertThat(RecurrenceCalculator.nextRenewals(ending, today, 3)).containsExactly(finalDay)
        assertThat(RecurrenceCalculator.upcoming(ending, finalDay.plusDays(1), today.plusYears(1))).isEmpty()
    }

    @Test fun theFinalChargeKeepsItsReminderAndNothingAfterIt() {
        val ending = ending().copy(status = RecurringStatus.TRIAL, trialEndsOn = today.plusDays(3))
        val plan = RecurringLifecycle.reminders(ending, today)
        assertThat(plan.renewal).isEqualTo(finalDay to 2)
        // Already cancelled: a "trial ends" nudge has nothing left to prevent.
        assertThat(plan.trialEnding).isNull()
        val after = ending.copy(nextDate = LocalDate.of(2027, 1, 1))
        assertThat(RecurringLifecycle.reminders(after, today).renewal).isNull()
    }

    @Test fun thePlanStaysRunningThroughItsFinalDayThenCloses() {
        val ending = ending()
        assertThat(RecurringLifecycle.settle(ending, finalDay).status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(RecurringLifecycle.settle(ending, finalDay).nextDate).isEqualTo(finalDay)
        val closed = RecurringLifecycle.settle(ending, finalDay.plusDays(1))
        assertThat(closed.status).isEqualTo(RecurringStatus.CANCELLED)
        assertThat(closed.endsOn).isNull()
    }

    @Test fun anAutoLogFinalChargeClosesOnlyOnceItIsLogged() {
        val ending = ending().copy(autoLog = true, accountId = 3)
        val dayAfter = finalDay.plusDays(1)
        // Not logged yet: still running, with the owed charge where the worker will find it.
        val owed = RecurringLifecycle.settle(ending, dayAfter)
        assertThat(owed.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(owed.nextDate).isEqualTo(finalDay)
        assertThat(RecurringLifecycle.hasEnded(ending, dayAfter)).isFalse()
        // The worker logged it and moved the date on: now it closes.
        val logged = ending.copy(nextDate = RecurrenceCalculator.following(ending, finalDay))
        assertThat(RecurringLifecycle.hasEnded(logged, dayAfter)).isTrue()
        assertThat(RecurringLifecycle.settle(logged, dayAfter).status).isEqualTo(RecurringStatus.CANCELLED)
    }

    @Test fun reactivatingAnEndingPlanRenewsAsBefore() {
        val back = RecurringLifecycle.reactivate(ending(), today)
        assertThat(back.endsOn).isNull()
        assertThat(back.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(RecurrenceCalculator.nextRenewals(back, today, 3))
            .containsExactly(finalDay, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 2, 1)).inOrder()
    }

    @Test fun reactivatingAClosedPlanClearsItsFinalCharge() {
        val closed = ending().copy(status = RecurringStatus.CANCELLED)
        val back = RecurringLifecycle.reactivate(closed, today)
        assertThat(back.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(back.endsOn).isNull()
    }

    @Test fun editingTheNextDateOfAnEndingPlanMovesItsFinalCharge() {
        val ending = ending()
        val moved = RecurringLifecycle.edit(ending, ending.copy(nextDate = LocalDate.of(2026, 12, 20)), today)
        assertThat(moved.endsOn).isEqualTo(LocalDate.of(2026, 12, 20))
        assertThat(moved.nextDate).isEqualTo(LocalDate.of(2026, 12, 20))
        assertThat(moved.anchorDay).isEqualTo(1)
        assertThat(RecurrenceCalculator.upcoming(moved, today, today.plusYears(1)))
            .containsExactly(LocalDate.of(2026, 12, 20))
    }

    @Test fun anEndingSubscriptionIsNeitherReviewedNorAnInsight() {
        val ending = ending().copy(worth = Worth.UNUSED)
        assertThat(SubscriptionReview.isDue(ending.copy(worth = null), today)).isFalse()
        val insights = SavingsInsights.compute(InsightInput(recurrings = listOf(ending)), today)
        assertThat(insights.filterIsInstance<Insight.UnusedSubscription>()).isEmpty()
    }

    @Test fun theFinalChargeCountsAsAnUpcomingBillInItsMonthOnly() {
        val ending = ending(on = LocalDate.of(2026, 11, 25))
        val november = AvailableToSpendCalculator.compute(
            budgets = emptyList(),
            transactionsThisMonth = emptyList(),
            recurrings = listOf(ending),
            today = today,
            baseCurrency = eur,
        )
        assertThat(november.upcomingRecurring).isEqualTo(Money(1399, eur))
        val december = AvailableToSpendCalculator.compute(
            budgets = emptyList(),
            transactionsThisMonth = emptyList(),
            recurrings = listOf(ending),
            today = LocalDate.of(2026, 12, 2),
            baseCurrency = eur,
        )
        assertThat(december.upcomingRecurring.isZero).isTrue()
    }
}
