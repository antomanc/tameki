package dev.antomanc.tameki.feature.activity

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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActivityScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityLight() = captureActivity("activity_light", dark = false, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityDark() = captureActivity("activity_dark", dark = true, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityFont200() = captureActivity("activity_font200", dark = false, fontScale = 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun statementWindowLight() = captureStatementWindow("light", dark = false, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun statementWindowDark() = captureStatementWindow("dark", dark = true, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun statementWindowFont200() = captureStatementWindow("font200", dark = false, fontScale = 2f)

    private fun captureStatementWindow(suffix: String, dark: Boolean, fontScale: Float) {
        val eur = CurrencyCode("EUR")
        val day = LocalDate.of(2026, 11, 18)
        val bank = Account(id = 1, name = "Banca", currency = eur, type = AccountType.BANK)
        val cash = Account(id = 2, name = "Contanti", currency = eur, type = AccountType.CASH)
        val transfer = Transaction(
            id = 3,
            kind = TransactionKind.TRANSFER,
            amount = Money(20_000, eur),
            accountId = cash.id,
            toAccountId = bank.id,
            occurredAt = day.atTime(9, 30),
        )
        captureActivity(
            name = "activity_statement_window_$suffix",
            dark = dark,
            fontScale = fontScale,
            state = sampleActivityState(ActivityFilters(accountId = bank.id, statementDate = day))
                .copy(accounts = listOf(bank, cash), inbox = emptyList()),
            items = listOf(
                ActivityListItem.Header(day, "Oggi", Money.zero(eur)),
                ActivityListItem.Row(
                    transaction = transfer,
                    title = cash.name,
                    categoryKey = "other",
                    meta = "09:30",
                    income = false,
                    accountTransfer = AccountTransfer(cash, bank, incoming = true),
                ),
            ),
        )
    }

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityFiltersLight() = captureActivity(
        name = "activity_filters_light",
        dark = false,
        fontScale = 1f,
        state = sampleActivityState(
            filters = ActivityFilters(
                categoryId = 1L,
                accountId = 1L,
                source = TransactionSource.RECEIPT,
            ),
        ),
    )

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityNoMatchLight() = captureActivity(
        name = "activity_no_match_light",
        dark = false,
        fontScale = 1f,
        state = sampleActivityState(
            filters = ActivityFilters(categoryId = 1L, accountId = 1L),
        ),
        items = emptyList(),
    )

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun duplicateLight() = captureDuplicate("activity_duplicate_light", dark = false, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun duplicateDark() = captureDuplicate("activity_duplicate_dark", dark = true, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun duplicateFont200() = captureDuplicate("activity_duplicate_font200", dark = false, fontScale = 2f)

    /** A narrow phone and a seven-figure amount: the cards stack instead of cutting the figure. */
    @Config(qualifiers = "it-rIT-w320dp-h640dp-xhdpi")
    @Test
    fun duplicateNarrowLongAmountLight() =
        captureDuplicate("activity_duplicate_narrow_light", dark = false, fontScale = 1f, prompt = longAmountPrompt)

    @Config(qualifiers = "it-rIT-w320dp-h640dp-xhdpi")
    @Test
    fun duplicateNarrowLongAmountDark() =
        captureDuplicate("activity_duplicate_narrow_dark", dark = true, fontScale = 1f, prompt = longAmountPrompt)

    @Config(qualifiers = "it-rIT-w320dp-h640dp-xhdpi")
    @Test
    fun duplicateNarrowLongAmountFont200() =
        captureDuplicate("activity_duplicate_narrow_font200", dark = false, fontScale = 2f, prompt = longAmountPrompt)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddEmptyLight() = captureQuickAdd("quickadd_empty_light", sampleQuickAddEmpty(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddEmptyDark() = captureQuickAdd("quickadd_empty_dark", sampleQuickAddEmpty(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddEmptyFont200() = captureQuickAdd("quickadd_empty_font200", sampleQuickAddEmpty(), false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddFilledLight() = captureQuickAdd("quickadd_filled_light", sampleQuickAddFilled(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddFilledDark() = captureQuickAdd("quickadd_filled_dark", sampleQuickAddFilled(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddFilledFont200() = captureQuickAdd("quickadd_filled_font200", sampleQuickAddFilled(), false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddAcceptedSuggestionLight() =
        captureQuickAdd("quickadd_accepted_light", sampleQuickAddAcceptedSuggestion(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddAcceptedSuggestionDark() =
        captureQuickAdd("quickadd_accepted_dark", sampleQuickAddAcceptedSuggestion(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddReceiptLight() = captureQuickAdd("quickadd_receipt_light", sampleQuickAddWithReceipt(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddReceiptDark() = captureQuickAdd("quickadd_receipt_dark", sampleQuickAddWithReceipt(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddReceiptFont200() = captureQuickAdd("quickadd_receipt_font200", sampleQuickAddWithReceipt(), false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddTransferLight() = captureQuickAdd("quickadd_transfer_light", sampleQuickAddTransfer(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddTransferDark() = captureQuickAdd("quickadd_transfer_dark", sampleQuickAddTransfer(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddTransferFont200() = captureQuickAdd("quickadd_transfer_font200", sampleQuickAddTransfer(), false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityTransfersToFixLight() = captureActivity(
        name = "activity_transfers_to_fix_light",
        dark = false,
        fontScale = 1f,
        state = sampleActivityTransfersToFixState(),
    )

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityTransfersToFixDark() = captureActivity(
        name = "activity_transfers_to_fix_dark",
        dark = true,
        fontScale = 1f,
        state = sampleActivityTransfersToFixState(),
    )

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityTransfersToFixFont200() = captureActivity(
        name = "activity_transfers_to_fix_font200",
        dark = false,
        fontScale = 2f,
        state = sampleActivityTransfersToFixState(),
    )

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityFixListLight() = captureActivity(
        name = "activity_fix_list_light",
        dark = false,
        fontScale = 1f,
        state = sampleActivityTransfersToFixState(ActivityFilters(transfersToFix = true)),
        items = sampleActivityTransfersToFixItems(),
    )

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityFixListDark() = captureActivity(
        name = "activity_fix_list_dark",
        dark = true,
        fontScale = 1f,
        state = sampleActivityTransfersToFixState(ActivityFilters(transfersToFix = true)),
        items = sampleActivityTransfersToFixItems(),
    )

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityFixListFont200() = captureActivity(
        name = "activity_fix_list_font200",
        dark = false,
        fontScale = 2f,
        state = sampleActivityTransfersToFixState(ActivityFilters(transfersToFix = true)),
        items = sampleActivityTransfersToFixItems(),
    )

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddTransferArchivedLight() =
        captureQuickAdd("quickadd_transfer_archived_light", sampleQuickAddTransferArchived(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddTransferArchivedDark() =
        captureQuickAdd("quickadd_transfer_archived_dark", sampleQuickAddTransferArchived(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddTransferArchivedFont200() =
        captureQuickAdd("quickadd_transfer_archived_font200", sampleQuickAddTransferArchived(), false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddTransferInvalidLight() =
        captureQuickAdd("quickadd_transfer_invalid_light", sampleQuickAddTransferInvalid(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddTransferInvalidDark() =
        captureQuickAdd("quickadd_transfer_invalid_dark", sampleQuickAddTransferInvalid(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddTransferInvalidFont200() =
        captureQuickAdd("quickadd_transfer_invalid_font200", sampleQuickAddTransferInvalid(), false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddRefundLight() = captureQuickAdd("quickadd_refund_light", sampleQuickAddRefundTooMuch(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddRefundDark() = captureQuickAdd("quickadd_refund_dark", sampleQuickAddRefundTooMuch(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddRefundFont200() = captureQuickAdd("quickadd_refund_font200", sampleQuickAddRefundTooMuch(), false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddNetCostLight() = captureQuickAdd("quickadd_net_cost_light", sampleQuickAddNetCost(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddNetCostDark() = captureQuickAdd("quickadd_net_cost_dark", sampleQuickAddNetCost(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddNetCostFont200() = captureQuickAdd("quickadd_net_cost_font200", sampleQuickAddNetCost(), false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun refundPickerLight() = captureRefundPicker("quickadd_refund_picker_light", dark = false, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun refundPickerDark() = captureRefundPicker("quickadd_refund_picker_dark", dark = true, fontScale = 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun refundPickerFont200() = captureRefundPicker("quickadd_refund_picker_font200", dark = false, fontScale = 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun refundPickerForeignLight() =
        captureRefundPicker("quickadd_refund_picker_foreign_light", false, 1f, sampleForeignRefundCandidates())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun refundPickerForeignDark() =
        captureRefundPicker("quickadd_refund_picker_foreign_dark", true, 1f, sampleForeignRefundCandidates())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun refundPickerForeignFont200() =
        captureRefundPicker("quickadd_refund_picker_foreign_font200", false, 2f, sampleForeignRefundCandidates())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityRefundRowLight() =
        captureActivity("activity_refund_row_light", dark = false, fontScale = 1f, items = sampleActivityRefundItems())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityRefundRowDark() =
        captureActivity("activity_refund_row_dark", dark = true, fontScale = 1f, items = sampleActivityRefundItems())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityRefundRowFont200() =
        captureActivity("activity_refund_row_font200", dark = false, fontScale = 2f, items = sampleActivityRefundItems())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddRefundDanglingLight() =
        captureQuickAdd("quickadd_refund_dangling_light", sampleQuickAddRefundDangling(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddRefundDanglingDark() =
        captureQuickAdd("quickadd_refund_dangling_dark", sampleQuickAddRefundDangling(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddRefundDanglingFont200() =
        captureQuickAdd("quickadd_refund_dangling_font200", sampleQuickAddRefundDangling(), false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddAfterRefundLight() =
        captureQuickAdd("quickadd_after_refund_light", sampleQuickAddAfterRefund(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddAfterRefundDark() =
        captureQuickAdd("quickadd_after_refund_dark", sampleQuickAddAfterRefund(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddAfterRefundFont200() =
        captureQuickAdd("quickadd_after_refund_font200", sampleQuickAddAfterRefund(), false, 2f)

    /** The picker is a dialog window: captured as a screen, with the system font scaled like the duplicate one. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureRefundPicker(
        name: String,
        dark: Boolean,
        fontScale: Float,
        candidates: List<RefundCandidateUi> = sampleRefundCandidates(),
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    RefundPickerDialog(
                        candidates = candidates,
                        currency = CurrencyCode("EUR"),
                        selectedId = 41,
                        onSelect = {},
                        onClear = {},
                        onDismiss = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun captureActivity(
        name: String,
        dark: Boolean,
        fontScale: Float,
        state: ActivityUiState = sampleActivityState(),
        items: List<ActivityListItem> = sampleActivityItems(),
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
                        ActivityScreen(
                            state = state,
                            paging = null,
                            staticItems = items,
                            onQueryChange = {},
                            onOpenFilters = {},
                            onCloseFilters = {},
                            onApplyFilters = {},
                            onAddMovement = {},
                            onDelete = {},
                            onUndo = {},
                            onAcknowledgeNotice = {},
                            onEdit = {},
                            onAcceptInbox = {},
                            onDismissInbox = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private val samplePrompt = DuplicatePrompt(
        inboxItemId = 5,
        matchId = 1,
        captured = DuplicateSide("ESSELUNGA SPA MILANO 123", Money(4_250, CurrencyCode("EUR")), "Oggi · 09:12"),
        recorded = DuplicateSide("Esselunga", Money(4_250, CurrencyCode("EUR")), "Ieri · 19:30"),
    )

    private val chargedPrompt = samplePrompt.copy(
        recorded = samplePrompt.recorded.copy(
            amount = Money(5000, CurrencyCode("USD")),
            chargedAmount = samplePrompt.captured.amount,
        ),
    )

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun duplicateChargeLight() = captureDuplicate("activity_duplicate_charge_light", false, 1f, chargedPrompt)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun duplicateChargeDark() = captureDuplicate("activity_duplicate_charge_dark", true, 1f, chargedPrompt)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun duplicateChargeFont200() = captureDuplicate("activity_duplicate_charge_font200", false, 2f, chargedPrompt)

    private val longAmountPrompt = DuplicatePrompt(
        inboxItemId = 5,
        matchId = 1,
        captured = DuplicateSide("CONCESSIONARIA AUTO SPA", Money(123_456_789, CurrencyCode("EUR")), "Oggi · 09:12"),
        recorded = DuplicateSide("Concessionaria Auto", Money(123_456_789, CurrencyCode("EUR")), "Ieri · 19:30"),
    )

    /** The question is its own window over the journal, so the whole screen is captured. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureDuplicate(
        name: String,
        dark: Boolean,
        fontScale: Float,
        prompt: DuplicatePrompt = samplePrompt,
    ) {
        // A dialog is its own window: it takes its font scale from the configuration, not from
        // the parent's LocalDensity, so the system setting is scaled too.
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        ActivityScreen(
                            state = sampleActivityState().copy(duplicate = prompt),
                            paging = null,
                            staticItems = sampleActivityItems(),
                            onQueryChange = {},
                            onOpenFilters = {},
                            onCloseFilters = {},
                            onApplyFilters = {},
                            onAddMovement = {},
                            onDelete = {},
                            onUndo = {},
                            onAcknowledgeNotice = {},
                            onEdit = {},
                            onAcceptInbox = {},
                            onDismissInbox = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddChargeLight() = captureQuickAdd("quickadd_charge_light", chargeSheet(), false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddChargeDark() = captureQuickAdd("quickadd_charge_dark", chargeSheet(), true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun quickAddChargeFont200() = captureQuickAdd("quickadd_charge_font200", chargeSheet(), false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityChargeLight() = captureActivity("activity_charge_light", false, 1f, items = chargeRows())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityChargeDark() = captureActivity("activity_charge_dark", true, 1f, items = chargeRows())

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test
    fun activityChargeFont200() = captureActivity("activity_charge_font200", false, 2f, items = chargeRows())

    private fun chargeSheet(): QuickAddUiState = sampleQuickAddFilled().copy(
        currency = CurrencyCode("USD"),
        accountId = sampleAccounts().first().id,
        accounts = sampleAccounts(),
        chargedText = "9,30",
    )

    private fun chargeRows(): List<ActivityListItem> {
        return sampleActivityItems().map { item ->
            if (item is ActivityListItem.Header) return@map item.copy(net = Money(-1855, CurrencyCode("EUR")))
            if (item !is ActivityListItem.Row) return@map item
            val actual = item.transaction.id == 10L
            item.copy(
                transaction = item.transaction.copy(
                    amount = Money(1000, CurrencyCode("USD")),
                    chargedAmount = Money(930, CurrencyCode("EUR")).takeIf { actual },
                ),
                converted = Money(925, CurrencyCode("EUR")).takeUnless { actual },
            )
        }
    }

    private fun captureQuickAdd(name: String, state: QuickAddUiState, dark: Boolean, fontScale: Float) {
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        QuickAddContent(
                            state = state,
                            onSelectKind = {},
                            onDigit = {},
                            onDecimal = {},
                            onBackspace = {},
                            onSelectCategory = {},
                            onSelectAccount = {},
                            onSelectToAccount = {},
                            onSetDate = {},
                            onSetNote = {},
                            onToggleNote = {},
                            onScanReceipt = {},
                            onClearReceipt = {},
                            onSave = {},
                            onClose = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        if (state.chargeCurrency != null) {
            compose.onNodeWithText("9,30").performScrollTo().assertIsDisplayed()
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
}
