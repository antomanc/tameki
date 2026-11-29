package dev.antomanc.tameki.core.model.money

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.PricePoint
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringType
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RecurringToBaseTest {
    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")
    private val gbp = CurrencyCode("GBP")
    private val day = LocalDate.of(2026, 11, 18)

    /** Dollars convert at 0,90; every other currency has no rate. */
    private val rates = object : ExchangeRates {
        override suspend fun convert(money: Money, to: CurrencyCode, on: LocalDate): Money? =
            if (money.currency == usd && to == eur) Money(money.minor * 9 / 10, eur) else null

        override suspend fun setManualRate(from: CurrencyCode, to: CurrencyCode, rate: String, since: LocalDate) = Unit

        override suspend fun refreshRemoteRates(base: CurrencyCode): Boolean = true
    }

    private fun plan(
        amount: Money,
        annual: Money? = null,
        history: List<PricePoint> = emptyList(),
    ) = Recurring(
        id = 1,
        type = RecurringType.SUBSCRIPTION,
        name = "Plan",
        amount = amount,
        cycle = Cycle(1, CycleUnit.MONTH),
        startDate = LocalDate.of(2026, 1, 1),
        nextDate = LocalDate.of(2026, 12, 1),
        annualAlternative = annual,
        priceHistory = history,
    )

    @Test
    fun convertsThePriceTheYearlyPlanAndTheHistoryTogether() = runTest {
        val history = listOf(PricePoint(Money(1_000, usd), day.minusYears(1)), PricePoint(Money(1_200, usd), day))
        val converted = rates.recurringToBase(plan(Money(1_200, usd), Money(12_000, usd), history), eur, day)

        assertThat(converted.amount).isEqualTo(Money(1_080, eur))
        assertThat(converted.annualAlternative).isEqualTo(Money(10_800, eur))
        assertThat(converted.priceHistory.map { it.amount }).containsExactly(Money(900, eur), Money(1_080, eur)).inOrder()
    }

    @Test
    fun aPriceWithoutARateKeepsThePlanInItsOwnCurrency() = runTest {
        val original = plan(Money(1_000, gbp), Money(10_000, gbp))

        assertThat(rates.recurringToBase(original, eur, day)).isSameInstanceAs(original)
    }

    @Test
    fun aYearlyPlanWithoutARateIsDroppedAloneAndThePriceStillConverts() = runTest {
        val converted = rates.recurringToBase(plan(Money(1_000, usd), annual = Money(8_000, gbp)), eur, day)

        assertThat(converted.amount).isEqualTo(Money(900, eur))
        assertThat(converted.annualAlternative).isNull()
    }

    @Test
    fun aHistoryWithOnePointWithoutARateIsDroppedWhole() = runTest {
        val history = listOf(PricePoint(Money(800, gbp), day.minusYears(1)), PricePoint(Money(1_000, usd), day))
        val converted = rates.recurringToBase(plan(Money(1_000, usd), history = history), eur, day)

        assertThat(converted.amount).isEqualTo(Money(900, eur))
        assertThat(converted.priceHistory).isEmpty()
    }

    @Test
    fun aPlanAlreadyInTheBaseCurrencyIsUnchanged() = runTest {
        val original = plan(Money(1_000, eur), Money(10_000, eur))

        assertThat(rates.recurringToBase(original, eur, day)).isSameInstanceAs(original)
    }
}
