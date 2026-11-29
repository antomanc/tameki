package dev.antomanc.tameki.core.model.recurring

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringType
import java.time.LocalDate
import org.junit.Test

/** Moving the next renewal moves the calendar, the same way for every reader of the schedule. */
class RecurringRescheduleTest {
    private val today = LocalDate.of(2026, 11, 29)
    private val monthly = Cycle(1, CycleUnit.MONTH)

    private fun plan(
        start: LocalDate,
        next: LocalDate,
        cycle: Cycle = monthly,
        anchorDay: Int? = null,
    ) = Recurring(
        id = 1,
        type = RecurringType.SUBSCRIPTION,
        name = "Plan",
        amount = Money(999, CurrencyCode("EUR")),
        cycle = cycle,
        startDate = start,
        nextDate = next,
        anchorDay = anchorDay,
    )

    private fun date(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d)

    /** What auto-log does: charge the stored next date, then store the following one. */
    private fun autoLogWalk(r: Recurring, count: Int): List<LocalDate> {
        val out = mutableListOf<LocalDate>()
        var current = r
        repeat(count) {
            out += current.nextDate
            current = current.copy(nextDate = RecurrenceCalculator.following(current, current.nextDate))
        }
        return out
    }

    @Test fun movingAMonthlyPlanFromThe10thToThe25thMovesEveryLaterRenewal() {
        val before = plan(start = date(2025, 1, 10), next = date(2026, 12, 10))
        val after = RecurringLifecycle.edit(before, before.copy(nextDate = date(2026, 12, 25)), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 12, 25))
        assertThat(after.anchorDay).isEqualTo(25)
        val expected = listOf(date(2026, 12, 25), date(2027, 1, 25), date(2027, 2, 25))
        assertThat(RecurrenceCalculator.nextRenewals(after, today, 3)).containsExactlyElementsIn(expected).inOrder()
        assertThat(autoLogWalk(after, 3)).containsExactlyElementsIn(expected).inOrder()
        assertThat(RecurrenceCalculator.occurrencesBetween(after, today, date(2027, 2, 28)))
            .containsExactlyElementsIn(expected).inOrder()
        assertThat(RecurringLifecycle.reminders(after, today).renewal?.first).isEqualTo(date(2026, 12, 25))
    }

    @Test fun aPlanMovedToThe31stClampsInShortMonthsAndComesBack() {
        val before = plan(start = date(2025, 1, 10), next = date(2026, 12, 10))
        val after = RecurringLifecycle.edit(before, before.copy(nextDate = date(2026, 12, 31)), today)

        val expected = listOf(
            date(2026, 12, 31),
            date(2027, 1, 31),
            date(2027, 2, 28),
            date(2027, 3, 31),
            date(2027, 4, 30),
            date(2027, 5, 31),
        )
        // The start day (10th) must not pull the schedule back, and April must not make it the 30th.
        assertThat(autoLogWalk(after, 6)).containsExactlyElementsIn(expected).inOrder()
        assertThat(RecurrenceCalculator.nextRenewals(after, today, 6)).containsExactlyElementsIn(expected).inOrder()
    }

    @Test fun aStoredNextDateClampedIntoAprilKeepsTheAnchorAfterTheWorkerAdvancedIt() {
        // As stored after auto-log moved a 31st plan to 30 April: the anchor lives in the row.
        val stored = plan(start = date(2025, 1, 10), next = date(2027, 4, 30), anchorDay = 31)
        assertThat(RecurrenceCalculator.following(stored, stored.nextDate)).isEqualTo(date(2027, 5, 31))
    }

    @Test fun leapYearFebruaryTakesThe29th() {
        val r = plan(start = date(2024, 1, 31), next = date(2024, 1, 31))
        assertThat(autoLogWalk(RecurringLifecycle.edit(null, r, date(2024, 1, 1)), 3))
            .containsExactly(date(2024, 1, 31), date(2024, 2, 29), date(2024, 3, 31)).inOrder()
    }

    @Test fun movingA31stPlanToTheLastDayOfAShortMonthKeepsThe31st() {
        val before = plan(start = date(2025, 1, 31), next = date(2026, 12, 31), anchorDay = 31)
        val after = RecurringLifecycle.edit(before, before.copy(nextDate = date(2027, 4, 30)), today)
        assertThat(after.anchorDay).isEqualTo(31)
        assertThat(RecurrenceCalculator.nextRenewals(after, today, 2))
            .containsExactly(date(2027, 4, 30), date(2027, 5, 31)).inOrder()
    }

    @Test fun savingWithoutMovingTheDateKeepsTheAnchor() {
        val before = plan(start = date(2025, 1, 31), next = date(2027, 2, 28), anchorDay = 31)
        val after = RecurringLifecycle.edit(before, before.copy(name = "Renamed"), today)
        assertThat(after.anchorDay).isEqualTo(31)
        assertThat(after.nextDate).isEqualTo(date(2027, 2, 28))
    }

    @Test fun aYearlyPlanMovedFrom3MarchTo9MarchRenewsEvery9March() {
        val yearly = Cycle(1, CycleUnit.YEAR)
        val before = plan(start = date(2024, 3, 3), next = date(2027, 3, 3), cycle = yearly)
        val after = RecurringLifecycle.edit(before, before.copy(nextDate = date(2027, 3, 9)), today)
        val expected = listOf(date(2027, 3, 9), date(2028, 3, 9), date(2029, 3, 9))
        assertThat(RecurrenceCalculator.nextRenewals(after, today, 3)).containsExactlyElementsIn(expected).inOrder()
        assertThat(autoLogWalk(after, 3)).containsExactlyElementsIn(expected).inOrder()
    }

    @Test fun aYearlyPlanOn29FebruaryRenewsOn28AndComesBackInLeapYears() {
        val yearly = Cycle(1, CycleUnit.YEAR)
        val before = plan(start = date(2020, 2, 29), next = date(2027, 2, 28), cycle = yearly, anchorDay = 29)
        assertThat(autoLogWalk(before, 2)).containsExactly(date(2027, 2, 28), date(2028, 2, 29)).inOrder()
    }

    @Test fun everyTwoMonthsOnThe31stSkipsAndClampsWithoutDrifting() {
        val bimonthly = Cycle(2, CycleUnit.MONTH)
        val before = plan(start = date(2025, 1, 5), next = date(2026, 12, 5), cycle = bimonthly)
        val after = RecurringLifecycle.edit(before, before.copy(nextDate = date(2026, 12, 31)), today)
        assertThat(autoLogWalk(after, 4))
            .containsExactly(date(2026, 12, 31), date(2027, 2, 28), date(2027, 4, 30), date(2027, 6, 30))
            .inOrder()
        assertThat(RecurrenceCalculator.following(after.copy(nextDate = date(2027, 6, 30)), date(2027, 6, 30)))
            .isEqualTo(date(2027, 8, 31))
    }

    @Test fun aWeeklyPlanMovedToAThursdayRenewsEveryOtherThursday() {
        val biweekly = Cycle(2, CycleUnit.WEEK)
        val before = plan(start = date(2026, 1, 5), next = date(2026, 11, 30), cycle = biweekly)
        val after = RecurringLifecycle.edit(before, before.copy(nextDate = date(2026, 12, 3)), today)
        val expected = listOf(date(2026, 12, 3), date(2026, 12, 17), date(2026, 12, 31))
        assertThat(RecurrenceCalculator.nextRenewals(after, today, 3)).containsExactlyElementsIn(expected).inOrder()
        assertThat(autoLogWalk(after, 3)).containsExactlyElementsIn(expected).inOrder()
    }

    @Test fun aDailyPlanMovedStepsFromTheNewDate() {
        val everyThreeDays = Cycle(3, CycleUnit.DAY)
        val before = plan(start = date(2026, 1, 1), next = date(2026, 11, 30), cycle = everyThreeDays)
        val after = RecurringLifecycle.edit(before, before.copy(nextDate = date(2026, 12, 1)), today)
        assertThat(autoLogWalk(after, 3)).containsExactly(date(2026, 12, 1), date(2026, 12, 4), date(2026, 12, 7)).inOrder()
    }

    @Test fun switchingAWeeklyPlanToMonthlyAnchorsOnTheNextDate() {
        val before = plan(start = date(2026, 1, 5), next = date(2026, 12, 3), cycle = Cycle(1, CycleUnit.WEEK), anchorDay = 5)
        val after = RecurringLifecycle.edit(before, before.copy(cycle = monthly), today)
        assertThat(RecurrenceCalculator.nextRenewals(after, today, 2))
            .containsExactly(date(2026, 12, 3), date(2027, 1, 3)).inOrder()
    }

    @Test fun aNextDateMovedIntoThePastSettlesOnTheNewCalendar() {
        val before = plan(start = date(2025, 1, 10), next = date(2026, 12, 10))
        val after = RecurringLifecycle.edit(before, before.copy(nextDate = date(2026, 10, 25)), today)
        assertThat(after.nextDate).isEqualTo(date(2026, 12, 25))
        assertThat(after.anchorDay).isEqualTo(25)
    }

    @Test fun aNextDateBeforeTheFirstChargeIsPulledUpToIt() {
        val draft = plan(start = date(2026, 12, 20), next = date(2026, 12, 5))
        val saved = RecurringLifecycle.edit(null, draft, today)
        assertThat(saved.nextDate).isEqualTo(date(2026, 12, 20))
        assertThat(saved.anchorDay).isEqualTo(20)
    }

    @Test fun aNewPlanStartingOnThe31stIsAnchoredThere() {
        val draft = plan(start = date(2026, 8, 31), next = date(2026, 8, 31))
        val saved = RecurringLifecycle.edit(null, draft, today)
        assertThat(saved.anchorDay).isEqualTo(31)
        assertThat(saved.nextDate).isEqualTo(date(2026, 11, 30))
        assertThat(RecurrenceCalculator.following(saved, saved.nextDate)).isEqualTo(date(2026, 12, 31))
    }

    @Test fun derivedAnchorPrefersTheNextDateUnlessItIsTheStartDayClamped() {
        assertThat(RecurrenceCalculator.derivedAnchorDay(date(2026, 1, 10), date(2026, 3, 25))).isEqualTo(25)
        assertThat(RecurrenceCalculator.derivedAnchorDay(date(2026, 1, 31), date(2026, 2, 28))).isEqualTo(31)
        assertThat(RecurrenceCalculator.derivedAnchorDay(date(2026, 1, 31), date(2026, 3, 31))).isEqualTo(31)
        assertThat(RecurrenceCalculator.derivedAnchorDay(date(2026, 1, 10), date(2026, 4, 10))).isEqualTo(10)
    }

    @Test fun aStoredAnchorWinsOverTheDates() {
        val r = plan(start = date(2025, 1, 10), next = date(2027, 4, 30), anchorDay = 31)
        assertThat(RecurrenceCalculator.anchorDay(r)).isEqualTo(31)
    }

    @Test fun pickingTheFirstChargeAfterTheNextDateMovesTheNextDate() {
        val dates = PlanDates(start = date(2025, 1, 10), next = date(2026, 12, 10))
        assertThat(dates.withStart(date(2026, 12, 20), isNew = false))
            .isEqualTo(PlanDates(date(2026, 12, 20), date(2026, 12, 20)))
        assertThat(dates.withStart(date(2025, 3, 1), isNew = false))
            .isEqualTo(PlanDates(date(2025, 3, 1), date(2026, 12, 10)))
        assertThat(dates.withStart(date(2025, 3, 1), isNew = true))
            .isEqualTo(PlanDates(date(2025, 3, 1), date(2025, 3, 1)))
    }

    @Test fun pickingTheNextDateBeforeTheFirstChargeMovesTheFirstCharge() {
        val dates = PlanDates(start = date(2026, 12, 20), next = date(2026, 12, 20))
        assertThat(dates.withNext(date(2026, 12, 5))).isEqualTo(PlanDates(date(2026, 12, 5), date(2026, 12, 5)))
        assertThat(dates.withNext(date(2027, 1, 25))).isEqualTo(PlanDates(date(2026, 12, 20), date(2027, 1, 25)))
    }
}
