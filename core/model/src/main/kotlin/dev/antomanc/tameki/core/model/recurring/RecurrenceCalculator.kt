package dev.antomanc.tameki.core.model.recurring

import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.Recurring
import java.time.LocalDate
import kotlin.math.min

/**
 * Calendar math for renewals.
 * Month-end anchors (31st) clamp into shorter months then snap back when the month allows it,
 * so a rent due on the 31st does not drift to the 28th forever after February.
 */
object RecurrenceCalculator {
    fun next(date: LocalDate, cycle: Cycle, anchorDayOfMonth: Int = date.dayOfMonth): LocalDate =
        advance(date, cycle, anchorDayOfMonth)

    /**
     * Every renewal of [recurring] in [from]..[to]. Walks forward from the stored next date with
     * the plan's anchor day, like every other schedule read ([upcoming], [currentNext], auto-log),
     * so a next date the user moved is followed everywhere, not the start date's old calendar.
     */
    fun occurrencesBetween(recurring: Recurring, from: LocalDate, to: LocalDate): List<LocalDate> {
        require(!to.isBefore(from)) { "to must be on or after from" }
        return upcoming(recurring, from, to)
    }

    /**
     * The anchor day for a plan that has none stored yet. The next date wins (the user can move
     * it independently of the start date); the start day only wins when the next date is that
     * day clamped into a short month, so a plan due on the 31st snaps back after February.
     */
    fun derivedAnchorDay(startDate: LocalDate, nextDate: LocalDate): Int {
        val startDay = startDate.dayOfMonth
        val clamped = min(startDay, nextDate.lengthOfMonth())
        return if (nextDate.dayOfMonth == clamped) startDay else nextDate.dayOfMonth
    }

    private fun advance(date: LocalDate, cycle: Cycle, anchorDayOfMonth: Int): LocalDate =
        when (cycle.unit) {
            CycleUnit.DAY -> date.plusDays(cycle.every.toLong())
            CycleUnit.WEEK -> date.plusWeeks(cycle.every.toLong())
            CycleUnit.MONTH -> addMonthsAnchored(date, cycle.every, anchorDayOfMonth)
            CycleUnit.YEAR -> addMonthsAnchored(date, cycle.every * 12, anchorDayOfMonth)
        }

    private fun addMonthsAnchored(date: LocalDate, months: Int, anchorDayOfMonth: Int): LocalDate {
        val shifted = date.plusMonths(months.toLong())
        val day = min(anchorDayOfMonth, shifted.lengthOfMonth())
        return shifted.withDayOfMonth(day)
    }
}
