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
}

/** A recent expense the refund picker offers, with what is still refundable on it. */
data class RefundCandidate(
    val expense: Transaction,
    val refundable: Money,
    /** Same merchant as the refund: listed first. */
    val sameMerchant: Boolean,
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
     * not stop being an expense, change currency, or shrink below what was already refunded.
     */
    fun checkExpenseEdit(kind: TransactionKind, amount: Money, refunded: Money): RefundProblem? {
        if (refunded.minor <= 0L) return null
        if (kind != TransactionKind.EXPENSE || amount.currency != refunded.currency) {
            return RefundProblem.HasRefunds(refunded)
        }
        if (amount.minor < refunded.minor) return RefundProblem.BelowRefunds(refunded)
        return null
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
     */
    fun candidates(
        transactions: List<Transaction>,
        currency: CurrencyCode,
        merchant: String?,
        on: LocalDate,
        refundId: Long?,
        keepId: Long? = null,
        limit: Int = CANDIDATE_LIMIT,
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
            .filter { it.kind == TransactionKind.EXPENSE && it.amount.currency == currency }
            .filter {
                val day = it.occurredAt.toLocalDate()
                !day.isBefore(from) && !day.isAfter(on)
            }
            .map { expense ->
                val refundable = refundable(expense, Money(linked[expense.id] ?: 0L, currency))
                RefundCandidate(
                    expense = expense,
                    refundable = refundable,
                    sameMerchant = !merchant.isNullOrBlank() && DuplicateMatcher.merchantsMatch(merchant, expense.merchant),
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
}
