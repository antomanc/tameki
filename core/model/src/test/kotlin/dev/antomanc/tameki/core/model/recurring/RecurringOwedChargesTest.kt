package dev.antomanc.tameki.core.model.recurring

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import java.time.LocalDate
import org.junit.Test

/**
 * Saving or changing the status of an auto-log plan never drops a charge the worker still owes:
 * the edit keeps a stored next date behind today, and pause/cancel ask for a catch-up first.
 */
class RecurringOwedChargesTest {
    private val today = LocalDate.of(2026, 11, 18)
    private val monthly = Cycle(1, CycleUnit.MONTH)

    private fun date(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d)

    /** Anchored on the 31st; the worker last stored 31 Oct and has not run since. */
    private fun behind(
        next: LocalDate = date(2026, 10, 31),
        autoLog: Boolean = true,
        accountId: Long? = 1,
        status: RecurringStatus = RecurringStatus.ACTIVE,
    ) = Recurring(
        id = 1,
        type = RecurringType.BILL,
        name = "Affitto",
        amount = Money(65_000, CurrencyCode("EUR")),
        cycle = monthly,
        startDate = date(2026, 1, 31),
        nextDate = next,
        status = status,
        autoLog = autoLog,
        accountId = accountId,
        anchorDay = 31,
    )

    /** What the form submits when the user leaves the date field alone: the renewal it showed. */
    private fun untouched(r: Recurring) = r.copy(nextDate = RecurrenceCalculator.currentNext(r, today))

    @Test fun renamingAnAutoLogPlanTheWorkerIsBehindOnKeepsTheOwedCharge() {
        val before = behind()
        val after = RecurringLifecycle.edit(before, untouched(before).copy(name = "Affitto casa"), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 10, 31))
        assertThat(after.anchorDay).isEqualTo(31)
        assertThat(after.name).isEqualTo("Affitto casa")
    }

    @Test fun severalMissedMonthsAreAllKept() {
        val before = behind(next = date(2026, 8, 31))
        val after = RecurringLifecycle.edit(before, untouched(before), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 8, 31))
        // The worker then logs 31 Aug, 30 Sep, 31 Oct and stops on 30 Nov.
        val walked = generateSequence(after.nextDate) { RecurrenceCalculator.following(after, it) }
            .takeWhile { !it.isAfter(today) }.toList()
        assertThat(walked).containsExactly(date(2026, 8, 31), date(2026, 9, 30), date(2026, 10, 31)).inOrder()
    }

    @Test fun aDateTheUserPickedStillSettles() {
        val before = behind()
        val after = RecurringLifecycle.edit(before, before.copy(nextDate = date(2026, 11, 10)), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 12, 10))
        assertThat(after.anchorDay).isEqualTo(10)
    }

    @Test fun aPlanWithoutAutoLogSettlesAsBefore() {
        val before = behind(autoLog = false)
        val after = RecurringLifecycle.edit(before, untouched(before), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 11, 30))
    }

    @Test fun autoLogWithoutAnAccountLogsNothingSoItSettles() {
        val before = behind(accountId = null)
        val after = RecurringLifecycle.edit(before, untouched(before), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 11, 30))
    }

    @Test fun turningAutoLogOnDoesNotBackLogOldCharges() {
        val before = behind(autoLog = false)
        val after = RecurringLifecycle.edit(before, untouched(before).copy(autoLog = true), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 11, 30))
    }

    @Test fun changingTheCycleSettlesOnTheNewOne() {
        val before = behind()
        val after = RecurringLifecycle.edit(before, untouched(before).copy(cycle = Cycle(1, CycleUnit.YEAR)), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 11, 30))
    }

    @Test fun aFirstChargeAfterTheOwedOneDropsIt() {
        val before = behind()
        val after = RecurringLifecycle.edit(before, untouched(before).copy(startDate = date(2026, 11, 5)), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 11, 30))
    }

    @Test fun aKeptPlanStillFollowsItsTrial() {
        val before = behind().copy(type = RecurringType.SUBSCRIPTION, status = RecurringStatus.TRIAL, trialEndsOn = date(2026, 11, 1))
        val after = RecurringLifecycle.edit(before, untouched(before), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 10, 31))
        assertThat(after.status).isEqualTo(RecurringStatus.ACTIVE)
    }

    @Test fun aPlanTheWorkerIsCurrentOnSavesNormally() {
        val before = behind(next = date(2026, 11, 30))
        val after = RecurringLifecycle.edit(before, untouched(before), today)

        assertThat(after.nextDate).isEqualTo(date(2026, 11, 30))
        assertThat(after.anchorDay).isEqualTo(31)
    }

    @Test fun pausingOrCancellingAnAutoLogPlanWithADueChargeNeedsACatchUpFirst() {
        assertThat(RecurringLifecycle.needsCatchUpBefore(behind(), today)).isTrue()
        assertThat(RecurringLifecycle.needsCatchUpBefore(behind(next = today), today)).isTrue()
        assertThat(RecurringLifecycle.needsCatchUpBefore(behind(next = date(2026, 11, 30)), today)).isFalse()
        assertThat(RecurringLifecycle.needsCatchUpBefore(behind(autoLog = false), today)).isFalse()
        assertThat(RecurringLifecycle.needsCatchUpBefore(behind(accountId = null), today)).isFalse()
        assertThat(RecurringLifecycle.needsCatchUpBefore(behind(status = RecurringStatus.PAUSED), today)).isFalse()
    }

    @Test fun resumingSkipsTheRenewalsThatFellWhileThePlanWasPaused() {
        val paused = behind(next = date(2026, 8, 31), status = RecurringStatus.PAUSED)
        val resumed = RecurringLifecycle.resume(paused, today)

        assertThat(resumed.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(resumed.nextDate).isEqualTo(date(2026, 11, 30))
    }
}
