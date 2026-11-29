package dev.antomanc.tameki.core.model.insight

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.PricePoint
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.Worth
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Test

class SavingsBreakdownTest {
    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")
    private val today = LocalDate.of(2026, 11, 18)

    private fun sub(
        id: Long,
        minor: Long,
        categoryId: Long? = id * 100,
        worth: Worth? = null,
        status: RecurringStatus = RecurringStatus.ACTIVE,
        annual: Long? = null,
        history: List<PricePoint> = emptyList(),
        trialEnds: LocalDate? = null,
        currency: CurrencyCode = eur,
        sharedWith: Int = 1,
        endsOn: LocalDate? = null,
    ) = Recurring(
        id = id,
        type = RecurringType.SUBSCRIPTION,
        name = "Sub$id",
        amount = Money(minor, currency),
        cycle = Cycle(1, CycleUnit.MONTH),
        startDate = LocalDate.of(2026, 1, 1),
        nextDate = LocalDate.of(2026, 12, 1),
        categoryId = categoryId,
        worth = worth,
        status = status,
        annualAlternative = annual?.let { Money(it, currency) },
        priceHistory = history,
        trialEndsOn = trialEnds,
        sharedWith = sharedWith,
        endsOn = endsOn,
    )

    private fun breakdown(vararg recurrings: Recurring, transactions: List<Transaction> = emptyList()): SavingsBreakdown {
        val list = recurrings.toList()
        val insights = SavingsInsights.compute(
            InsightInput(recurrings = list, transactionsThisMonth = transactions),
            today,
        )
        return SavingsBreakdown.compose(insights, list, eur)
    }

    private fun SavingsBreakdown.line(id: String) = lines.single { it.insight.id == id }

    @Test
    fun cancellingBeatsSwitchingOnTheSamePlan() {
        // €10/month: the yearly plan at €90 saves €30, cancelling an unused plan saves €120.
        val result = breakdown(sub(1, 1_000, worth = Worth.UNUSED, annual = 9_000))

        assertThat(result.total).isEqualTo(Money(12_000, eur))
        assertThat(result.line("unused-1").status).isEqualTo(SavingsLineStatus.Counted)
        assertThat(result.line("annual-1").status)
            .isEqualTo(SavingsLineStatus.Overlapped(countedInsightId = "unused-1", sameAmount = false))
    }

    @Test
    fun annualSwitchCarriesItsCalculation() {
        // 12 × €9,99 − €99 = €20,88
        val result = breakdown(sub(1, 999, annual = 9_900))

        val line = result.line("annual-1")
        assertThat(line.status).isEqualTo(SavingsLineStatus.Counted)
        val calculation = line.calculation as SavingsCalculation.AnnualSwitch
        assertThat(calculation.current.price).isEqualTo(Money(999, eur))
        assertThat(calculation.current.timesPerYear.compareTo(BigDecimal(12))).isEqualTo(0)
        assertThat(calculation.current.result).isEqualTo(Money(11_988, eur))
        assertThat(calculation.annualPrice).isEqualTo(Money(9_900, eur))
        assertThat(calculation.result).isEqualTo(Money(2_088, eur))
        assertThat(result.total).isEqualTo(Money(2_088, eur))
    }

    @Test
    fun aPriceRiseIsAWarningAndNeverCounts() {
        val rise = listOf(
            PricePoint(Money(1_099, eur), LocalDate.of(2025, 1, 1)),
            PricePoint(Money(1_299, eur), today.minusDays(10)),
        )
        val result = breakdown(sub(1, 1_299, history = rise))

        val line = result.line("price-1")
        assertThat(line.status).isEqualTo(SavingsLineStatus.WarningOnly)
        assertThat(line.saving).isEqualTo(Money(2_400, eur))
        val calculation = line.calculation as SavingsCalculation.PriceRise
        assertThat(calculation.old).isEqualTo(Money(1_099, eur))
        assertThat(calculation.new).isEqualTo(Money(1_299, eur))
        assertThat(result.total.isZero).isTrue()
    }

    @Test
    fun aPriceRiseCountsOnlyThroughAnActionOnThatPlan() {
        val rise = listOf(
            PricePoint(Money(1_099, eur), LocalDate.of(2025, 1, 1)),
            PricePoint(Money(1_299, eur), today.minusDays(10)),
        )
        val result = breakdown(sub(1, 1_299, history = rise, annual = 12_000))

        // 12 × €12,99 − €120 = €35,88; the €24 rise is not added on top.
        assertThat(result.line("annual-1").status).isEqualTo(SavingsLineStatus.Counted)
        assertThat(result.line("price-1").status).isEqualTo(SavingsLineStatus.WarningOnly)
        assertThat(result.total).isEqualTo(Money(3_588, eur))
    }

    @Test
    fun anOverlapClaimsOnlyThePlanItDrops() {
        // Same category: the overlap drops the cheaper sub 1 (€180); switching sub 2, the plan the
        // overlap keeps, to its yearly plan still saves €20. Both can be done: €200 in all.
        val result = breakdown(
            sub(1, 1_500, categoryId = 7),
            sub(2, 1_800, categoryId = 7, annual = 19_600),
        )

        val overlap = result.lines.single { it.insight is Insight.OverlappingSubscriptions }
        assertThat(overlap.status).isEqualTo(SavingsLineStatus.Counted)
        assertThat(overlap.plans).containsExactly(1L)
        assertThat((overlap.calculation as SavingsCalculation.YearlyCost).price).isEqualTo(Money(1_500, eur))
        assertThat(result.line("annual-2").status).isEqualTo(SavingsLineStatus.Counted)
        assertThat(result.total).isEqualTo(Money(20_000, eur))
    }

    @Test
    fun aSwitchOnThePlanAnOverlapDropsLosesToTheLargerOverlap() {
        // The overlap drops sub 1 (€180); switching sub 1 to its yearly plan saves only €30.
        val result = breakdown(
            sub(1, 1_500, categoryId = 7, annual = 15_000),
            sub(2, 1_800, categoryId = 7),
        )

        val overlap = result.lines.single { it.insight is Insight.OverlappingSubscriptions }
        assertThat(result.line("annual-1").status)
            .isEqualTo(SavingsLineStatus.Overlapped(countedInsightId = overlap.insight.id, sameAmount = false))
        assertThat(result.total).isEqualTo(Money(18_000, eur))
    }

    @Test
    fun cancellingTheOtherPlanOfAPairEndsTheOverlap() {
        // Sub 2 is unused (€216): once it is cancelled, sub 1 is no longer a duplicate.
        val result = breakdown(sub(1, 1_500, categoryId = 7), sub(2, 1_800, categoryId = 7, worth = Worth.UNUSED))

        val overlap = result.lines.single { it.insight is Insight.OverlappingSubscriptions }
        assertThat(result.line("unused-2").status).isEqualTo(SavingsLineStatus.Counted)
        assertThat(overlap.status).isEqualTo(SavingsLineStatus.OverlapEnded(countedInsightId = "unused-2"))
        assertThat(result.total).isEqualTo(Money(21_600, eur))
    }

    @Test
    fun anOverlapOfThreeStillCountsAfterOneOtherPlanIsCancelled() {
        // Cancelling unused sub 3 leaves subs 1 and 2 overlapping: dropping sub 1 still saves €120.
        val result = breakdown(
            sub(1, 1_000, categoryId = 7),
            sub(2, 1_500, categoryId = 7),
            sub(3, 1_800, categoryId = 7, worth = Worth.UNUSED),
        )

        val overlap = result.lines.single { it.insight is Insight.OverlappingSubscriptions }
        assertThat(overlap.status).isEqualTo(SavingsLineStatus.Counted)
        assertThat(result.total).isEqualTo(Money(21_600 + 12_000, eur))
    }

    @Test
    fun aSavingWithoutARateNeverTakesAPlanFromABaseCurrencyAction() {
        // More minor units in dollars than in euros must not decide which action counts.
        val insights = listOf(
            Insight.UnusedSubscription(recurringId = 1, worth = Worth.UNUSED, yearlySaving = Money(50_000, usd)),
            Insight.AnnualPlanSaving(recurringId = 1, yearlySaving = Money(2_000, eur)),
        )

        val result = SavingsBreakdown.compose(insights, emptyList(), eur)

        assertThat(result.line("annual-1").status).isEqualTo(SavingsLineStatus.Counted)
        assertThat(result.line("unused-1").status)
            .isEqualTo(SavingsLineStatus.Overlapped(countedInsightId = "annual-1", sameAmount = false))
        assertThat(result.unconverted).isEmpty()
        assertThat(result.total).isEqualTo(Money(2_000, eur))
    }

    @Test
    fun anOverlapAcrossCurrenciesNamesNoWinnerAndListsItsUnconvertedPlans() {
        // Sub 2 has no rate yet: €10 and $8 cannot say which plan is cheaper.
        val result = breakdown(
            sub(1, 1_000, categoryId = 7, annual = 10_000),
            sub(2, 800, categoryId = 7, currency = usd),
        )

        val overlap = result.lines.single { it.insight is Insight.OverlappingSubscriptions }
        assertThat((overlap.insight as Insight.OverlappingSubscriptions).targetId).isNull()
        assertThat(overlap.saving).isNull()
        assertThat(overlap.status).isEqualTo(SavingsLineStatus.NoRate)
        assertThat(result.line("annual-1").status).isEqualTo(SavingsLineStatus.Counted)
        assertThat(result.unconverted).containsExactly(Money(9_600, usd))
        assertThat(result.total).isEqualTo(Money(2_000, eur))
    }

    @Test
    fun anUnconvertedPlanIsListedOnceWhenAnOverlapAlsoCoversIt() {
        val result = breakdown(
            sub(1, 1_000, categoryId = 7),
            sub(2, 800, categoryId = 7, currency = usd, worth = Worth.UNUSED),
        )

        assertThat(result.line("unused-2").status).isEqualTo(SavingsLineStatus.NoRate)
        assertThat(result.unconverted).containsExactly(Money(9_600, usd))
        assertThat(result.total.isZero).isTrue()
    }

    @Test
    fun unconvertedSavingsAreDedupedPerCurrency() {
        val gbp = CurrencyCode("GBP")
        val result = breakdown(
            sub(1, 1_000, worth = Worth.UNUSED, annual = 9_000, currency = usd),
            sub(2, 500, worth = Worth.UNUSED, annual = 5_000, currency = gbp),
        )

        assertThat(result.line("annual-1").status)
            .isEqualTo(SavingsLineStatus.Overlapped(countedInsightId = "unused-1", sameAmount = false))
        assertThat(result.line("annual-2").status)
            .isEqualTo(SavingsLineStatus.Overlapped(countedInsightId = "unused-2", sameAmount = false))
        assertThat(result.unconverted).containsExactly(Money(12_000, usd), Money(6_000, gbp))
        assertThat(result.total.isZero).isTrue()
    }

    @Test
    fun aSharedPlanSwitchesToItsShareOfTheYearlyPlan() {
        // €20/month split by two is €120 a year each; the €100 yearly plan is €50 each: €70 saved.
        val result = breakdown(sub(1, 2_000, annual = 10_000, sharedWith = 2))

        val calculation = result.line("annual-1").calculation as SavingsCalculation.AnnualSwitch
        assertThat(calculation.current.share).isEqualTo(Money(1_000, eur))
        assertThat(calculation.annualShare).isEqualTo(Money(5_000, eur))
        assertThat(calculation.result).isEqualTo(Money(7_000, eur))
        assertThat(result.total).isEqualTo(Money(7_000, eur))
    }

    @Test
    fun anUnusedPlanOutranksTheOverlapItBelongsTo() {
        // Sub 1 is unused (€120) and overlaps with sub 2; the overlap would also save €120.
        val result = breakdown(sub(1, 1_000, categoryId = 7, worth = Worth.UNUSED), sub(2, 1_500, categoryId = 7))

        val overlap = result.lines.single { it.insight is Insight.OverlappingSubscriptions }
        assertThat(result.line("unused-1").status).isEqualTo(SavingsLineStatus.Counted)
        assertThat(overlap.status)
            .isEqualTo(SavingsLineStatus.Overlapped(countedInsightId = "unused-1", sameAmount = true))
        assertThat(result.total).isEqualTo(Money(12_000, eur))
    }

    @Test
    fun aTrialThatIsAlsoUnusedCountsOnce() {
        val result = breakdown(
            sub(1, 799, worth = Worth.RARELY, status = RecurringStatus.TRIAL, trialEnds = today.plusDays(3)),
        )

        assertThat(result.lines.count { it.counted }).isEqualTo(1)
        assertThat(result.lines.single { !it.counted }.status)
            .isInstanceOf(SavingsLineStatus.Overlapped::class.java)
        assertThat(result.total).isEqualTo(Money(9_588, eur))
    }

    @Test
    fun aSharedPlanShowsItsShareRoundedFirst() {
        // €15,99 split by two is €8,00 (half-even), so the year is €96, not €95,94.
        val result = breakdown(sub(1, 1_599, worth = Worth.UNUSED, sharedWith = 2))

        val calculation = result.line("unused-1").calculation as SavingsCalculation.YearlyCost
        assertThat(calculation.sharedWith).isEqualTo(2)
        assertThat(calculation.share).isEqualTo(Money(800, eur))
        assertThat(calculation.result).isEqualTo(Money(9_600, eur))
        assertThat(result.total).isEqualTo(Money(9_600, eur))
    }

    @Test
    fun aHabitIsCountedAsTheEstimateTheRulesApplied() {
        val coffees = (1..10).map { day ->
            Transaction(
                kind = TransactionKind.EXPENSE,
                amount = Money(150, eur),
                accountId = 1,
                merchant = "Bar",
                occurredAt = LocalDateTime.of(2026, 11, day, 8, 0),
            )
        }
        val result = breakdown(transactions = coffees)

        val line = result.line("frequent-Bar")
        assertThat(line.calculation).isEqualTo(SavingsCalculation.Habit(Money(1_500, eur), 50, Money(9_000, eur)))
        assertThat(line.plans).isEmpty()
        assertThat(result.total).isEqualTo(Money(9_000, eur))
    }

    @Test
    fun aSavingWithoutARateIsListedApartAndOncePerPlan() {
        val result = breakdown(
            sub(1, 1_000, worth = Worth.UNUSED, annual = 9_000, currency = usd),
            sub(2, 500, worth = Worth.UNUSED),
        )

        assertThat(result.line("unused-1").status).isEqualTo(SavingsLineStatus.NoRate)
        assertThat(result.line("annual-1").status)
            .isEqualTo(SavingsLineStatus.Overlapped(countedInsightId = "unused-1", sameAmount = false))
        assertThat(result.unconverted).containsExactly(Money(12_000, usd))
        assertThat(result.total).isEqualTo(Money(6_000, eur))
    }

    @Test
    fun theTotalIsTheSumOfTheCountedLinesListedFirst() {
        val result = breakdown(
            sub(1, 1_000, worth = Worth.UNUSED, annual = 9_000),
            sub(2, 999, annual = 9_900),
            sub(3, 3_499, worth = Worth.RARELY),
        )

        val counted = result.lines.takeWhile { it.counted }
        assertThat(result.lines.drop(counted.size).none { it.counted }).isTrue()
        assertThat(counted.map { it.insight.id }).containsExactly("unused-3", "unused-1", "annual-2").inOrder()
        assertThat(result.total.minor).isEqualTo(counted.sumOf { it.saving?.minor ?: 0L })
        assertThat(SavingsInsights.totalYearlySaving(result.lines.map { it.insight }, eur)).isEqualTo(result.total)
    }

    @Test
    fun aPlanWithAPendingFinalChargeAddsNothing() {
        val result = breakdown(sub(1, 1_000, worth = Worth.UNUSED, annual = 9_000, endsOn = today.plusDays(5)))

        assertThat(result.lines).isEmpty()
        assertThat(result.total.isZero).isTrue()
    }

    @Test
    fun everyCalculationShowsTheFigureItExplains() {
        val result = breakdown(
            sub(1, 1_000, worth = Worth.UNUSED, annual = 9_000),
            sub(2, 1_500, categoryId = 7),
            sub(3, 1_800, categoryId = 7),
            sub(4, 799, status = RecurringStatus.TRIAL, trialEnds = today.plusDays(2)),
        )

        assertThat(result.lines).isNotEmpty()
        result.lines.forEach { line ->
            assertThat(line.calculation).isNotNull()
            assertThat(line.calculation?.result).isEqualTo(line.saving)
        }
    }
}
