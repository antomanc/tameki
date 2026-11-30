package dev.antomanc.tameki.feature.subscriptions

import androidx.lifecycle.SavedStateHandle
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.recurring.CancelConfirmation
import dev.antomanc.tameki.core.model.recurring.RecurringLifecycle
import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.model.refund.RefundRules
import dev.antomanc.tameki.core.model.repository.AutoLogger
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.repository.ReminderScheduler
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
    val refundedMinimum: Money? = null,
)

/** The plan as it was when the user tapped Cancel, and their answers so far. */
internal data class CancelDraft(val plan: Recurring, val confirmation: CancelConfirmation)

/**
 * The confirm step shared by the detail and the review. Closed (null) → Open ([open]) → Closed
 * again on Not yet ([dismiss]) or on Confirm ([take], which the caller then applies). Taking the
 * draft closes it first, so a double tap on Confirm applies the cancellation once.
 *
 * The open draft lives in [handle] too: the user leaves for the provider's page right after
 * opening it, exactly when Android may kill the process, and must find the sheet, with their
 * answers, when they come back. A restored draft reloads its plan with [load]; a plan that is
 * gone closes it.
 */
internal class CancelDraftHolder(
    private val handle: SavedStateHandle,
    scope: CoroutineScope,
    load: suspend (Long) -> Recurring?,
) {
    private val state = MutableStateFlow<CancelDraft?>(null)
    val draft: StateFlow<CancelDraft?> = state.asStateFlow()

    init {
        val savedId = handle.get<Long>(KEY_PLAN)
        if (savedId != null) {
            scope.launch {
                val plan = load(savedId)
                // Closed or replaced while the plan was loading: the newer answer wins.
                if (handle.get<Long>(KEY_PLAN) != savedId || state.value != null) return@launch
                if (plan == null) {
                    dismiss()
                    return@launch
                }
                state.value = CancelDraft(plan, restoredConfirmation(plan))
            }
        }
    }

    /** The id of the plan the open (or still restoring) draft is about, or null. */
    val planId: Long? get() = state.value?.plan?.id ?: handle.get<Long>(KEY_PLAN)

    fun open(plan: Recurring, today: LocalDate) {
        set(CancelDraft(plan, RecurringLifecycle.cancelConfirmation(plan, today)))
    }

    fun setFinalChargeDue(due: Boolean) = edit { it.copy(finalChargeDue = due) }

    fun setFinalChargeOn(date: LocalDate) = edit { it.copy(finalChargeOn = date) }

    fun setFinalChargeAmount(amount: Money?) = edit { it.copy(finalChargeAmount = amount) }

    fun dismiss() = set(null)

    /** Closes the sheet and hands back the draft, or null when it was not open. */
    fun take(): CancelDraft? {
        val current = state.value ?: return null
        set(null)
        return current
    }

    private fun edit(change: (CancelConfirmation) -> CancelConfirmation) {
        val current = state.value ?: return
        set(current.copy(confirmation = change(current.confirmation)))
    }

    private fun set(draft: CancelDraft?) {
        state.value = draft
        if (draft == null) {
            KEYS.forEach { handle.remove<Any>(it) }
            return
        }
        handle[KEY_PLAN] = draft.plan.id
        handle[KEY_DUE] = draft.confirmation.finalChargeDue
        handle[KEY_ON] = draft.confirmation.finalChargeOn.toString()
        handle[KEY_AMOUNT] = draft.confirmation.finalChargeAmount?.minor
    }

    private fun restoredConfirmation(plan: Recurring): CancelConfirmation {
        val on = handle.get<String>(KEY_ON)?.let(::parseDateOrNull) ?: plan.nextDate
        return CancelConfirmation(
            finalChargeDue = handle.get<Boolean>(KEY_DUE) ?: false,
            finalChargeOn = on,
            finalChargeAmount = handle.get<Long>(KEY_AMOUNT)?.let { Money(it, plan.amount.currency) },
        )
    }

    private fun parseDateOrNull(text: String): LocalDate? = try {
        LocalDate.parse(text)
    } catch (_: java.time.format.DateTimeParseException) {
        null
    }

    private companion object {
        const val KEY_PLAN = "cancelDraft.planId"
        const val KEY_DUE = "cancelDraft.finalChargeDue"
        const val KEY_ON = "cancelDraft.finalChargeOn"
        const val KEY_AMOUNT = "cancelDraft.finalChargeMinor"
        val KEYS = listOf(KEY_PLAN, KEY_DUE, KEY_ON, KEY_AMOUNT)
    }
}

/** The plan before and after a confirmed cancellation, for the Undo snackbar. */
internal data class AppliedCancel(val original: Recurring, val cancelled: Recurring)

/**
 * Confirms the cancellation of plan [id] as [confirmation] says, the same way from the detail and
 * the review. Auto-log charges owed before the final day are logged first, and only those
 * ([RecurringLifecycle.catchUpThrough]): a final charge due today is not logged at the old price
 * and then put back on the schedule. If auto-log already logged it today, that charge becomes the
 * final one, at the confirmed amount, and the plan closes ([AutoLogger.recordFinalCharge]).
 * Nothing is written here; the caller stores [AppliedCancel.cancelled].
 */
internal suspend fun confirmedCancel(
    recurrings: RecurringRepository,
    autoLogger: AutoLogger,
    id: Long,
    confirmation: CancelConfirmation,
    today: LocalDate,
): AppliedCancel? {
    val stored = recurrings.get(id) ?: return null
    val through = RecurringLifecycle.catchUpThrough(confirmation, today)
    val original = if (RecurringLifecycle.needsCatchUpBefore(stored, through)) {
        // A failed catch-up is left to the daily worker; the cancellation still goes through.
        runCatchingCancellable { autoLogger.logDueCharges(through) }
        recurrings.get(id) ?: return null
    } else {
        stored
    }
    val amount = confirmation.finalChargeAmount
    val logged = amount != null &&
        RecurringLifecycle.mayHaveLoggedFinalCharge(original, confirmation, today) &&
        runCatchingCancellable { autoLogger.recordFinalCharge(id, confirmation.finalChargeOn, amount) }
            .getOrDefault(false)
    val cancelled = RecurringLifecycle.confirmCancel(original, confirmation, today, finalChargeLogged = logged)
        ?: return null
    return AppliedCancel(original, cancelled)
}

internal suspend fun CancelDraft.toUi(today: LocalDate, autoLogger: AutoLogger): CancelSheetUi {
    val refunded = if (confirmation.finalChargeDue) {
        autoLogger.finalChargeRefunds(plan.id, confirmation.finalChargeOn)
    } else {
        null
    }
    val minimum = RefundRules.finalChargeRefundFloor(
        confirmation.finalChargeAmount, refunded,
    )
    return CancelSheetUi(
        name = plan.name,
        currency = plan.amount.currency,
        finalChargeDue = confirmation.finalChargeDue,
        finalChargeOn = confirmation.finalChargeOn,
        finalChargeAmount = confirmation.finalChargeAmount,
        today = today,
        canConfirm = confirmation.isValid(plan, today) && minimum == null,
        refundedMinimum = minimum,
    )
}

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
