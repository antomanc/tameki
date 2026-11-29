package dev.antomanc.tameki.feature.insights

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.insight.SavingsCalculation
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import java.math.BigDecimal
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The breakdown behind the Save hero, in Italian: counted lines with their calculation, then the
 * ones left out with the reason (a larger action on the same plan, a price-rise warning, a plan
 * still waiting for its exchange rate) and the partial-total notice.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavingsBreakdownScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun light() = shoot(prefix = "insights_breakdown_light", dark = false, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun dark() = shoot(prefix = "insights_breakdown_dark", dark = true, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun fontScale200() = shoot(prefix = "insights_breakdown_font200", dark = false, fontScale = 2f)

    private fun state(): SavingsBreakdownUi {
        val usd = CurrencyCode("USD")
        val sample = sampleSavingsBreakdown()
        val foreign = SavingsLineUi(
            id = "unused-9",
            action = SavingsActionUi.Cancel("ChatGPT Plus"),
            saving = money(24000, usd),
            calculation = SavingsCalculation.YearlyCost(money(2000, usd), BigDecimal(12), 1, money(24000, usd)),
            status = SavingsLineStatusUi.NoRate,
        )
        val eur = sample.total.currency
        // A family plan: the line shows the rounded share, 12 × €8 = €96.
        val shared = SavingsLineUi(
            id = "unused-6",
            action = SavingsActionUi.Cancel("YouTube Premium Family"),
            saving = money(9600, eur),
            calculation = SavingsCalculation.YearlyCost(money(1599, eur), BigDecimal(12), 2, money(9600, eur)),
            status = SavingsLineStatusUi.Counted,
        )
        val ended = SavingsLineUi(
            id = "overlap-7-7-8",
            action = SavingsActionUi.DropOverlap("Now TV"),
            saving = money(11988, eur),
            calculation = SavingsCalculation.YearlyCost(money(999, eur), BigDecimal(12), 1, money(11988, eur)),
            status = SavingsLineStatusUi.OverlapEnded(SavingsActionUi.Cancel("Sky")),
        )
        // Plans in two currencies: no figure until the rate arrives.
        val mixed = SavingsLineUi(
            id = "overlap-8-9-10",
            action = SavingsActionUi.DropOverlap(null),
            saving = null,
            calculation = null,
            status = SavingsLineStatusUi.NoRate,
        )
        val counted = listOf(shared) + sample.counted
        return sample.copy(
            total = money(sample.total.minor + 9600, eur),
            lines = counted + sample.notCounted + ended + foreign + mixed,
            unconverted = listOf(money(24000, usd)),
        )
    }

    private fun shoot(prefix: String, dark: Boolean, fontScale: Float) {
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    // The sheet's own surface, without the scrim and drag handle of a live sheet.
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Box(Modifier.padding(top = 24.dp)) {
                            SavingsBreakdownContent(savings = state(), onRefreshRates = {})
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${prefix}_1.png")
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${prefix}_2.png")
    }
}
