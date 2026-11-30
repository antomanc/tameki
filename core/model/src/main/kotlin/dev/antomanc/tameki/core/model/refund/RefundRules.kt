package dev.antomanc.tameki.core.model.refund

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.capture.DuplicateMatcher
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.LocalDate

/** Why a refund link, or an edit of a refunded expense, cannot be saved as it stands. */
sealed interface RefundProblem {
    /** The linked row is gone or is not an expense. */
    data object NotAnExpense : RefundProblem

    /**
     * The refund is in another currency than its expense. A refund is netted against the expense
     * in the expense's own currency, so the link is allowed only within one currency.
     */
    data class CurrencyMismatch(val expenseCurrency: CurrencyCode) : RefundProblem

    /** The refund is dated before the expense it would give back. */
    data object BeforeExpense : RefundProblem

    /** With the other linked refunds it would pass the expense; [refundable] is what is left. */
    data class ExceedsExpense(val refundable: Money) : RefundProblem

    /** An edit of a refunded expense: its amount would drop below [refunded]. */
    data class BelowRefunds(val refunded: Money) : RefundProblem

    /** An edit of a refunded expense: it would stop being an expense, or change currency. */
    data class HasRefunds(val refunded: Money) : RefundProblem

    /** An edit of a refunded expense: it would move after its first refund, dated [firstRefund]. */
    data class AfterRefunds(val firstRefund: LocalDate) : RefundProblem
}

/**
 * A write refused by [RefundRules.checkWrite] against what was stored at that moment. Thrown
 * inside a write transaction so everything in it rolls back (an inbox claim included); nothing
 * was written.
 */
class RefundRuleException(val problem: RefundProblem) : IllegalStateException("Refund rule: $problem")

/** A recent expense the refund picker offers, with what is still refundable on it. */
data class RefundCandidate(
    val expense: Transaction,
    val refundable: Money,
    /** Same merchant as the refund: listed first. */
    val sameMerchant: Boolean,
    /**
     * The credit the purchase was charged as, when the refund was typed in that currency and the
     * purchase is in another one (a $10 purchase charged €9,30 found by a €9,10 credit). Null for
     * a purchase in the refund's own currency.
     */
    val charged: Money? = null,
)

/**
 * The one rule every writer applies to a refund link (Quick add, edit, CSV, AI import). Pure.
 *
 * Linked refunds never give back more than the expense: the sum of the refunds stored against one
 * expense stays at or below its amount, in its currency. The ledger still caps on read
 * ([RefundLedger.credits]), so a link written before this rule cannot inflate a net cost either.
 */
object RefundRules {
    /** How far back the picker looks for the refunded expense. */
    const val CANDIDATE_DAYS: Long = 180L
    const val CANDIDATE_LIMIT: Int = 40

    /**
     * Checks a refund of [amount] dated [on] linked to [expense]. [othersLinked] is what the other
     * refunds of that expense already give back ([RefundLedger.linkedTotal] without this refund).
     */
    fun checkRefund(amount: Money, on: LocalDate?, expense: Transaction?, othersLinked: Money): RefundProblem? {
        if (expense == null || expense.kind != TransactionKind.EXPENSE) return RefundProblem.NotAnExpense
        if (amount.currency != expense.amount.currency) {
            return RefundProblem.CurrencyMismatch(expense.amount.currency)
        }
        if (on != null && on.isBefore(expense.occurredAt.toLocalDate())) return RefundProblem.BeforeExpense
        val refundable = refundable(expense, othersLinked)
        if (amount.minor > refundable.minor) return RefundProblem.ExceedsExpense(refundable)
        return null
    }

    /**
     * Checks an edit of an expense whose refunds give back [refunded] (raw, stored total). It may
     * not stop being an expense, change currency, shrink below what was already refunded, or move
     * to a day [on] after its earliest refund ([firstRefund]): a refund never comes before its
     * expense, whichever side is edited.
     */
    fun checkExpenseEdit(
        kind: TransactionKind,
        amount: Money,
        refunded: Money,
        on: LocalDate? = null,
        firstRefund: LocalDate? = null,
    ): RefundProblem? {
        if (refunded.minor <= 0L) return null
        if (kind != TransactionKind.EXPENSE || amount.currency != refunded.currency) {
            return RefundProblem.HasRefunds(refunded)
        }
        if (amount.minor < refunded.minor) return RefundProblem.BelowRefunds(refunded)
        if (on != null && firstRefund != null && on.isAfter(firstRefund)) return RefundProblem.AfterRefunds(firstRefund)
        return null
    }

    /**
     * The check a write repeats against what is stored at that moment, inside its transaction:
     * the sheet validated a snapshot, and another write may have linked a refund since.
     *
     * [tx] is what will be written, [previous] the stored row it replaces (null for a new one),
     * [target] the stored expense [tx] refunds (null when gone), [targetRefunds] the stored refunds
     * of [target], and [ownRefunds] the stored refunds that point at [tx]. A link to an expense
     * that was deleted is kept as it was (dangling, it gives nothing back) until the user unlinks
     * or relinks it; a new link to a missing expense is refused.
     */
    fun checkWrite(
        tx: Transaction,
        previous: Transaction?,
        target: Transaction?,
        targetRefunds: List<Transaction>,
        ownRefunds: List<Transaction>,
    ): RefundProblem? {
        val link = tx.refundOf.takeIf { tx.kind == TransactionKind.INCOME }
        if (link != null) {
            if (target == null || target.id != link) {
                val keptDangling = previous?.refundOf == link && previous.kind == TransactionKind.INCOME
                if (!keptDangling) return RefundProblem.NotAnExpense
            } else {
                val others = Money(
                    targetRefunds
                        .filter { it.id != tx.id && it.kind == TransactionKind.INCOME && it.refundOf == target.id }
                        .filter { it.amount.currency == target.amount.currency }
                        .sumOf { it.amount.minor },
                    target.amount.currency,
                )
                checkRefund(tx.amount, tx.occurredAt.toLocalDate(), target, others)?.let { return it }
            }
        }
        if (tx.id == 0L) return null
        val own = ownRefunds.filter { it.kind == TransactionKind.INCOME && it.refundOf == tx.id && it.id != tx.id }
        if (own.isEmpty()) return null
        val currency = previous?.amount?.currency ?: tx.amount.currency
        val refunded = Money(own.filter { it.amount.currency == currency }.sumOf { it.amount.minor }, currency)
        val first = own.minOf { it.occurredAt.toLocalDate() }
        return checkExpenseEdit(tx.kind, tx.amount, refunded, tx.occurredAt.toLocalDate(), first)
    }

    /** Amount already refunded when a proposed final charge would fall below it. */
    fun finalChargeRefundFloor(amount: Money?, refunded: Money?): Money? {
        if (amount == null || refunded == null) return null
        return (checkExpenseEdit(TransactionKind.EXPENSE, amount, refunded) as? RefundProblem.BelowRefunds)?.refunded
    }

    /** What is still refundable on [expense] after [othersLinked]; never negative. */
    fun refundable(expense: Transaction, othersLinked: Money): Money {
        val others = if (othersLinked.currency == expense.amount.currency) othersLinked.minor else 0L
        return Money((expense.amount.minor - others).coerceAtLeast(0L), expense.amount.currency)
    }

    /**
     * The expenses a refund of [currency] on [on] can be linked to: expenses in that currency, from
     * [CANDIDATE_DAYS] before [on] up to [on], with something left to refund ([keepId], the current
     * link, always stays). Same merchant first, then the most recent.
     *
     * With [creditCurrency] set (the refund's account holds that currency, as a bank statement
     * shows the credit), a purchase in another currency whose actual charge was in [currency] is
     * offered too: the credit on the statement is the money it was charged in. Its refundable
     * amount stays in the purchase's own currency.
     */
    fun candidates(
        transactions: List<Transaction>,
        currency: CurrencyCode,
        merchant: String?,
        on: LocalDate,
        refundId: Long?,
        keepId: Long? = null,
        limit: Int = CANDIDATE_LIMIT,
        creditCurrency: CurrencyCode? = null,
    ): List<RefundCandidate> {
        val from = on.minusDays(CANDIDATE_DAYS)
        val linked = mutableMapOf<Long, Long>()
        for (tx in transactions) {
            val target = tx.refundOf ?: continue
            if (tx.kind != TransactionKind.INCOME) continue
            if (refundId != null && refundId != 0L && tx.id == refundId) continue
            linked[target] = (linked[target] ?: 0L) + tx.amount.minor
        }
        return transactions
            .asSequence()
            .filter { it.kind == TransactionKind.EXPENSE }
            .filter { it.amount.currency == currency || chargedIn(it, currency, creditCurrency) != null }
            .filter {
                val day = it.occurredAt.toLocalDate()
                !day.isBefore(from) && !day.isAfter(on)
            }
            .map { expense ->
                val refundable = refundable(expense, Money(linked[expense.id] ?: 0L, expense.amount.currency))
                RefundCandidate(
                    expense = expense,
                    refundable = refundable,
                    sameMerchant = !merchant.isNullOrBlank() && DuplicateMatcher.merchantsMatch(merchant, expense.merchant),
                    charged = chargedIn(expense, currency, creditCurrency).takeIf { expense.amount.currency != currency },
                )
            }
            .filter { it.refundable.minor > 0L || it.expense.id == keepId }
            .sortedWith(
                compareByDescending<RefundCandidate> { it.sameMerchant }
                    .thenByDescending { it.expense.occurredAt }
                    .thenByDescending { it.expense.id },
            )
            .take(limit)
            .toList()
    }

    private fun chargedIn(expense: Transaction, currency: CurrencyCode, creditCurrency: CurrencyCode?): Money? =
        expense.chargedAmount?.takeIf { creditCurrency == currency && it.currency == currency }

    /**
     * The refunded part of [expense] in its own currency, estimated from a [credit] in the
     * currency it was charged in: the whole of it when the credit covers the charge, else the
     * same share of the purchase as the credit is of the charge (a €9,10 credit on a $10 purchase
     * charged €9,30 gives $9,78), never above [refundable]. Null when [expense] has no charge in
     * the credit's currency. Only a prefill: the user states the real original amount.
     */
    fun originalOf(credit: Money, expense: Transaction, refundable: Money): Money? {
        val charge = expense.chargedAmount?.takeIf { it.currency == credit.currency && it.minor > 0L } ?: return null
        if (credit.minor <= 0L) return null
        val share = if (credit.minor >= charge.minor) {
            refundable.minor
        } else {
            java.math.BigDecimal(credit.minor).multiply(java.math.BigDecimal(expense.amount.minor))
                .divide(java.math.BigDecimal(charge.minor), 0, java.math.RoundingMode.HALF_EVEN)
                .toLong()
        }
        return Money(minOf(share, refundable.minor), expense.amount.currency)
    }
}
