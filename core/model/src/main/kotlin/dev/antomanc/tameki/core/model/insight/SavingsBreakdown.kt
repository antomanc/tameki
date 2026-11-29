package dev.antomanc.tameki.core.model.insight

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.recurring.CostNormalizer
import java.math.BigDecimal

/**
 * How one insight's yearly figure is reached, as data: the screen turns it into a line such as
 * «12 × €9,99 − €99 = €20,88». Every operand is the one [SavingsInsights] used, so the line and
 * the figure cannot disagree.
 */
sealed interface SavingsCalculation {
    val result: Money

    /**
     * The plan's cost over a year: [timesPerYear] × [share], where [share] is [price] ÷
     * [sharedWith] rounded half-even first, exactly like [CostNormalizer.yearly]. A line shows
     * [share] as its operand, so the multiplication it prints adds up to [result].
     */
    data class YearlyCost(
        val price: Money,
        val timesPerYear: BigDecimal,
        val sharedWith: Int,
        override val result: Money,
    ) : SavingsCalculation {
        val share: Money get() = CostNormalizer.share(price, sharedWith)
    }

    /**
     * The current plan over a year ([current]) minus [annualShare], the yearly plan's
     * [annualPrice] split like the current one: a shared plan saves per person on both sides.
     */
    data class AnnualSwitch(
        val current: YearlyCost,
        val annualPrice: Money,
        override val result: Money,
    ) : SavingsCalculation {
        val annualShare: Money get() = CostNormalizer.share(annualPrice, current.sharedWith)
    }

    /** A price rise over a year: [timesPerYear] × [share], the rise ([new] − [old]) ÷ [sharedWith], rounded first. */
    data class PriceRise(
        val old: Money,
        val new: Money,
        val timesPerYear: BigDecimal,
        val sharedWith: Int,
        override val result: Money,
    ) : SavingsCalculation {
        val share: Money get() = CostNormalizer.share(new - old, sharedWith)
    }

    /** An estimate: 12 × [monthly] × [percent]%. */
    data class Habit(
        val monthly: Money,
        val percent: Int,
        override val result: Money,
    ) : SavingsCalculation
}

/** Why a line does or does not add to the total. */
sealed interface SavingsLineStatus {
    /** Adds its saving to the total. */
    data object Counted : SavingsLineStatus

    /**
     * Touches a plan another line already acts on; only one action per plan counts.
     * [sameAmount] is true when both save the same, so the first one listed was kept.
     */
    data class Overlapped(val countedInsightId: String, val sameAmount: Boolean) : SavingsLineStatus

    /**
     * An overlap with nothing left to overlap: the line [countedInsightId] already cancels every
     * other plan of the group, so dropping this one as a duplicate would count twice.
     */
    data class OverlapEnded(val countedInsightId: String) : SavingsLineStatus

    /** A price rise is a warning, not an action: it counts only through cancelling or switching. */
    data object WarningOnly : SavingsLineStatus

    /** Its amount has no exchange rate to the base currency yet; it is listed in [SavingsBreakdown.unconverted]. */
    data object NoRate : SavingsLineStatus
}

/**
 * One insight with a yearly figure, the plans it acts on and whether it counts.
 * [plans] is empty for spending habits, which never compete with a plan. [saving] is null only for
 * an overlap whose plans are in different currencies: no figure can be named without a rate.
 */
data class SavingsLine(
    val insight: Insight,
    val saving: Money?,
    val plans: Set<Long>,
    val calculation: SavingsCalculation?,
    val status: SavingsLineStatus,
) {
    val counted: Boolean get() = status == SavingsLineStatus.Counted
}

/**
 * The possible yearly saving and every line that makes it up. The hero figure is [total], so the
 * number on the screen and the breakdown behind it are one computation.
 *
 * [lines] lists counted lines first (largest saving first), then the ones left out.
 * [unconverted] is what the total leaves out for lack of an exchange rate, merged per currency and
 * deduplicated per plan like the total itself.
 */
data class SavingsBreakdown(
    val currency: CurrencyCode,
    val total: Money,
    val lines: List<SavingsLine>,
    val unconverted: List<Money>,
) {
    companion object {
        /**
         * Composes the total from [insights] (already filtered of snoozed ones).
         *
         * - Only an insight that names an action with a calculable saving counts: cancelling an
         *   unused plan or a trial, dropping an overlap, switching to the yearly plan, cutting a
         *   habit. A price rise stays a warning.
         * - Several actions on the same plan count once, at the larger saving; on a tie the one
         *   ranked first by [SavingsInsights] wins. An overlap acts on the one plan it drops
         *   ([Insight.OverlappingSubscriptions.targetId]), and it no longer counts once counted
         *   cancellations leave no other plan of its group.
         * - Base-currency actions are decided first, so a saving without an exchange rate never
         *   takes a plan away from one that adds to the total. Savings in another currency are
         *   then deduplicated the same way, per currency, as [SavingsLineStatus.NoRate] lines and
         *   in [unconverted].
         * - An overlap across currencies names no winner: it is listed as [SavingsLineStatus.NoRate]
         *   and each of its plans without a rate is listed in [unconverted].
         *
         * [recurrings] supplies the operands of each calculation and the prices of a
         * cross-currency overlap; a plan missing from it leaves its line without them.
         */
        fun compose(
            insights: List<Insight>,
            recurrings: List<Recurring>,
            currency: CurrencyCode,
        ): SavingsBreakdown {
            val byId = recurrings.associateBy { it.id }
            val candidates = insights.mapNotNull { insight -> candidateOf(insight, byId) }
            val statuses = mutableMapOf<Candidate, SavingsLineStatus>()
            val claims = Claims()

            // Stable sorts: equal savings keep the ranking SavingsInsights gave them.
            val actions = candidates.filter { it.insight !is Insight.PriceIncrease && it.saving != null }
            actions
                .filter { it.saving?.currency == currency }
                .sortedByDescending { it.saving?.minor }
                .forEach { candidate ->
                    statuses[candidate] = claims.decide(candidate) ?: SavingsLineStatus.Counted
                }

            // A cross-currency overlap could drop any of its plans: each one without a rate
            // competes, at its own yearly price, with the other unconverted actions on that plan.
            val mixedOverlaps = candidates.filter { it.insight is Insight.OverlappingSubscriptions && it.saving == null }
            mixedOverlaps.forEach { statuses[it] = SavingsLineStatus.NoRate }
            val perPlan = mixedOverlaps.flatMap { overlap ->
                val group = (overlap.insight as Insight.OverlappingSubscriptions).recurringIds.toSet()
                group.mapNotNull { id ->
                    val yearly = byId[id]?.let(CostNormalizer::yearly) ?: return@mapNotNull null
                    if (yearly.currency == currency) return@mapNotNull null
                    Candidate(overlap.insight, yearly, setOf(id), cancels = setOf(id), keeps = group - id, null)
                }
            }
            val unconverted = linkedMapOf<CurrencyCode, Long>()
            (actions.filter { it.saving?.currency != currency } + perPlan)
                .groupBy { it.saving?.currency }
                .forEach { (code, group) ->
                    if (code == null) return@forEach
                    group.sortedByDescending { it.saving?.minor }.forEach { candidate ->
                        val reason = claims.decide(candidate)
                        if (reason == null) {
                            unconverted[code] = (unconverted[code] ?: 0L) + (candidate.saving?.minor ?: 0L)
                        }
                        if (candidate !in perPlan) statuses[candidate] = reason ?: SavingsLineStatus.NoRate
                    }
                }

            val lines = candidates.map { candidate ->
                SavingsLine(
                    insight = candidate.insight,
                    saving = candidate.saving,
                    plans = candidate.plans,
                    calculation = candidate.calculation,
                    status = statuses[candidate] ?: SavingsLineStatus.WarningOnly,
                )
            }
            val counted = lines.filter { it.counted }.sortedByDescending { it.saving?.minor }
            return SavingsBreakdown(
                currency = currency,
                total = Money(counted.sumOf { it.saving?.minor ?: 0L }, currency),
                lines = counted + lines.filterNot { it.counted },
                unconverted = unconverted.map { (code, minor) -> Money(minor, code) },
            )
        }

        /**
         * One action under consideration. [plans] are the plans it acts on, [cancels] the ones it
         * ends, [keeps] the ones an overlap needs to stay (at least one of them) to still be one.
         * Identity matters: two candidates may share an insight.
         */
        private class Candidate(
            val insight: Insight,
            val saving: Money?,
            val plans: Set<Long>,
            val cancels: Set<Long>,
            val keeps: Set<Long>,
            val calculation: SavingsCalculation?,
        )

        /** What the actions decided so far act on. */
        private class Claims {
            private val claimedBy = mutableMapOf<Long, Candidate>()
            private val cancelledBy = mutableMapOf<Long, Candidate>()
            private val overlaps = mutableListOf<Candidate>()

            /** Null when [candidate] can count (and it is then recorded), or why it cannot. */
            fun decide(candidate: Candidate): SavingsLineStatus? {
                candidate.plans.firstNotNullOfOrNull { claimedBy[it] }?.let { winner ->
                    return SavingsLineStatus.Overlapped(winner.insight.id, sameAmount = winner.saving == candidate.saving)
                }
                if (candidate.keeps.isNotEmpty() && candidate.keeps.all { it in cancelledBy }) {
                    val canceller = candidate.keeps.firstNotNullOf { cancelledBy[it] }
                    return SavingsLineStatus.OverlapEnded(canceller.insight.id)
                }
                if (candidate.cancels.isNotEmpty()) {
                    // Ending the last plan an overlap keeps would leave that overlap without a duplicate.
                    overlaps.firstOrNull { overlap ->
                        overlap.keeps.all { it in cancelledBy || it in candidate.cancels }
                    }?.let { overlap ->
                        return SavingsLineStatus.Overlapped(overlap.insight.id, sameAmount = overlap.saving == candidate.saving)
                    }
                }
                candidate.plans.forEach { claimedBy[it] = candidate }
                candidate.cancels.forEach { cancelledBy[it] = candidate }
                if (candidate.keeps.isNotEmpty()) overlaps += candidate
                return null
            }
        }

        private fun candidateOf(insight: Insight, recurrings: Map<Long, Recurring>): Candidate? {
            fun onPlan(id: Long, saving: Money, ends: Boolean) = Candidate(
                insight = insight,
                saving = saving,
                plans = setOf(id),
                cancels = if (ends) setOf(id) else emptySet(),
                keeps = emptySet(),
                calculation = calculationOf(insight, saving, recurrings),
            )
            return when (insight) {
                is Insight.UnusedSubscription -> onPlan(insight.recurringId, insight.yearlySaving, ends = true)
                is Insight.TrialEnding -> onPlan(insight.recurringId, insight.yearlySaving, ends = true)
                is Insight.AnnualPlanSaving -> onPlan(insight.recurringId, insight.yearlySaving, ends = false)
                is Insight.PriceIncrease -> onPlan(insight.recurringId, insight.yearlySaving, ends = false)
                is Insight.OverlappingSubscriptions -> {
                    val target = insight.targetId
                    val saving = insight.yearlySaving
                    val group = insight.recurringIds.toSet()
                    if (target == null || saving == null) {
                        Candidate(insight, null, group, emptySet(), emptySet(), null)
                    } else {
                        onPlan(target, saving, ends = true).let {
                            Candidate(insight, saving, it.plans, it.cancels, keeps = group - target, it.calculation)
                        }
                    }
                }
                is Insight.SmallFrequentSpend -> Candidate(
                    insight = insight,
                    saving = insight.yearlySaving,
                    plans = emptySet(),
                    cancels = emptySet(),
                    keeps = emptySet(),
                    calculation = calculationOf(insight, insight.yearlySaving, recurrings),
                )
                is Insight.CategorySpike,
                is Insight.BudgetAtRisk,
                is Insight.NoSpendStreak,
                -> null
            }
        }

        /** The plan an overlap suggests dropping: the cheapest one, as [SavingsInsights] chose it. */
        fun overlapTarget(insight: Insight.OverlappingSubscriptions, recurrings: Map<Long, Recurring>): Recurring? =
            insight.targetId?.let { recurrings[it] }

        private fun calculationOf(
            insight: Insight,
            saving: Money,
            recurrings: Map<Long, Recurring>,
        ): SavingsCalculation? {
            val calculation = when (insight) {
                is Insight.UnusedSubscription -> recurrings[insight.recurringId]?.let(::yearlyCost)
                is Insight.TrialEnding -> recurrings[insight.recurringId]?.let(::yearlyCost)
                is Insight.OverlappingSubscriptions -> overlapTarget(insight, recurrings)?.let(::yearlyCost)
                is Insight.AnnualPlanSaving -> recurrings[insight.recurringId]?.let { r ->
                    val annual = r.annualAlternative ?: return@let null
                    val current = yearlyCost(r)
                    if (annual.currency != current.result.currency) return@let null
                    val switch = SavingsCalculation.AnnualSwitch(current, annual, current.result)
                    switch.copy(result = current.result - switch.annualShare)
                }
                is Insight.PriceIncrease -> recurrings[insight.recurringId]?.let { r ->
                    SavingsCalculation.PriceRise(
                        old = insight.old,
                        new = insight.new,
                        timesPerYear = CostNormalizer.timesPerYear(r.cycle),
                        sharedWith = r.sharedWith,
                        result = CostNormalizer.yearly(r.copy(amount = insight.new - insight.old)),
                    )
                }
                is Insight.SmallFrequentSpend ->
                    SavingsCalculation.Habit(insight.monthly, insight.savingPercent, saving)
                is Insight.CategorySpike,
                is Insight.BudgetAtRisk,
                is Insight.NoSpendStreak,
                -> null
            }
            // A line that would show a different figure than the one counted is worse than none.
            return calculation?.takeIf { it.result == saving }
        }

        private fun yearlyCost(r: Recurring) = SavingsCalculation.YearlyCost(
            price = r.amount,
            timesPerYear = CostNormalizer.timesPerYear(r.cycle),
            sharedWith = r.sharedWith,
            result = CostNormalizer.yearly(r),
        )
    }
}
