package dev.antomanc.tameki.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun light() = capture("home_light", dark = false, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun dark() = capture("home_dark", dark = true, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun fontScale200() = capture("home_font200", dark = false, fontScale = 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun revealedLight() = capture("home_revealed_light", dark = false, fontScale = 1f, state = revealedState())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun hiddenLight() = capture("home_hidden_light", dark = false, fontScale = 1f, state = hiddenState())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun hiddenDark() = capture("home_hidden_dark", dark = true, fontScale = 1f, state = hiddenState())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun hiddenFontScale200() = capture("home_hidden_font200", dark = false, fontScale = 2f, state = hiddenState())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun balanceOverflowLight() = captureBalanceOverflow("light", false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun balanceOverflowDark() = captureBalanceOverflow("dark", true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun balanceOverflowFont200() = captureBalanceOverflow("font200", false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun chargedRowLight() = captureChargedRow("light", false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun chargedRowDark() = captureChargedRow("dark", true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun chargedRowFont200() = captureChargedRow("font200", false, 2f)

    private fun captureChargedRow(name: String, dark: Boolean, scale: Float) {
        capture("home_charge_$name", dark, scale, state = chargeState())
        compose.onNodeWithText("Addebitati", substring = true).assertIsDisplayed()
    }

    private fun chargeState(): HomeUiState {
        val state = sampleHomeState()
        val row = state.recent.first()
        return HomeUiState(
            loading = false,
            recent = listOf(row.copy(transaction = row.transaction.copy(
                amount = Money(1000, CurrencyCode("USD")),
                chargedAmount = Money(930, CurrencyCode("EUR")),
            ))),
        )
    }

    private fun captureBalanceOverflow(suffix: String, dark: Boolean, fontScale: Float) {
        val account = sampleHomeState().accountBalances.first().copy(balance = null)
        val state = HomeUiState(loading = false, accountBalances = listOf(account))
        capture("home_balance_overflow_$suffix", dark, fontScale, state)
        compose.onNodeWithText("Saldo troppo grande da mostrare.").assertIsDisplayed()
    }

    @Test
    fun refundsLight() = capture("home_refunds_light", dark = false, fontScale = 1f, state = refundState())

    @Test
    fun refundsDark() = capture("home_refunds_dark", dark = true, fontScale = 1f, state = refundState())

    @Test
    fun refundsFontScale200() = capture("home_refunds_font200", dark = false, fontScale = 2f, state = refundState())

    @Test
    fun refundRowLight() = capture("home_refund_row_light", dark = false, fontScale = 1f, state = refundRowState())

    @Test
    fun refundRowDark() = capture("home_refund_row_dark", dark = true, fontScale = 1f, state = refundRowState())

    @Test
    fun refundRowFontScale200() = capture("home_refund_row_font200", dark = false, fontScale = 2f, state = refundRowState())

    /** A linked refund among the recent rows reads «Rimborso · Zalando», not as plain income. */
    private fun refundRowState() = refundState().let { base ->
        val eur = base.baseCurrency
        val refund = HomeTransaction(
            transaction = dev.antomanc.tameki.core.model.entity.Transaction(
                id = 99,
                kind = dev.antomanc.tameki.core.model.entity.TransactionKind.INCOME,
                amount = dev.antomanc.tameki.core.model.Money(8_000, eur),
                accountId = 1,
                merchant = "Zalando",
                occurredAt = java.time.LocalDateTime.of(2026, 11, 18, 9, 10),
                refundOf = 41,
            ),
            title = "Zalando",
            categoryKey = "other",
            meta = "Carta · 09:10",
            income = true,
            refund = dev.antomanc.tameki.core.ui.components.RefundBadge("Zalando"),
        )
        base.copy(recent = listOf(refund) + base.recent)
    }

    /** Q22: €300 budget, €80 refunded for last month's purchase: €380 available, limit still €300. */
    private fun refundState() = sampleHomeState().let { base ->
        val eur = base.baseCurrency
        base.copy(
            hero = base.hero?.copy(
                amount = dev.antomanc.tameki.core.model.Money(38_000, eur),
                spentThisMonth = dev.antomanc.tameki.core.model.Money(0, eur),
                upcomingRecurring = dev.antomanc.tameki.core.model.Money(0, eur),
                budgetLimit = dev.antomanc.tameki.core.model.Money(30_000, eur),
                refundsThisMonth = dev.antomanc.tameki.core.model.Money(8_000, eur),
            ),
            expectedByToday = dev.antomanc.tameki.core.model.Money(1_226, eur),
        )
    }

    private fun hiddenState() = sampleHomeState().copy(hideBalancesOnOpen = true, balancesHidden = true)

    /** Option on, figures revealed: the eye offers to hide them again. */
    private fun revealedState() = sampleHomeState().copy(hideBalancesOnOpen = true, balancesHidden = false)

    private fun capture(
        name: String,
        dark: Boolean,
        fontScale: Float,
        state: HomeUiState = sampleHomeState(),
    ) {
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        HomeScreen(
                            state = state,
                            onOpenSettings = {},
                            onOpenActivity = {},
                            onOpenInbox = {},
                            onSeeAllRenewals = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
}
