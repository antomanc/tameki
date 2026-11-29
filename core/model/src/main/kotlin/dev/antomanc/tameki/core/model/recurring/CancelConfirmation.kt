package dev.antomanc.tameki.core.model.recurring

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Recurring
import java.time.LocalDate

/**
 * What the user tells Tameki after cancelling a plan with its provider: whether one more charge
 * is still due and, if so, when and how much. [RecurringLifecycle.cancelConfirmation] gives the
 * starting values and [RecurringLifecycle.confirmCancel] applies it.
 */
data class CancelConfirmation(
    val finalChargeDue: Boolean,
    val finalChargeOn: LocalDate,
    /** Null while the amount field does not parse. */
    val finalChargeAmount: Money?,
) {
    /**
     * Valid with no final charge, or with one on [today] or later for a positive amount in the
     * plan's own currency: a charge in the past is history, not a projection.
     */
    fun isValid(plan: Recurring, today: LocalDate): Boolean {
        if (!finalChargeDue) return true
        val amount = finalChargeAmount ?: return false
        return amount.minor > 0 &&
            amount.currency == plan.amount.currency &&
            !finalChargeOn.isBefore(today)
    }
}
