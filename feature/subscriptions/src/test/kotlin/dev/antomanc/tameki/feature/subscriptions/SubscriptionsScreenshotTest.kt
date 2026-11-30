package dev.antomanc.tameki.feature.subscriptions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.exchange.FakeExchangeRates
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Recurring tab in Italian, in light, dark and at 200% font scale: the list, one detail, the
 * add/edit form, the review step and its summary. The data is shaped like a real November
 * (Netflix, DAZN, a two-monthly Enel bill) so the layouts are judged on plausible lengths.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SubscriptionsScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun light() = captureAll(prefix = "subs_light", dark = false, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun dark() = captureAll(prefix = "subs_dark", dark = true, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun fontScale200() = captureAll(prefix = "subs_font200", dark = false, fontScale = 2f)

    @Test
    fun resumingTheSameRecurringDestinationChecksForAScanAgain() {
        val scans = FakeSuggestionScans()
        val viewModel = SubscriptionsViewModel(
            FakeRecurringRepository(), FakeSettingsRepository(), FakeExchangeRates(),
            FakeSuggestionRepository(), scans,
            Clock.fixed(Instant.parse("2026-11-18T12:00:00Z"), ZoneOffset.UTC),
            FakeAccountRepository(),
        )
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        compose.setContent {
            TamekiTheme(dynamicColor = false, motionEnabled = false) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    SubscriptionsRoute(
                        onOpenSubscription = {},
                        onAddRecurring = {},
                        onReviewSubscriptions = {},
                        viewModel = viewModel,
                        catalog = sampleCatalog,
                    )
                }
            }
        }

        compose.runOnIdle {
            assertThat(scans.opened).isEqualTo(0)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            assertThat(scans.opened).isEqualTo(1)
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            assertThat(scans.opened).isEqualTo(2)
        }
    }

    private fun captureAll(prefix: String, dark: Boolean, fontScale: Float) {
        val screens = listOf<Pair<String, @Composable () -> Unit>>(
            "list" to { SubscriptionsScreenSample() },
            "list_suggestions" to {
                val sample = sampleSubscriptionsStateWithSuggestions()
                val first = sample.suggestions.first().copy(accountName = "Carta")
                val second = first.copy(key = "palestra fitlab|2|3900|EUR", accountName = "Conto")
                SubscriptionsScreenSample(sample.copy(suggestions = listOf(first, second) + sample.suggestions.drop(1)))
            },
            "list_status" to { SubscriptionsScreenSample(sampleSubscriptionsStatePaused()) },
            "list_partial" to {
                SubscriptionsScreenSample(
                    sampleSubscriptionsState().copy(
                        unconverted = listOf(dev.antomanc.tameki.core.model.Money(1_000, dev.antomanc.tameki.core.model.CurrencyCode("USD"))),
                    ),
                )
            },
            "list_ending" to {
                val base = sampleSubscriptionsState()
                val dazn = base.rows.first { it.name == "DAZN" }
                SubscriptionsScreenSample(
                    base.copy(
                        rows = base.rows.map {
                            if (it.id == dazn.id) it.copy(endsOn = it.nextDate, flags = emptySet()) else it
                        },
                    ),
                )
            },
            "detail" to { DetailSample() },
            "detail_ending" to { DetailSample(sampleEndingDetailState()) },
            "cancel_sheet" to { CancelSheetSample(sampleCancelSheet(finalChargeDue = false)) },
            "cancel_sheet_final" to { CancelSheetSample(sampleCancelSheet(finalChargeDue = true)) },
            "cancel_sheet_refund_floor" to {
                val sample = sampleCancelSheet()
                CancelSheetSample(sample.copy(canConfirm = false, refundedMinimum = dev.antomanc.tameki.core.model.Money(8000, sample.currency)))
            },
            "edit" to { EditSample() },
            "edit_suggestion_unavailable" to {
                EditSample(RecurringEditUiState(phase = EditPhase.SuggestionUnavailable))
            },
            "review" to { ReviewSample() },
            "review_summary" to { ReviewSummarySample() },
        )
        val current = mutableIntStateOf(0)
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        screens[current.intValue].second()
                    }
                }
            }
        }
        screens.forEachIndexed { index, (name, _) ->
            compose.runOnIdle { current.intValue = index }
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("build/outputs/roborazzi/${prefix}_$name.png")
        }
    }

    @Composable
    private fun SubscriptionsScreenSample(
        state: SubscriptionsUiState = sampleSubscriptionsState(),
    ) {
        SubscriptionsScreen(
            state = state,
            catalog = sampleCatalog,
            onTogglePeriod = {},
            onSelectDay = {},
            onTypeFilter = {},
            onStatusFilter = {},
            onClearFilters = {},
            onOpenSubscription = {},
            onAddRecurring = {},
            onReview = {},
        )
    }

    /** The sheet's content as it sits at the bottom of the screen, without a dialog window. */
    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Composable
    private fun CancelSheetSample(state: CancelSheetUi) {
        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
            androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                androidx.compose.foundation.layout.Column {
                    androidx.compose.material3.BottomSheetDefaults.DragHandle(
                        modifier = Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally),
                    )
                    CancelConfirmContent(
                        state = state,
                        onFinalChargeDue = {},
                        onFinalChargeOn = {},
                        onFinalChargeAmount = {},
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }
    }

    @Composable
    private fun DetailSample(state: RecurringDetailUiState = sampleDetailState()) {
        RecurringDetailScreen(
            state = state,
            catalog = sampleCatalog,
            onBack = {},
            onEdit = {},
            onRate = {},
            onPause = {},
            onResume = {},
            onCancel = {},
            onDelete = {},
        )
    }

    @Composable
    private fun EditSample(state: RecurringEditUiState = sampleEditState()) {
        RecurringEditScreen(
            state = state,
            onBack = {},
            onName = {},
            onSelectBrand = {},
            onType = {},
            onAmount = {},
            onCycleEvery = {},
            onCycleUnit = {},
            onStartDate = {},
            onNextDate = {},
            onTrialEnd = {},
            onAccount = {},
            onCategory = {},
            onReminderDays = {},
            onAutoLog = {},
            onAnnualAlternative = {},
            onSharedWith = {},
            onCancelUrl = {},
            onNote = {},
            onSave = {},
        )
    }

    @Composable
    private fun ReviewSample() {
        SubscriptionsReviewScreen(
            state = sampleReviewState(),
            catalog = sampleCatalog,
            onBack = {},
            onChoose = { _, _ -> },
            onDone = {},
        )
    }

    @Composable
    private fun ReviewSummarySample() {
        SubscriptionsReviewScreen(
            state = sampleReviewSummary(),
            catalog = sampleCatalog,
            onBack = {},
            onChoose = { _, _ -> },
            onDone = {},
        )
    }
}
