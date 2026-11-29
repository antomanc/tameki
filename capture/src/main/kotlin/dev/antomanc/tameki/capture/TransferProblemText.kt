package dev.antomanc.tameki.capture

import android.content.Context
import dev.antomanc.tameki.core.model.entity.TransferProblem

/**
 * The reason a transfer capture cannot be added, for the inbox notification. The wording matches
 * the Quick add sheet's line (`activity_transfer_*` in feature:activity), which capture cannot
 * depend on.
 */
internal fun Context.transferProblemText(problem: TransferProblem): String = when (problem) {
    TransferProblem.NoDestination -> getString(R.string.capture_transfer_no_destination)
    TransferProblem.ArchivedDestination -> getString(R.string.capture_transfer_archived_destination)
    TransferProblem.NoSource -> getString(R.string.capture_transfer_no_source)
    TransferProblem.SameAccount -> getString(R.string.capture_transfer_same_account)
    is TransferProblem.AccountCurrenciesDiffer ->
        getString(R.string.capture_transfer_currencies_differ, problem.from.value, problem.to.value)
    is TransferProblem.AmountCurrencyDiffers ->
        getString(R.string.capture_transfer_amount_currency, problem.amount.value, problem.accounts.value)
}
