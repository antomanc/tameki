package dev.antomanc.tameki.core.model.budget

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Budget
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class PaceStatus {
    ON_TRACK,
    AT_RISK,
    OVER,
}

/**
 * [limit] is the budget's own limit (plus any rollover); [refunds] is what linked refunds gave back
 * in the period. Spending is measured against [available], so a refund frees margin while the
 * limit the user set stays what it is. [projected] is the period's spending net of those refunds,
 * projected to the period's end, and is compared with [limit].
 */
data class Pace(
    val spent: Money,
    val limit: Money,
    val projected: Money,
    val status: PaceStatus,
    val refunds: Money = Money.zero(limit.currency),
) {
    val available: Money get() = Money(limit.minor + refunds.minor, limit.currency)
}

/**
 * Linear spend projection for the current budget period, on net spending: what was spent minus
 * the refunds that arrived ([refunds]), never below zero. A refund is a one-off, not a daily
 * rate: projecting gross spending would turn an €80 purchase refunded the same day into
 * €2,400 by the 30th. OVER compares gross spending with [Pace.available] (the same as net
 * spending with the limit); AT_RISK compares the net projection with the limit.
 * Rollover is applied by adding [previousPeriodUnspent] when [Budget.rollover] is true —
 * callers compute the previous remainder so this stays a pure calendar calculation. [refunds] are
 * the linked refunds that arrived in this period ([BudgetRefunds.inPeriod]); they raise what may be
 * spent without changing the limit.
 */
object BudgetPace {
    fun evaluate(
        budget: Budget,
        spentSoFar: Money,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        today: LocalDate,
        previousPeriodUnspent: Money = Money.zero(budget.limit.currency),
        refunds: Money = Money.zero(budget.limit.currency),
    ): Pace {
        require(refunds.currency == budget.limit.currency) { "refund currency mismatch" }
        require(spentSoFar.currency == budget.limit.currency) {
            "spent and limit currencies must match"
        }
        require(!periodEnd.isBefore(periodStart)) { "periodEnd before periodStart" }

        val effectiveLimit = if (budget.rollover) {
            require(previousPeriodUnspent.currency == budget.limit.currency) {
                "rollover currency mismatch"
            }
            budget.limit + previousPeriodUnspent
        } else {
            budget.limit
        }

        val clampedToday = when {
            today.isBefore(periodStart) -> periodStart
            today.isAfter(periodEnd) -> periodEnd
            else -> today
        }
        val totalDays = ChronoUnit.DAYS.between(periodStart, periodEnd).toInt() + 1
        val elapsedDays = ChronoUnit.DAYS.between(periodStart, clampedToday).toInt() + 1
        val netMinor = (spentSoFar.minor - refunds.minor).coerceAtLeast(0L)
        val projectedMinor = if (elapsedDays <= 0) {
            netMinor
        } else {
            BigDecimal.valueOf(netMinor)
                .multiply(BigDecimal.valueOf(totalDays.toLong()))
                .divide(BigDecimal.valueOf(elapsedDays.toLong()), 0, RoundingMode.HALF_EVEN)
                .longValueExact()
        }
        val projected = Money(projectedMinor, spentSoFar.currency)
        val available = effectiveLimit.minor + refunds.minor
        val status = when {
            spentSoFar.minor > available -> PaceStatus.OVER
            projected.minor > effectiveLimit.minor -> PaceStatus.AT_RISK
            else -> PaceStatus.ON_TRACK
        }
        return Pace(
            spent = spentSoFar,
            limit = effectiveLimit,
            projected = projected,
            status = status,
            refunds = refunds,
        )
    }
}
