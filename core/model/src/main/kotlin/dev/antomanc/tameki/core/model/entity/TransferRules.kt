package dev.antomanc.tameki.core.model.entity

import dev.antomanc.tameki.core.model.CurrencyCode

/**
 * Why a transfer cannot be booked as it stands. A transfer stores one amount, so it is only
 * valid between two distinct accounts that share that amount's currency: anything else would
 * debit one side and never credit the other.
 */
sealed interface TransferProblem {
    /** No destination, or one that names no known account. */
    data object NoDestination : TransferProblem

    /** Source and destination are the same account. */
    data object SameAccount : TransferProblem

    /** The two accounts hold different currencies; one amount cannot fit both. */
    data class AccountCurrenciesDiffer(val from: CurrencyCode, val to: CurrencyCode) : TransferProblem

    /** Both accounts share a currency, but the amount is in another one. */
    data class AmountCurrencyDiffers(val amount: CurrencyCode, val accounts: CurrencyCode) : TransferProblem
}

/**
 * The one rule every transfer writer (Quick add, edit, CSV, AI, automation, capture) checks before
 * saving, and the one the journal uses to flag stored transfers that need a fix. Pure.
 */
object TransferRules {
    /**
     * Checks a transfer from [fromAccountId] to [toAccountId] carrying an amount in
     * [amountCurrency]. [accounts] must include archived accounts, so a transfer to an archived
     * account is not mistaken for one without a destination. An unknown source is not this rule's
     * concern: only the destination side and the shared currency are.
     *
     * @return null when the transfer is valid.
     */
    fun check(
        fromAccountId: Long?,
        toAccountId: Long?,
        amountCurrency: CurrencyCode?,
        accounts: Collection<Account>,
    ): TransferProblem? {
        if (toAccountId == null) return TransferProblem.NoDestination
        if (toAccountId == fromAccountId) return TransferProblem.SameAccount
        val to = accounts.firstOrNull { it.id == toAccountId } ?: return TransferProblem.NoDestination
        val from = accounts.firstOrNull { it.id == fromAccountId } ?: return null
        if (from.currency != to.currency) {
            return TransferProblem.AccountCurrenciesDiffer(from = from.currency, to = to.currency)
        }
        if (amountCurrency != null && amountCurrency != from.currency) {
            return TransferProblem.AmountCurrencyDiffers(amount = amountCurrency, accounts = from.currency)
        }
        return null
    }

    /** The problem of a stored row, or null when it is not a transfer or is a valid one. */
    fun problemOf(transaction: Transaction, accounts: Collection<Account>): TransferProblem? {
        if (transaction.kind != TransactionKind.TRANSFER) return null
        return check(
            fromAccountId = transaction.accountId,
            toAccountId = transaction.toAccountId,
            amountCurrency = transaction.amount.currency,
            accounts = accounts,
        )
    }

    /** Stored transfers that break the rule, in the order given. They wait for a guided fix. */
    fun needingFix(transactions: List<Transaction>, accounts: Collection<Account>): List<Transaction> =
        transactions.filter { problemOf(it, accounts) != null }

    /**
     * Resolves a destination hint (CSV cell, AI field, automation extra) to an account by name or
     * custom name, ignoring case and surrounding blanks. Never guesses: no match is null.
     */
    fun accountByHint(hint: String?, accounts: Collection<Account>): Account? {
        val key = hint?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return accounts.firstOrNull {
            it.name.equals(key, ignoreCase = true) || it.customName?.equals(key, ignoreCase = true) == true
        }
    }
}
