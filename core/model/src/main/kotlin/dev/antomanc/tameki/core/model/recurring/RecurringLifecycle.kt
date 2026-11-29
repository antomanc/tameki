package dev.antomanc.tameki.core.model.recurring

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import java.time.LocalDate

/** Running plans renew and remind; paused and cancelled ones do neither. */
val Recurring.isRunning: Boolean
    get() = status == RecurringStatus.ACTIVE || status == RecurringStatus.TRIAL

/**
 * A running plan the user cancelled with one more charge still due ([Recurring.endsOn]): it keeps
 * its calendar, reminder and auto-log for that charge only, then closes.
 */
val Recurring.isEnding: Boolean
    get() = isRunning && endsOn != null

/**
 * What [recurring] charges on [date]: its final charge amount on an ending plan's last day
 * ([Recurring.finalAmount]), its price on every other day.
 */
fun Recurring.amountOn(date: LocalDate): Money =
    finalAmount?.takeIf { endsOn == date } ?: amount

/**
 * [this] as its upcoming charges bill it, for projections only (calendar, budgets, Today, the
 * list row): an ending plan charges nothing but its final charge, so its amount is that charge.
 * Never stored: the plan's own price stays in [Recurring.amount].
 */
fun Recurring.asCharged(): Recurring {
    val charge = finalAmount ?: return this
    return if (isRunning && endsOn != null) copy(amount = charge, finalAmount = null) else this
}

/** The daily worker logs this plan's charges: auto-log is on and there is an account to log them to. */
val Recurring.autoLogs: Boolean
    get() = autoLog && accountId != null

/** The day of month the schedule is anchored on: the stored one, or one derived from the dates. */
fun RecurrenceCalculator.anchorDay(recurring: Recurring): Int =
    recurring.anchorDay ?: derivedAnchorDay(recurring.startDate, recurring.nextDate)

/** The renewal after [renewal] on [recurring]'s schedule (the one auto-log moves to). */
fun RecurrenceCalculator.following(recurring: Recurring, renewal: LocalDate): LocalDate =
    next(renewal, recurring.cycle, anchorDay(recurring))

/**
 * The next renewal as of [today]. A stored [Recurring.nextDate] only moves forward when the daily
 * worker runs (or a charge is auto-logged), so a plan nobody logs could otherwise show a date in
 * the past forever. A renewal due today is still today's.
 */
fun RecurrenceCalculator.currentNext(recurring: Recurring, today: LocalDate): LocalDate {
    var cursor = recurring.nextDate
    val anchor = anchorDay(recurring)
    var guard = 0
    while (cursor.isBefore(today) && guard < 100_000) {
        cursor = next(cursor, recurring.cycle, anchor)
        guard++
    }
    return cursor
}

/**
 * Every renewal of [recurring] in [from]..[to], walking forward from its current next date. An
 * ending plan stops at its final charge ([Recurring.endsOn]).
 */
fun RecurrenceCalculator.upcoming(recurring: Recurring, from: LocalDate, to: LocalDate): List<LocalDate> {
    val out = mutableListOf<LocalDate>()
    var cursor = currentNext(recurring, from)
    val anchor = anchorDay(recurring)
    val last = recurring.endsOn?.let { minOf(it, to) } ?: to
    while (!cursor.isAfter(last) && out.size < 1_000) {
        out += cursor
        cursor = next(cursor, recurring.cycle, anchor)
    }
    return out
}

/** The next [count] renewals of [recurring] from [today]; fewer when the plan ends before them. */
fun RecurrenceCalculator.nextRenewals(recurring: Recurring, today: LocalDate, count: Int): List<LocalDate> {
    val out = mutableListOf<LocalDate>()
    var cursor = currentNext(recurring, today)
    val anchor = anchorDay(recurring)
    repeat(count) {
        if (recurring.endsOn?.let { cursor.isAfter(it) } == true) return out
        out += cursor
        cursor = next(cursor, recurring.cycle, anchor)
    }
    return out
}

/**
 * The edit form's first charge ("Primo addebito") and next renewal. The date picked last wins and
 * the other follows, so the next renewal can never fall before the first charge.
 */
data class PlanDates(val start: LocalDate, val next: LocalDate) {
    /** A new plan's first charge is also its next one; an existing plan keeps its next date unless it would precede [date]. */
    fun withStart(date: LocalDate, isNew: Boolean): PlanDates =
        if (isNew) PlanDates(date, date) else PlanDates(date, maxOf(next, date))

    /** A next renewal before the first charge moves the first charge back to it. */
    fun withNext(date: LocalDate): PlanDates = PlanDates(minOf(start, date), date)
}

/** The reminders a plan should have right now; null fields mean "none". */
data class ReminderPlan(
    /** Renewal day and how many days before it to remind, or null for no renewal reminder. */
    val renewal: Pair<LocalDate, Int>?,
    /** The trial's last day, or null for no trial reminder. */
    val trialEnding: LocalDate?,
)

/**
 * The status transitions of a recurring payment, with their effect on reminders. Pure: the view
 * models apply the result and schedule exactly what [reminders] says, so detail, review and edit
 * can never disagree about what pausing or resuming means.
 *
 * Transitions:
 * - ACTIVE/TRIAL → PAUSED ([pause]) → back to ACTIVE, or TRIAL while the trial runs ([resume]);
 * - ACTIVE/TRIAL/PAUSED → CANCELLED ([cancel], or [confirmCancel] with no charge left)
 *   → ACTIVE/TRIAL ([reactivate]);
 * - ACTIVE/TRIAL/PAUSED → ending ([confirmCancel] with a final charge: still running, with
 *   [Recurring.endsOn]) → CANCELLED once that day has passed ([settle]), or back to a plain
 *   running plan ([reactivate]);
 * - a new or active plan whose trial has not ended is TRIAL; a trial that ended is ACTIVE ([settle]).
 */
object RecurringLifecycle {
    fun pause(r: Recurring): Recurring = if (r.isRunning) r.copy(status = RecurringStatus.PAUSED) else r

    /**
     * A resumed plan renews from [today] on: a paused plan is not charged, so renewals that fell
     * while it was paused are skipped, auto-log or not. Charges that were already due before the
     * pause are not lost: whoever pauses or cancels an auto-log plan logs them first
     * ([needsCatchUpBefore], [dev.antomanc.tameki.core.model.repository.AutoLogger]).
     */
    fun resume(r: Recurring, today: LocalDate): Recurring =
        if (r.status == RecurringStatus.PAUSED) settle(r.copy(status = RecurringStatus.ACTIVE), today) else r

    fun cancel(r: Recurring): Recurring = r.copy(status = RecurringStatus.CANCELLED, endsOn = null, finalAmount = null)

    /**
     * What the confirm step starts from: no charge left, and if the user says one is, the plan's
     * own next renewal and amount.
     */
    fun cancelConfirmation(r: Recurring, today: LocalDate): CancelConfirmation =
        CancelConfirmation(
            finalChargeDue = false,
            finalChargeOn = maxOf(RecurrenceCalculator.currentNext(r, today), today),
            finalChargeAmount = r.amount,
        )

    /**
     * The plan after the user confirmed in Tameki that they cancelled with the provider. Opening
     * the provider's page changes nothing; only this does. With no charge left the plan closes
     * now ([cancel]). With a final charge the plan keeps running for that charge alone: its next
     * date and [Recurring.endsOn] are the charge's day, [Recurring.finalAmount] the charge's amount
     * when it differs from the price, and its price, price history and anchor stay as they were.
     * It closes once that charge is behind it ([settle]); meanwhile it has no trial reminder
     * ([reminders]). Returns null for an invalid confirmation.
     *
     * [finalChargeLogged] says the final charge is already in the books: an auto-log charge
     * logged on that very day (today) before the user confirmed. The plan then closes now, since
     * putting the day back on the schedule would project a charge that already happened; the
     * caller corrects the logged amount if it differs ([dev.antomanc.tameki.core.model.repository.AutoLogger.recordFinalCharge]).
     *
     * Auto-log charges owed before the final day are the caller's to log first, and only those:
     * see [catchUpThrough].
     */
    fun confirmCancel(
        r: Recurring,
        confirmation: CancelConfirmation,
        today: LocalDate,
        finalChargeLogged: Boolean = false,
    ): Recurring? {
        if (!confirmation.isValid(r, today)) return null
        if (!confirmation.finalChargeDue || finalChargeLogged) return cancel(r)
        val amount = confirmation.finalChargeAmount ?: return null
        return r.copy(
            status = RecurringStatus.ACTIVE,
            nextDate = confirmation.finalChargeOn,
            endsOn = confirmation.finalChargeOn,
            finalAmount = amount.takeIf { it != r.amount },
            anchorDay = RecurrenceCalculator.anchorDay(r),
        )
    }

    /**
     * The last day whose owed auto-log charges must be logged before [confirmation] is applied:
     * today with no charge left or a final charge still ahead, the day before a final charge due
     * today. Logging that final day too would write it at the old price and then put it back on
     * the schedule.
     */
    fun catchUpThrough(confirmation: CancelConfirmation, today: LocalDate): LocalDate =
        if (confirmation.finalChargeDue && !confirmation.finalChargeOn.isAfter(today)) {
            confirmation.finalChargeOn.minusDays(1)
        } else {
            today
        }

    /**
     * True when confirming [confirmation] on [today] must first ask whether its final charge is
     * already logged: a final charge due today on an auto-log plan.
     */
    fun mayHaveLoggedFinalCharge(r: Recurring, confirmation: CancelConfirmation, today: LocalDate): Boolean =
        r.autoLogs && confirmation.finalChargeDue && !confirmation.finalChargeOn.isAfter(today)

    /**
     * Like [resume]: renewals that fell while the plan was cancelled are skipped. An ending plan
     * goes back to renewing as before its cancellation was confirmed.
     */
    fun reactivate(r: Recurring, today: LocalDate): Recurring = when {
        r.status == RecurringStatus.CANCELLED ->
            settle(r.copy(status = RecurringStatus.ACTIVE, endsOn = null, finalAmount = null), today)
        r.isEnding -> settle(r.copy(endsOn = null, finalAmount = null), today)
        else -> r
    }

    /**
     * Whether [r] has auto-log charges due by [today] that the daily worker has not logged yet.
     * Pausing or cancelling stops the worker for the plan, and [resume]/[reactivate] start again
     * from today, so these must be logged before the status changes or they are lost. A cancel
     * confirmation passes [catchUpThrough] as [today].
     */
    fun needsCatchUpBefore(r: Recurring, today: LocalDate): Boolean =
        r.isRunning && r.autoLogs && !r.nextDate.isAfter(today)

    /**
     * Brings a running plan up to [today]: its next date never lies in the past, and its status
     * says TRIAL exactly while a trial end date is still ahead (income has no trial). An ending
     * plan whose final charge is behind it is CANCELLED ([hasEnded]): logged by auto-log, even on
     * the final day itself, or its day passed for a plan nobody logs. An auto-log final charge
     * not logged yet keeps the plan running until it is.
     */
    fun settle(r: Recurring, today: LocalDate): Recurring {
        if (!r.isRunning) return r
        if (hasEnded(r, today)) return cancel(r)
        if (r.endsOn != null && r.autoLogs && r.nextDate.isBefore(today)) {
            // The final charge is owed and not logged yet: moving the date would skip it.
            return withTrialStatus(r, today)
        }
        return withTrialStatus(r.copy(nextDate = RecurrenceCalculator.currentNext(r, today)), today)
    }

    /**
     * True when an ending plan is over as of [today]. A next date after the final charge means
     * that charge is done (auto-log logged it and moved the date on): the plan has nothing left
     * to project, whatever the day. Otherwise it is over once the final day has passed, unless an
     * auto-log charge is still owed on it.
     */
    fun hasEnded(r: Recurring, today: LocalDate): Boolean {
        val ends = r.endsOn ?: return false
        if (!r.isRunning) return false
        if (r.nextDate.isAfter(ends)) return true
        return today.isAfter(ends) && !r.autoLogs
    }

    private fun withTrialStatus(r: Recurring, today: LocalDate): Recurring {
        if (!r.isRunning) return r
        val trialRunning = r.type != RecurringType.INCOME && r.trialEndsOn?.let { !it.isBefore(today) } == true
        val status = if (trialRunning) RecurringStatus.TRIAL else RecurringStatus.ACTIVE
        return r.copy(status = status)
    }

    /**
     * The plan the edit form saves: [draft] over [previous] (null for a new plan), re-anchored and
     * settled as of [today]. The next date is the source of truth for the calendar: moving it from
     * the 10th to the 25th makes every later renewal fall on the 25th, for every cycle unit.
     *
     * The previous anchor survives only while the next date is still on it (the same day, or that
     * day clamped into a short month): a plan on the 31st moved to 30 April stays on the 31st,
     * one moved to the 25th is anchored on the 25th. A new plan takes [draft]'s anchor when it has
     * one (an import that knows the billing day), else derives it from its dates. A next date
     * before the first charge is pulled up to it, so the two never contradict.
     *
     * An auto-log plan whose stored next date is behind [today] (the worker has not caught up yet)
     * keeps it when the form still shows the plan's current renewal: the worker then logs every
     * charge still owed. Settling it here would skip them. See [keepsOwedCharges].
     */
    fun edit(previous: Recurring?, draft: Recurring, today: LocalDate): Recurring {
        // An ending plan's next renewal is its final charge: picking a new date moves both. Any
        // other save keeps the stored final charge, including one already logged (the next date
        // then lies past it and the plan closes here), so a rename never adds a charge.
        val ending = previous?.takeIf { it.isEnding && draft.isRunning }?.endsOn
        if (ending != null) {
            val anchor = RecurrenceCalculator.anchorDay(previous)
            val untouched = draft.nextDate == ending || draft.nextDate == previous.nextDate
            val kept = if (untouched) {
                draft.copy(nextDate = previous.nextDate, endsOn = ending, anchorDay = anchor)
            } else {
                val next = maxOf(draft.nextDate, draft.startDate)
                draft.copy(nextDate = next, endsOn = next, anchorDay = anchor)
            }
            return settle(kept.copy(finalAmount = previous.finalAmount), today)
        }
        if (previous != null && keepsOwedCharges(previous, draft, today)) {
            return withTrialStatus(
                draft.copy(nextDate = previous.nextDate, anchorDay = RecurrenceCalculator.anchorDay(previous)),
                today,
            )
        }
        val next = maxOf(draft.nextDate, draft.startDate)
        val candidate = previous?.let { RecurrenceCalculator.anchorDay(it) }
            ?: draft.anchorDay?.takeIf { it in 1..31 }
            ?: RecurrenceCalculator.derivedAnchorDay(draft.startDate, next)
        val onCandidate = next.dayOfMonth == minOf(candidate, next.lengthOfMonth())
        val anchor = if (onCandidate) candidate else next.dayOfMonth
        return settle(draft.copy(nextDate = next, anchorDay = anchor), today)
    }

    /**
     * True when saving [draft] over [previous] must keep [previous]'s stored next date: the plan
     * auto-logs before and after, it is running, its stored next date is behind [today], the
     * user left the next renewal on the one the app shows (same cycle, same day) and the first
     * charge does not come after the owed charge.
     */
    private fun keepsOwedCharges(previous: Recurring, draft: Recurring, today: LocalDate): Boolean =
        previous.isRunning && draft.isRunning &&
            previous.autoLogs && draft.autoLogs &&
            previous.nextDate.isBefore(today) &&
            draft.cycle == previous.cycle &&
            draft.nextDate == RecurrenceCalculator.currentNext(previous, today) &&
            !previous.nextDate.isBefore(draft.startDate)

    /** What reminders [r] should have as of [today]. Only a running plan reminds. */
    fun reminders(r: Recurring, today: LocalDate): ReminderPlan {
        if (!r.isRunning) return ReminderPlan(renewal = null, trialEnding = null)
        val next = RecurrenceCalculator.currentNext(r, today)
        // An ending plan reminds about its final charge and nothing after it.
        val renewal = if (r.remindDaysBefore >= 0 && r.endsOn?.let { next.isAfter(it) } != true) {
            next to r.remindDaysBefore
        } else {
            null
        }
        val trial = r.trialEndsOn?.takeIf {
            r.status == RecurringStatus.TRIAL && r.endsOn == null && !it.isBefore(today)
        }
        return ReminderPlan(renewal = renewal, trialEnding = trial)
    }
}
