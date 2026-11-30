package dev.antomanc.tameki.feature.aibridge

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.ai.MonthSummary
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.countsAsIncome
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.money.creditsToBase
import dev.antomanc.tameki.core.model.money.transactionToBaseOrNull
import dev.antomanc.tameki.core.model.refund.RefundCredit
import dev.antomanc.tameki.core.model.refund.RefundLedger
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import dev.antomanc.tameki.core.model.repository.withRefundContext
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import dev.antomanc.tameki.core.model.insight.Insight
import dev.antomanc.tameki.core.model.recurring.CostNormalizer
import java.time.YearMonth

/**
 * Builds a [MonthSummary] for [AiPrompts.monthReview] from already-converted base-currency data.
 * [refunds] are the month's refund credits already in [base] ([MonthReviewInput.load] builds them
 * from the original currencies); without them the builder reads the links in [transactions], which
 * sees only same-currency pairs.
 */
object MonthSummaryBuilder {
    fun build(
        month: YearMonth,
        base: CurrencyCode,
        transactions: List<Transaction>,
        categories: List<Category>,
        recurrings: List<Recurring>,
        insights: List<Insight> = emptyList(),
        refunds: List<RefundCredit>? = null,
    ): MonthSummary {
        val inMonth = transactions.filter {
            val d = it.occurredAt.toLocalDate()
            YearMonth.from(d) == month && it.amount.currency == base
        }
        var expenses = Money.zero(base)
        var income = Money.zero(base)
        // A linked refund is not income: it is listed apart, capped at its expense like everywhere.
        val refundTotal = (refunds ?: RefundLedger.credits(transactions))
            .filter { YearMonth.from(it.on) == month && it.amount.currency == base }
            .fold(Money.zero(base)) { acc, credit -> acc + credit.amount }
        val byCat = linkedMapOf<Long, Money>()
        for (tx in inMonth) {
            when (tx.kind) {
                TransactionKind.EXPENSE -> {
                    expenses += tx.amount
                    // A split purchase counts for each of its categories, not its headline one.
                    for ((id, share) in RefundLedger.spendingShares(tx)) {
                        if (id == null || share.currency != base) continue
                        byCat[id] = (byCat[id] ?: Money.zero(base)) + share
                    }
                }
                TransactionKind.INCOME -> if (tx.countsAsIncome()) income += tx.amount
                TransactionKind.TRANSFER -> Unit
            }
        }
        val catNames = categories.associate { it.id to it.name }
        val byCategory = byCat.entries
            .sortedByDescending { it.value.minor }
            .map { (id, amount) -> (catNames[id] ?: "#$id") to amount }

        val subscriptions = recurrings
            .filter { it.status == RecurringStatus.ACTIVE || it.status == RecurringStatus.TRIAL }
            // A cancelled plan with one charge left is not a subscription to advise on.
            .filter { it.endsOn == null }
            .filter { it.amount.currency == base }
            .map { it.name to CostNormalizer.monthly(it) }
            .sortedByDescending { it.second.minor }

        return MonthSummary(
            month = month,
            totalExpenses = expenses,
            totalIncome = income,
            byCategory = byCategory,
            subscriptions = subscriptions,
            insights = insights,
            totalRefunds = refundTotal,
        )
    }
}

/**
 * What the month review reads, the way Today reads it: this month's movements converted to the
 * base currency on their own day (splits with them), and the refund credits built in each
 * expense's own currency, then converted on the day the refund arrived. A foreign refund Today
 * credits is credited here too. Only the month and the rows its refunds need are read, never the
 * whole journal; a refund dated after [today] counts once it arrives.
 */
internal object MonthReviewInput {
    data class Loaded(val transactions: List<Transaction>, val refunds: List<RefundCredit>)

    suspend fun load(
        transactions: TransactionRepository,
        rates: ExchangeRates,
        base: CurrencyCode,
        today: LocalDate,
    ): Loaded {
        val month = YearMonth.from(today)
        val rows = transactions.observe(TransactionFilter(from = month.atDay(1), to = month.atEndOfMonth())).first()
        val ledger = RefundLedger.credits(transactions.withRefundContext(rows), asOf = today)
        return Loaded(
            transactions = rows.mapNotNull { rates.transactionToBaseOrNull(it, base) },
            refunds = rates.creditsToBase(ledger, base),
        )
    }
}
