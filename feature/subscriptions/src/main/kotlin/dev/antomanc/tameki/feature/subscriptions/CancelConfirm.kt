package dev.antomanc.tameki.feature.subscriptions

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.recurring.CancelConfirmation
import dev.antomanc.tameki.core.model.recurring.RecurringLifecycle
import dev.antomanc.tameki.core.model.repository.ReminderScheduler
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The «Did you cancel?» sheet. Opening the provider's page changes nothing; the plan, its
 * calendar and its reminders stay as they are until the user confirms here.
 */
data class CancelSheetUi(
    val name: String,
    val currency: CurrencyCode,
    /** One more charge is still due after cancelling. */
    val finalChargeDue: Boolean,
    val finalChargeOn: LocalDate,
    /** Null while the amount field does not parse. */
    val finalChargeAmount: Money?,
    /** The earliest day the final charge can be on. */
    val today: LocalDate,
    val canConfirm: Boolean,
)

/** The plan as it was when the user tapped Cancel, and their answers so far. */
internal data class CancelDraft(val plan: Recurring, val confirmation: CancelConfirmation)

/**
 * The confirm step shared by the detail and the review. Closed (null) → Open ([open]) → Closed
 * again on Not yet ([dismiss]) or on Confirm ([take], which the caller then applies). Taking the
 * draft closes it first, so a double tap on Confirm applies the cancellation once.
 */
internal class CancelDraftHolder {
    private val state = MutableStateFlow<CancelDraft?>(null)
    val draft: StateFlow<CancelDraft?> = state.asStateFlow()

    fun open(plan: Recurring, today: LocalDate) {
        state.value = CancelDraft(plan, RecurringLifecycle.cancelConfirmation(plan, today))
    }

    fun setFinalChargeDue(due: Boolean) = edit { it.copy(finalChargeDue = due) }

    fun setFinalChargeOn(date: LocalDate) = edit { it.copy(finalChargeOn = date) }

    fun setFinalChargeAmount(amount: Money?) = edit { it.copy(finalChargeAmount = amount) }

    fun dismiss() {
        state.value = null
    }

    /** Closes the sheet and hands back the draft, or null when it was not open. */
    fun take(): CancelDraft? {
        val current = state.value ?: return null
        state.value = null
        return current
    }

    private fun edit(change: (CancelConfirmation) -> CancelConfirmation) =
        state.update { draft -> draft?.copy(confirmation = change(draft.confirmation)) }
}

internal fun CancelDraft.toUi(today: LocalDate): CancelSheetUi = CancelSheetUi(
    name = plan.name,
    currency = plan.amount.currency,
    finalChargeDue = confirmation.finalChargeDue,
    finalChargeOn = confirmation.finalChargeOn,
    finalChargeAmount = confirmation.finalChargeAmount,
    today = today,
    canConfirm = confirmation.isValid(plan, today),
)

/** Makes [r]'s reminders exactly what [RecurringLifecycle.reminders] says, for detail and review alike. */
internal suspend fun ReminderScheduler.syncWith(r: Recurring, today: LocalDate) {
    val plan = RecurringLifecycle.reminders(r, today)
    val renewal = plan.renewal
    if (renewal != null) {
        scheduleRecurringReminder(r.id, renewal.first, renewal.second)
    } else {
        cancelRecurringReminder(r.id)
    }
    val trial = plan.trialEnding
    if (trial != null) scheduleTrialEnding(r.id, trial) else cancelTrialEnding(r.id)
}
