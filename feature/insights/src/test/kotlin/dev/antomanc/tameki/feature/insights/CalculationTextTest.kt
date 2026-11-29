package dev.antomanc.tameki.feature.insights

import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.insight.SavingsCalculation
import dev.antomanc.tameki.core.model.recurring.CostNormalizer
import dev.antomanc.tameki.core.ui.format.MoneyFormatter
import java.math.BigDecimal
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The calculation line under each breakdown row, as the user reads it: it must add up. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-rIT")
class CalculationTextTest {
    @get:Rule val compose = createComposeRule()

    private val eur = CurrencyCode("EUR")
    private val formatter = MoneyFormatter(Locale.ITALY, baseCurrency = eur)

    private fun money(minor: Long) = Money(minor, eur)

    /** An amount as the line prints it: «€ 8», «€ 9,99». */
    private fun shown(minor: Long) = formatter.format(money(minor), omitZeroFraction = true)

    private fun render(calculation: SavingsCalculation): String {
        var text = ""
        compose.setContent { text = calculationText(calculation, formatter) }
        compose.waitForIdle()
        return text
    }

    @Test
    fun aSharedPlanShowsItsRoundedShare() {
        // €15,99 ÷ 2 rounds to €8,00 first, as CostNormalizer.yearly does: 12 × €8 = €96, not €95,94.
        val text = render(SavingsCalculation.YearlyCost(money(1_599), BigDecimal(12), 2, money(9_600)))

        assertThat(text).isEqualTo("12 × " + shown(800) + " = " + shown(9_600))
    }

    @Test
    fun aSharedYearlySwitchSubtractsTheShareOfTheYearlyPlan() {
        val current = SavingsCalculation.YearlyCost(money(2_000), BigDecimal(12), 2, money(12_000))
        val text = render(SavingsCalculation.AnnualSwitch(current, money(10_000), money(7_000)))

        assertThat(text).isEqualTo("12 × " + shown(1_000) + " − " + shown(5_000) + " = " + shown(7_000))
    }

    @Test
    fun aSharedPriceRiseShowsTheRoundedShareOfTheRise() {
        // (€12,99 − €10,98) ÷ 2 = €1,005, rounded half-even to €1,00: 12 × €1 = €12.
        val text = render(SavingsCalculation.PriceRise(money(1_098), money(1_299), BigDecimal(12), 2, money(1_200)))

        assertThat(text).isEqualTo("12 × " + shown(100) + " = " + shown(1_200))
    }

    @Test
    fun aFactorWithMoreDecimalsThanShownIsMarkedApproximate() {
        // Every 7 days: 365,25 ÷ 7 = 52,178571…, shown as ≈52,1786.
        val times = CostNormalizer.timesPerYear(Cycle(7, CycleUnit.DAY))
        val text = render(SavingsCalculation.YearlyCost(money(999), times, 1, money(52_126)))

        assertThat(text).isEqualTo("≈52,1786 × " + shown(999) + " = " + shown(52_126))
    }

    @Test
    fun anExactWeeklyFactorIsShownAsIs() {
        val times = CostNormalizer.timesPerYear(Cycle(1, CycleUnit.WEEK))
        val text = render(SavingsCalculation.YearlyCost(money(500), times, 1, money(26_089)))

        assertThat(text).isEqualTo("52,1785 × " + shown(500) + " = " + shown(26_089))
    }

    @Test
    fun aHabitReadsAsAPercentWithoutASpace() {
        val text = render(SavingsCalculation.Habit(money(3_710), 50, money(22_260)))

        assertThat(text).isEqualTo("12 × " + shown(3_710) + " × 50% = " + shown(22_260))
    }
}
