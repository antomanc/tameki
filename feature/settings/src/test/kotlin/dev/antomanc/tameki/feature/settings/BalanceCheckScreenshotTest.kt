package dev.antomanc.tameki.feature.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.account.BalanceAtDate
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.ui.navigation.ActivityRoute
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
class BalanceCheckScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val eur = CurrencyCode("EUR")
    private val card = Account(id = 1, name = "Carta di credito", currency = eur, type = AccountType.CARD)
    private val date = LocalDate.of(2026, 11, 18)
    private val route = ActivityRoute(accountId = card.id, statementEpochDay = date.toEpochDay())
    private val state = BalanceCheckUiState(
        date = date,
        today = date.plusDays(3),
        accounts = listOf(card),
        account = card,
        actual = Money(-34_135, eur),
        calculated = BalanceAtDate(Money(-33_045, eur), excludesOtherCurrencies = true, recordedMovements = 3),
        difference = Money(-1_090, eur),
        loading = false,
        movements = route,
    )

    @Test fun light() = capture("light", false, 1f)
    @Test fun dark() = capture("dark", true, 1f)
    @Test fun font200() = capture("font200", false, 2f)

    @Test
    fun signAndReviewActionsSendTheSelectedAccountData() {
        var entered: Money? = null
        var opened: ActivityRoute? = null
        render(false, 1f, onAmount = { _, _, amount -> entered = amount }, onViewMovements = { opened = it })
        compose.onNodeWithContentDescription("Cambia segno del saldo").performClick()
        compose.runOnIdle { assertThat(entered).isEqualTo(Money(34_135, eur)) }
        compose.onNodeWithText("Vedi movimenti").performClick()
        compose.runOnIdle { assertThat(opened).isEqualTo(route) }
    }

    @Test
    fun pastedOverdraftRemainsNegativeUntilTheSignButtonIsPressed() {
        var entered: Money? = null
        render(false, 1f, onAmount = { _, _, amount -> entered = amount })
        compose.onNode(hasSetTextAction()).performTextReplacement("−125,00")
        compose.runOnIdle { assertThat(entered).isEqualTo(Money(-12_500, eur)) }
        compose.onNodeWithContentDescription("Cambia segno del saldo").performClick()
        compose.runOnIdle { assertThat(entered).isEqualTo(Money(12_500, eur)) }
    }

    @Test fun estimatedLight() = captureEstimated("light", false, 1f)
    @Test fun estimatedDark() = captureEstimated("dark", true, 1f)
    @Test fun estimatedFont200() = captureEstimated("font200", false, 2f)

    private fun captureEstimated(suffix: String, dark: Boolean, fontScale: Float) {
        val estimated = state.copy(
            calculated = BalanceAtDate(
                Money(-33_045, eur), excludesOtherCurrencies = false, recordedMovements = 3, estimatedMovements = 2,
            ),
        )
        render(dark, fontScale, uiState = estimated)
        compose.onNodeWithText(
            "2 movimenti in altre valute sono stimati: la differenza può dipendere da questi.",
        ).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings_balance_estimated_$suffix.png")
    }

    @Test fun noHistoryLight() = captureNoHistory("light", false, 1f)
    @Test fun noHistoryDark() = captureNoHistory("dark", true, 1f)
    @Test fun noHistoryFont200() = captureNoHistory("font200", false, 2f)

    private fun captureNoHistory(suffix: String, dark: Boolean, fontScale: Float) {
        val archived = card.copy(archived = true)
        val noHistory = state.copy(
            accounts = listOf(archived),
            account = archived,
            actual = null,
            calculated = BalanceAtDate(Money.zero(eur), excludesOtherCurrencies = false),
            difference = null,
        )
        render(dark, fontScale, uiState = noHistory)
        compose.onNode(hasClickAction() and hasContentDescription("Conto, Carta di credito (archiviato)"))
            .assertExists()
        compose.onNode(hasClickAction() and hasContentDescription("Data del saldo, 18 nov 2026"))
            .assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings_balance_no_history_$suffix.png")
    }

    private fun capture(suffix: String, dark: Boolean, fontScale: Float) {
        render(dark, fontScale)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings_balance_check_$suffix.png")
    }

    private fun render(
        dark: Boolean,
        fontScale: Float,
        onAmount: (Long, LocalDate, Money?) -> Unit = { _, _, _ -> },
        onViewMovements: (ActivityRoute) -> Unit = {},
        uiState: BalanceCheckUiState = state,
    ) {
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    BalanceCheckContent(uiState, {}, {}, {}, onAmount, onViewMovements, {})
                }
            }
        }
    }
}
