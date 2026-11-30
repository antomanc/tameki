package dev.antomanc.tameki.core.model.account

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.money.isEstimatedOn
import dev.antomanc.tameki.core.model.money.postedOnAccount
import java.math.BigInteger
import java.time.LocalDate

/** Current balance in the account currency. The balance is null if it exceeds Money’s range. */
data class AccountBalance(
    val account: Account,
    val balance: Money?,
    val movementCount: Int,
)

data class BalanceAtDate(
    val balance: Money?,
    /** A movement in another currency could not be converted (no rate) and is left out. */
    val excludesOtherCurrencies: Boolean,
    val recordedMovements: Int = 0,
    /** Movements in another currency counted at an estimate (converted, no actual charge). */
    val estimatedMovements: Int = 0,
) {
    /** Statement balance minus the ledger balance. Null if either result exceeds Money’s range. */
    fun difference(actual: Money): Money? = try {
        balance?.let { actual - it }
    } catch (_: ArithmeticException) {
        null
    }
}

/**
 * Pure per-account balance ledger.
 *
 * Opening balances are stored as [TransactionKind.INCOME] with `TransactionSource.OPENING_BALANCE`,
 * so they naturally initialize the account balance without special-casing. Transfers subtract from
 * `accountId` and credit `toAccountId` when both share the currency.
 */
object AccountBalanceCalculator {
    /**
     * Uses the same posting rules as Today, through the end of [date] in journal time: a foreign
     * movement counts at its actual charge, else at the estimate [rates] gives on its own day
     * ([estimatedMovements] counts them). One with neither is left out and says so.
     */
    suspend fun atDate(
        account: Account,
        transactions: List<Transaction>,
        date: LocalDate,
        rates: ExchangeRates,
    ): BalanceAtDate {
        var estimated = 0
        val posted = transactions.filter { inWindow(account, it, date) }.map { tx ->
            val posting = rates.postedOnAccount(tx, account.currency)
            if (posting != null && tx.isEstimatedOn(account.currency)) estimated += 1
            posting ?: tx
        }
        return atDate(account, posted, date).copy(estimatedMovements = estimated)
    }

    private fun inWindow(account: Account, tx: Transaction, date: LocalDate): Boolean =
        tx.occurredAt.toLocalDate() <= date &&
            (tx.accountId == account.id || (tx.kind == TransactionKind.TRANSFER && tx.toAccountId == account.id))

    /** The same, for movements already posted in the account currency (no rates involved). */
    internal fun atDate(account: Account, transactions: List<Transaction>, date: LocalDate): BalanceAtDate {
        val movements = transactions.filter { inWindow(account, it, date) }
        return BalanceAtDate(
            recordedMovements = movements.size,
            balance = compute(listOf(account.copy(archived = false)), movements).single().balance,
            excludesOtherCurrencies = movements.any { it.accountingAmount.currency != account.currency },
        )
    }

    /** The selected day and the 29 days before it. */
    fun reviewStart(date: LocalDate): LocalDate = date.minusDays(29)

    fun compute(
        accounts: List<Account>,
        transactions: List<Transaction>,
        through: LocalDate = LocalDate.MAX,
    ): List<AccountBalance> {
        val active = accounts.filterNot { it.archived }.sortedBy { it.sortOrder }
        if (active.isEmpty()) return emptyList()

        val minorTotals = active.associate { it.id to BigInteger.ZERO }.toMutableMap()
        val counts = active.associate { it.id to 0 }.toMutableMap()
        val currencyById = active.associate { it.id to it.currency }

        for (tx in transactions) {
            if (tx.occurredAt.toLocalDate() > through) continue
            val amount = BigInteger.valueOf(tx.accountingAmount.minor)
            val fromCurrency = currencyById[tx.accountId]
            if (fromCurrency != null && tx.accountingAmount.currency == fromCurrency) {
                val delta = when (tx.kind) {
                    TransactionKind.INCOME -> amount
                    TransactionKind.EXPENSE, TransactionKind.TRANSFER -> amount.negate()
                }
                minorTotals[tx.accountId] = minorTotals.getValue(tx.accountId) + delta
                counts[tx.accountId] = (counts[tx.accountId] ?: 0) + 1
            }

            if (tx.kind == TransactionKind.TRANSFER) {
                val toId = tx.toAccountId
                val toCurrency = toId?.let { currencyById[it] }
                if (toId != null && toCurrency != null && tx.amount.currency == toCurrency) {
                    minorTotals[toId] = minorTotals.getValue(toId) + amount
                    counts[toId] = (counts[toId] ?: 0) + 1
                }
            }
        }

        return active.map { account ->
            AccountBalance(
                account = account,
                balance = minorTotals.getValue(account.id).takeIf { it.bitLength() <= 63 }
                    ?.let { Money(it.toLong(), account.currency) },
                movementCount = counts[account.id] ?: 0,
            )
        }
    }
}
