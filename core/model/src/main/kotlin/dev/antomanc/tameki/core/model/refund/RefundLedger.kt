package dev.antomanc.tameki.core.model.refund

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Split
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
 * [shares] split [amount] across the expense's categories. The ledger allocates each credit
 * against what every split still has unrefunded ([RefundLedger.credits]), so repeated partial
 * refunds never give one category more than was spent in it, and a full refund restores every
 * share exactly.
 *
 * [amount] starts in the expense's currency. A caller converting it to the base currency replaces
 * it with [withAmount]; the shares are rescaled to the converted amount.
 */
data class RefundCredit(
    val refundId: Long,
    val expense: Transaction,
    val amount: Money,
    val on: LocalDate,
    val closesExpense: Boolean,
    val shares: List<Pair<Long?, Money>> = proportionalShares(expense, amount),
    val accountingAmount: Money = amount,
) {
    fun withAmount(converted: Money): RefundCredit {
        if (converted == amount && accountingAmount == amount) return this
        val split = shares.size > 1 && converted.minor > 0L
        val scaled = if (split) {
            val parts = shares.map { (categoryId, share) -> Split(categoryId ?: return@map null, share) }
            parts.filterNotNull().takeIf { it.size == parts.size }?.let { SplitAllocator.scaleTo(it, converted) }
        } else {
            null
        }
        val rescaled = scaled
            ?.takeIf { list -> list.all { it.amount.currency == converted.currency } }
            ?.map { it.categoryId as Long? to it.amount }
            ?: listOf((shares.singleOrNull()?.first ?: expense.categoryId) to converted)
        return copy(amount = converted, shares = rescaled, accountingAmount = converted)
    }

    /**
     * The credit per category of the refunded expense: a split expense gives back to each of its
     * categories, like its own spending counted; an uncategorised one under null.
     */
    fun categoryShares(): List<Pair<Long?, Money>> = shares

    /** The part of this credit that belongs to a budget over [categoryIds] (empty = every expense). */
    fun amountFor(categoryIds: Set<Long>): Money {
        if (categoryIds.isEmpty()) return amount
        var minor = 0L
        for ((categoryId, share) in shares) {
            if (categoryId != null && categoryId in categoryIds) minor += share.minor
        }
        return Money(minor, amount.currency)
    }

    companion object {
        /** One credit alone, in proportion to the splits (used when nothing was refunded before). */
        internal fun proportionalShares(expense: Transaction, amount: Money): List<Pair<Long?, Money>> {
            val splits = RefundLedger.usableSplits(expense) ?: return listOf(expense.categoryId to amount)
            val scaled = SplitAllocator.scaleTo(splits, amount)
            if (scaled.any { it.amount.currency != amount.currency }) return listOf(expense.categoryId to amount)
            return scaled.map { it.categoryId to it.amount }
        }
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
 * ignored, and so is a refund dated before its expense: it frees no margin and, since a linked row is not earnings either, the money only shows
 * in its account balance. Refunds are applied in the order they arrived (day and time, then id);
 * the one that would push the total past the expense counts only for what was left.
 */
object RefundLedger {
    /**
     * Every credit in [transactions], oldest first. The journal must hold the expenses too.
     * [asOf] leaves out refunds dated after it: a refund booked ahead of time gives nothing back
     * until its day comes, and an expense is not «refunded in full» before then either.
     */
    fun credits(transactions: List<Transaction>, asOf: LocalDate? = null): List<RefundCredit> {
        val byId = transactions.associateBy { it.id }
        val refunds = transactions
            .filter { it.kind == TransactionKind.INCOME && it.refundOf != null }
            .filter { asOf == null || !it.occurredAt.toLocalDate().isAfter(asOf) }
            .sortedWith(compareBy<Transaction>({ it.occurredAt }, { it.id }))
        val used = mutableMapOf<Long, Long>()
        // What each split of an expense still has unrefunded, in split order.
        val remaining = mutableMapOf<Long, MutableList<Split>>()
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
            val amount = Money(credited, expense.amount.currency)
            val shares = allocate(expense, amount, remaining)
            out += RefundCredit(
                refundId = refund.id,
                expense = expense,
                amount = amount,
                on = refund.occurredAt.toLocalDate(),
                closesExpense = already + credited >= expense.amount.minor,
                shares = shares,
                accountingAmount = refund.chargedAmount?.let { actual ->
                    if (credited == refund.amount.minor) actual else {
                        val parts = listOf(Split(0, amount), Split(1, refund.amount - amount))
                        SplitAllocator.scaleTo(parts, actual).first().amount
                    }
                } ?: amount,
            )
        }
        return out
    }

    /**
     * Gives [amount] to the splits of [expense] in proportion to what each still has unrefunded
     * ([remaining], updated here). A share never passes its split's balance: the proportional
     * floor is at most the balance, and a rounding cent only goes to a split whose exact share
     * had a fraction, so was below its balance.
     */
    private fun allocate(
        expense: Transaction,
        amount: Money,
        remaining: MutableMap<Long, MutableList<Split>>,
    ): List<Pair<Long?, Money>> {
        val splits = usableSplits(expense) ?: return listOf(expense.categoryId to amount)
        val balance = remaining.getOrPut(expense.id) { splits.toMutableList() }
        val open = balance.sumOf { it.amount.minor }
        if (open <= 0L) return listOf(expense.categoryId to amount)
        val given = if (amount.minor >= open) balance.toList() else SplitAllocator.scaleTo(balance, amount)
        for (index in balance.indices) {
            val left = balance[index].amount.minor - given[index].amount.minor
            balance[index] = balance[index].copy(amount = Money(left.coerceAtLeast(0L), amount.currency))
        }
        return given.map { it.categoryId to it.amount }
    }

    /**
     * The splits of [expense] as they add up to its amount, in its currency; null when it has none
     * or they cannot be used (another currency, nothing to share).
     */
    internal fun usableSplits(expense: Transaction): List<Split>? {
        if (expense.splits.isEmpty()) return null
        if (expense.splits.any { it.amount.currency != expense.amount.currency || it.amount.minor < 0L }) return null
        val total = expense.splits.sumOf { it.amount.minor }
        if (total <= 0L) return null
        val scaled = if (total == expense.amount.minor) expense.splits else SplitAllocator.scaleTo(expense.splits, expense.amount)
        return scaled.takeIf { list -> list.all { it.amount.currency == expense.amount.currency } }
    }

    /**
     * What an expense spent in each category, in its own currency: its usable splits (scaled to
     * the amount when they do not add up) or the whole amount under its headline category. Null
     * is an uncategorised expense. The one reading every per-category total of spending uses.
     */
    fun spendingShares(expense: Transaction): List<Pair<Long?, Money>> =
        usableSplits(expense)?.map { it.categoryId to it.amount } ?: listOf(expense.categoryId to expense.amount)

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

    /**
     * A link the ledger honours: income against an expense, same currency, and the refund not
     * dated before the expense. A pair that breaks the date rule (an expense moved after its
     * refund by an older version, a hand-edited file) gives nothing back.
     */
    internal fun isValidPair(refund: Transaction, expense: Transaction): Boolean =
        refund.kind == TransactionKind.INCOME &&
            expense.kind == TransactionKind.EXPENSE &&
            refund.id != expense.id &&
            refund.amount.currency == expense.amount.currency &&
            !refund.occurredAt.toLocalDate().isBefore(expense.occurredAt.toLocalDate())
}
