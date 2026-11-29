package dev.antomanc.tameki.core.data.reminder

import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.recurring.RecurringLifecycle
import java.time.LocalDate

data class ReminderNotification(
    val recurringId: Long,
    val name: String,
    val kind: ReminderKind,
    val on: LocalDate,
)

enum class ReminderKind {
    RENEWAL,
    TRIAL_ENDING,
}

data class AutoLogAction(
    val recurring: Recurring,
    val chargeDate: LocalDate,
)

/**
 * Pure decision logic for the daily renewal worker — unit-tested without WorkManager.
 */
object RenewalReminderLogic {
    fun remindersDue(recurring: List<Recurring>, today: LocalDate): List<ReminderNotification> {
        val out = mutableListOf<ReminderNotification>()
        for (item in recurring) {
            if (item.status == RecurringStatus.CANCELLED || item.status == RecurringStatus.PAUSED) continue
            // The renewal date comes from the shared schedule, so a stored next date the worker has
            // not advanced yet still reminds about the real next renewal.
            val renewal = RecurringLifecycle.reminders(item, today).renewal
            if (renewal != null) {
                val (on, daysBefore) = renewal
                if (!on.minusDays(daysBefore.toLong()).isAfter(today)) {
                    out += ReminderNotification(item.id, item.name, ReminderKind.RENEWAL, on)
                }
            }
            val trial = item.trialEndsOn
            if (trial != null && item.status == RecurringStatus.TRIAL && item.endsOn == null) {
                // Notify from 3 days before through the end date.
                val windowStart = trial.minusDays(3)
                if (!today.isBefore(windowStart) && !today.isAfter(trial)) {
                    out += ReminderNotification(item.id, item.name, ReminderKind.TRIAL_ENDING, trial)
                }
            }
        }
        return out
    }

    fun autoLogsDue(recurring: List<Recurring>, today: LocalDate): List<AutoLogAction> =
        recurring.filter { item ->
            item.autoLog &&
                item.status != RecurringStatus.CANCELLED &&
                item.status != RecurringStatus.PAUSED &&
                !item.nextDate.isAfter(today) &&
                item.endsOn?.let { item.nextDate.isAfter(it) } != true
        }.map { AutoLogAction(it, it.nextDate) }
}
