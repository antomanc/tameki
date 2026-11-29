package dev.antomanc.tameki.core.model.refund

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.SplitAllocator
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.LocalDate

/**
 * What one linked refund gives back: [amount] of [expense], credited on [on] (the refund's own
 * day). [amount] never exceeds what was still unrefunded on that expense, so the refunds of one
 * expense add up to at most its amount. [closesExpense] is true when this credit, with the earlier
 * ones, refunds the whole expense.
 *
 * [amount] starts in the expense's currency. A caller converting it to the base currency replaces
 * it with [withAmount]; the category shares follow, because they are derived from [amount].
 */
data class RefundCredit(
    val refundId: Long,
    val expense: Transaction,
    val amount: Money,
    val on: LocalDate,
    val closesExpense: Boolean,
) {
    fun withAmount(converted: Money): RefundCredit = copy(amount = converted)

    /**
     * The credit per category of the refunded expense: a split expense gives back to each of its
     * categories in proportion, like its own spending counted; an uncategorised one under null.
     */
    fun categoryShares(): List<Pair<Long?, Money>> {
        if (expense.splits.isEmpty()) return listOf(expense.categoryId to amount)
        val scaled = SplitAllocator.scaleTo(expense.splits, amount)
        if (scaled.any { it.amount.currency != amount.currency }) return listOf(expense.categoryId to amount)
        return scaled.map { it.categoryId to it.amount }
    }

    /** The part of this credit that belongs to a budget over [categoryIds] (empty = every expense). */
    fun amountFor(categoryIds: Set<Long>): Money {
        if (categoryIds.isEmpty()) return amount
        var minor = 0L
        for ((categoryId, share) in categoryShares()) {
            if (categoryId != null && categoryId in categoryIds) minor += share.minor
        }
        return Money(minor, amount.currency)
    }
}

/** An expense next to its linked refunds: «€80 · refunded €30 · net cost €50». */
data class NetCost(
    val expense: Money,
    val refunded: Money,
) {
    val net: Money get() = Money(expense.minor - refunded.minor, expense.currency)
    val hasRefunds: Boolean get() = refunded.minor > 0L
}

/**
 * Reads refund links out of a journal. Pure.
 *
 * A link counts only when it is well formed: an INCOME row pointing at a stored EXPENSE in the same
 * currency. Anything else (the expense was deleted, a hand-edited import, a currency mismatch) is
 * ignored: it frees no margin and, since a linked row is not earnings either, the money only shows
 * in its account balance. Refunds are applied in the order they arrived (day and time, then id);
 * the one that would push the total past the expense counts only for what was left.
 */
object RefundLedger {
    /** Every credit in [transactions], oldest first. The journal must hold the expenses too. */
    fun credits(transactions: List<Transaction>): List<RefundCredit> {
        val byId = transactions.associateBy { it.id }
        val refunds = transactions
            .filter { it.kind == TransactionKind.INCOME && it.refundOf != null }
            .sortedWith(compareBy<Transaction>({ it.occurredAt }, { it.id }))
        val used = mutableMapOf<Long, Long>()
        val out = mutableListOf<RefundCredit>()
        for (refund in refunds) {
            val expense = byId[refund.refundOf] ?: continue
            if (!isValidPair(refund, expense)) continue
            val already = used[expense.id] ?: 0L
            val left = expense.amount.minor - already
            if (left <= 0L) continue
            val credited = minOf(left, refund.amount.minor)
            if (credited <= 0L) continue
            used[expense.id] = already + credited
            out += RefundCredit(
                refundId = refund.id,
                expense = expense,
                amount = Money(credited, expense.amount.currency),
                on = refund.occurredAt.toLocalDate(),
                closesExpense = already + credited >= expense.amount.minor,
            )
        }
        return out
    }

    /** How much of each expense its refunds give back, after the cap. Expenses with none are absent. */
    fun refundedByExpense(transactions: List<Transaction>): Map<Long, Money> =
        credits(transactions)
            .groupBy { it.expense.id }
            .mapValues { (_, list) -> Money(list.sumOf { it.amount.minor }, list.first().amount.currency) }

    /** [expense] and what its linked refunds in [transactions] give back. */
    fun netCost(expense: Transaction, transactions: List<Transaction>): NetCost {
        val refunded = refundedByExpense(transactions)[expense.id] ?: Money.zero(expense.amount.currency)
        return NetCost(expense = expense.amount, refunded = refunded)
    }

    /**
     * What the refunds linked to [expense] already give back, leaving [excludingRefundId] out (the
     * refund being edited). Raw sum, before the cap: the rule that stops a new refund from passing
     * the expense must see what is stored, not what the ledger would trim.
     */
    fun linkedTotal(expense: Transaction, transactions: List<Transaction>, excludingRefundId: Long? = null): Money {
        var minor = 0L
        for (tx in transactions) {
            if (tx.id == excludingRefundId && excludingRefundId != 0L) continue
            if (tx.kind != TransactionKind.INCOME || tx.refundOf != expense.id) continue
            if (tx.amount.currency != expense.amount.currency) continue
            minor += tx.amount.minor
        }
        return Money(minor, expense.amount.currency)
    }

    internal fun isValidPair(refund: Transaction, expense: Transaction): Boolean =
        refund.kind == TransactionKind.INCOME &&
            expense.kind == TransactionKind.EXPENSE &&
            refund.id != expense.id &&
            refund.amount.currency == expense.amount.currency
}
