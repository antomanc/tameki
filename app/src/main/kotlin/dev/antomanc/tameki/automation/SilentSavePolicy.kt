package dev.antomanc.tameki.automation

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransferRules

/**
 * Silent automation saves require both the user setting and the caller's save flag.
 */
object SilentSavePolicy {
    fun shouldSilentSave(settingEnabled: Boolean, saveRequested: Boolean): Boolean =
        settingEnabled && saveRequested

    /** The accounts a silent save books on. */
    data class Target(val accountId: Long, val toAccountId: Long?)

    /**
     * Where a silent save of [draft] goes, or null to open the sheet instead. Never guesses: a hint
     * that names no account opens the sheet. Only an expense or income without a hint falls back to
     * the first account; a transfer needs both its source and its destination named, and must pass
     * [TransferRules], or the sheet opens and says what is wrong.
     *
     * @param active the pickable (non-archived) accounts, in display order.
     * @param all every account including archived ones, for the transfer rule.
     */
    fun target(
        draft: TransactionDraft,
        amountCurrency: CurrencyCode,
        active: List<Account>,
        all: List<Account>,
    ): Target? {
        if (draft.kind != TransactionKind.TRANSFER) {
            val hint = draft.accountHint
            val account = if (hint != null) {
                active.firstOrNull { it.name.equals(hint, ignoreCase = true) }
            } else {
                active.firstOrNull()
            }
            return account?.let { Target(it.id, null) }
        }
        val from = TransferRules.accountByHint(draft.accountHint, active) ?: return null
        val to = TransferRules.accountByHint(draft.toAccountHint, active)
        if (TransferRules.check(from.id, to?.id, amountCurrency, all) != null) return null
        return to?.let { Target(from.id, it.id) }
    }
}
