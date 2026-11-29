package dev.antomanc.tameki.core.model.insight

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.budget.Pace
import dev.antomanc.tameki.core.model.entity.Budget
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.refund.RefundCredit

/**
 * Everything [SavingsInsights] needs, already converted to the user's base currency.
 * Conversion stays outside so this module never suspends on [dev.antomanc.tameki.core.model.money.ExchangeRates].
 */
data class InsightInput(
    val recurrings: List<Recurring> = emptyList(),
    val transactionsThisMonth: List<Transaction> = emptyList(),
    /** Trailing three full months of expenses, used for category averages. */
    val transactionsTrailingThreeMonths: List<Transaction> = emptyList(),
    val budgets: List<Budget> = emptyList(),
    val budgetPaces: Map<Long, Pace> = emptyMap(),
    val noSpendStreakDays: Int = 0,
    val rules: InsightRules = InsightRules(),
    /**
     * Linked refunds that arrived this month (any expense month), in the base currency. A category
     * spike is measured on spending net of them, the way budgets count them.
     */
    val refundsThisMonth: List<RefundCredit> = emptyList(),
    /** Linked refunds that arrived in the trailing three months, for the same net average. */
    val refundsTrailingThreeMonths: List<RefundCredit> = emptyList(),
    /** Expenses their refunds give back in full: they are not purchases a habit is made of. */
    val fullyRefundedExpenseIds: Set<Long> = emptySet(),
    /**
     * What arrived refunds gave back so far on each expense, in the base currency: a habit is
     * estimated on what the purchases still cost, net of partial refunds.
     */
    val refundedByExpense: Map<Long, Money> = emptyMap(),
)
