package dev.antomanc.tameki.core.model.budget

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.refund.RefundCredit
import java.time.LocalDate

/**
 * Which refunds a budget period gets back. Pure.
 *
 * A refund counts in the period its money arrives ([RefundCredit.on]), whatever period the expense
 * was in, and only for the categories the refunded expense was spent in: a category budget gets
 * back what was spent inside it, a budget over every expense gets the whole credit.
 */
object BudgetRefunds {
    /** [credits] (already in [currency]) arriving between [from] and [to], both inclusive. */
    fun inPeriod(
        credits: List<RefundCredit>,
        categoryIds: Set<Long>,
        from: LocalDate,
        to: LocalDate,
        currency: CurrencyCode,
    ): Money {
        var minor = 0L
        for (credit in credits) {
            if (credit.amount.currency != currency) continue
            if (credit.on.isBefore(from) || credit.on.isAfter(to)) continue
            minor += credit.amountFor(categoryIds).minor
        }
        return Money(minor, currency)
    }
}
