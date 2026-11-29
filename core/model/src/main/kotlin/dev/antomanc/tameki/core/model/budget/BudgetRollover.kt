package dev.antomanc.tameki.core.model.budget

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Budget

/**
 * What a rollover budget carries into this period. Pure; Today, Save and the widget all use it, so
 * the three never disagree on the limit.
 *
 * unspent = limit + refunds that arrived in the previous period − spent in the previous period,
 * never below zero. A refund freed margin in the period its money arrived, so margin it freed and
 * nobody spent rolls over like any other. Not compounding: the previous period counts from its own
 * limit, not from what it had rolled over.
 */
object BudgetRollover {
    fun unspent(budget: Budget, previousSpent: Money, previousRefunds: Money): Money {
        val currency = budget.limit.currency
        if (!budget.rollover) return Money.zero(currency)
        require(previousSpent.currency == currency && previousRefunds.currency == currency) {
            "rollover currency mismatch"
        }
        return Money((budget.limit.minor + previousRefunds.minor - previousSpent.minor).coerceAtLeast(0L), currency)
    }
}
