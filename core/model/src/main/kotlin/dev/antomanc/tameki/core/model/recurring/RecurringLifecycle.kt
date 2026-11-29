package dev.antomanc.tameki.core.model.recurring

import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import java.time.LocalDate

/** Running plans renew and remind; paused and cancelled ones do neither. */
val Recurring.isRunning: Boolean
    get() = status == RecurringStatus.ACTIVE || status == RecurringStatus.TRIAL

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

/** Every renewal of [recurring] in [from]..[to], walking forward from its current next date. */
fun RecurrenceCalculator.upcoming(recurring: Recurring, from: LocalDate, to: LocalDate): List<LocalDate> {
    val out = mutableListOf<LocalDate>()
    var cursor = currentNext(recurring, from)
    val anchor = anchorDay(recurring)
    while (!cursor.isAfter(to) && out.size < 1_000) {
        out += cursor
        cursor = next(cursor, recurring.cycle, anchor)
    }
    return out
}

/** The next [count] renewals of [recurring] from [today]. */
fun RecurrenceCalculator.nextRenewals(recurring: Recurring, today: LocalDate, count: Int): List<LocalDate> {
    val out = mutableListOf<LocalDate>()
    var cursor = currentNext(recurring, today)
    val anchor = anchorDay(recurring)
    repeat(count) {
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
 * - ACTIVE/TRIAL/PAUSED → CANCELLED ([cancel]) → ACTIVE/TRIAL ([reactivate]);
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

    fun cancel(r: Recurring): Recurring = r.copy(status = RecurringStatus.CANCELLED)

    /** Like [resume]: renewals that fell while the plan was cancelled are skipped. */
    fun reactivate(r: Recurring, today: LocalDate): Recurring =
        if (r.status == RecurringStatus.CANCELLED) settle(r.copy(status = RecurringStatus.ACTIVE), today) else r

    /**
     * Whether [r] has auto-log charges due by [today] that the daily worker has not logged yet.
     * Pausing or cancelling stops the worker for the plan, and [resume]/[reactivate] start again
     * from today, so these must be logged before the status changes or they are lost.
     */
    fun needsCatchUpBefore(r: Recurring, today: LocalDate): Boolean =
        r.isRunning && r.autoLogs && !r.nextDate.isAfter(today)

    /**
     * Brings a running plan up to [today]: its next date never lies in the past, and its status
     * says TRIAL exactly while a trial end date is still ahead (income has no trial).
     */
    fun settle(r: Recurring, today: LocalDate): Recurring {
        if (!r.isRunning) return r
        return withTrialStatus(r.copy(nextDate = RecurrenceCalculator.currentNext(r, today)), today)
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
        val renewal = if (r.remindDaysBefore >= 0) {
            RecurrenceCalculator.currentNext(r, today) to r.remindDaysBefore
        } else {
            null
        }
        val trial = r.trialEndsOn?.takeIf { r.status == RecurringStatus.TRIAL && !it.isBefore(today) }
        return ReminderPlan(renewal = renewal, trialEnding = trial)
    }
}
