package dev.antomanc.tameki.feature.activity

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import dev.antomanc.tameki.core.model.refund.NetCost
import dev.antomanc.tameki.core.model.refund.RefundProblem
import dev.antomanc.tameki.core.ui.R as UiR
import dev.antomanc.tameki.core.ui.format.rememberMoneyFormatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.antomanc.tameki.core.ui.seed.displayName
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.entity.TransferProblem
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.CategoryKind
import dev.antomanc.tameki.core.ui.components.AmountText
import dev.antomanc.tameki.core.ui.components.CategoryChip
import dev.antomanc.tameki.core.ui.components.FadingScrollRow
import dev.antomanc.tameki.core.ui.components.Numpad
import dev.antomanc.tameki.core.ui.components.ReceiptThumbnail
import dev.antomanc.tameki.core.ui.components.SegmentedKind
import dev.antomanc.tameki.core.ui.components.SelectableChip
import dev.antomanc.tameki.core.ui.components.TransactionKind
import dev.antomanc.tameki.core.ui.components.imeAwareBottomPadding
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import dev.antomanc.tameki.core.ui.theme.TamekiType
import dev.antomanc.tameki.core.ui.theme.spacing
import dev.antomanc.tameki.core.ui.theme.tamekiColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(
    state: QuickAddUiState,
    onDismiss: () -> Unit,
    onSelectKind: (TransactionKind) -> Unit,
    onDigit: (Char) -> Unit,
    onDecimal: () -> Unit,
    onBackspace: () -> Unit,
    onSelectCategory: (Long) -> Unit,
    onClearAmount: (() -> Unit)? = null,
    onSelectAccount: (Long) -> Unit,
    onSelectToAccount: (Long) -> Unit,
    onSetDate: (LocalDate) -> Unit,
    onSetNote: (String?) -> Unit,
    onToggleNote: (Boolean) -> Unit,
    onScanReceipt: () -> Unit,
    onClearReceipt: () -> Unit,
    onSave: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onAlreadyRecorded: () -> Unit = {},
    onRecordAnyway: () -> Unit = {},
    onCloseDuplicate: () -> Unit = {},
    onOpenRefundPicker: () -> Unit = {},
    onSetChargedText: (String) -> Unit = {},
    onSelectRefund: (Long) -> Unit = {},
    onClearRefund: () -> Unit = {},
    onCloseRefundPicker: () -> Unit = {},
) {
    state.refundCandidates?.let { candidates ->
        RefundPickerDialog(
            candidates = candidates,
            currency = state.currency,
            selectedId = state.refundTarget?.expense?.id,
            canUnlink = state.refundTarget != null || state.danglingRefundOf != null,
            onSelect = onSelectRefund,
            onClear = onClearRefund,
            onDismiss = onCloseRefundPicker,
        )
    }
    state.duplicate?.let { prompt ->
        DuplicateDialog(
            prompt = prompt,
            onAlreadyRecorded = onAlreadyRecorded,
            onRecordAnyway = onRecordAnyway,
            onDismiss = onCloseDuplicate,
        )
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    // The sheet stays composed while it slides away after Save or Delete: the view model hides it
    // at once, and the sheet animates out instead of vanishing mid-frame.
    var composed by remember { mutableStateOf(false) }
    if (state.visible) composed = true
    LaunchedEffect(state.visible) {
        if (!state.visible && composed) {
            sheetState.hide()
            composed = false
        }
    }
    if (!composed) return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        // Pull-to-dismiss is enabled again: a deliberate drag closes the sheet, while taps on
        // the numpad and horizontal drags on the chip rows never start it. Close stays visible
        // as the non-gesture way out.
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        QuickAddContent(
            state = state,
            // The charge and note editors need room above the keyboard.
            modifier = Modifier.imeAwareBottomPadding(),
            onSelectKind = onSelectKind,
            onDigit = onDigit,
            onDecimal = onDecimal,
            onBackspace = onBackspace,
            onClearAmount = onClearAmount,
            onSelectCategory = onSelectCategory,
            onSelectAccount = onSelectAccount,
            onSelectToAccount = onSelectToAccount,
            onSetDate = onSetDate,
            onSetNote = onSetNote,
            onToggleNote = onToggleNote,
            onScanReceipt = onScanReceipt,
            onClearReceipt = onClearReceipt,
            onSave = onSave,
            onClose = onDismiss,
            onDelete = onDelete,
            onOpenRefundPicker = onOpenRefundPicker,
            onSetChargedText = onSetChargedText,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun QuickAddContent(
    state: QuickAddUiState,
    onSelectKind: (TransactionKind) -> Unit,
    onDigit: (Char) -> Unit,
    onDecimal: () -> Unit,
    onBackspace: () -> Unit,
    onClearAmount: (() -> Unit)? = null,
    onSelectCategory: (Long) -> Unit,
    onSelectAccount: (Long) -> Unit,
    onSelectToAccount: (Long) -> Unit,
    onSetDate: (LocalDate) -> Unit,
    onSetNote: (String?) -> Unit,
    onToggleNote: (Boolean) -> Unit,
    onScanReceipt: () -> Unit,
    onClearReceipt: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onDelete: (() -> Unit)? = null,
    onOpenRefundPicker: () -> Unit = {},
    onSetChargedText: (String) -> Unit = {},
) {
    val spacing = MaterialTheme.spacing
    val haptics = LocalHapticFeedback.current
    var accountMenu by remember { mutableStateOf(false) }
    var toAccountMenu by remember { mutableStateOf(false) }
    var dateMenu by remember { mutableStateOf(false) }
    var pickingDate by remember { mutableStateOf(false) }
    // The note editor's draft lives above Save as well: typing a note and tapping the primary
    // button must not silently drop it because the small "Save" inside the editor was skipped.
    var noteDraft by remember(state.note) { mutableStateOf(state.note.orEmpty()) }
    val today = state.today ?: state.date

    // Save is pinned: on a short screen or at 200% text the chips and the numpad scroll, while
    // the one primary action never leaves the sheet.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = spacing.group),
    ) {
        // Dismissal has a visible target as well as the drag: Close sits above the scroll, where
        // no amount of content can carry it away.
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.gutter),
        ) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 48.dp)) {
                AmountText(
                    amount = state.money(),
                    style = TamekiType.hero,
                    color = MaterialTheme.colorScheme.onSurface,
                    dimMinorUnits = true,
                    // After the decimal key the amount is still 12,00 in minor units; show "12,"
                    // so the tap is visible before a cent digit arrives.
                    trailingDecimalSeparator = state.amount.hasDecimal && state.amount.fraction.isEmpty(),
                    // Each key press is announced, so TalkBack users hear the amount they built.
                    modifier = Modifier
                        .align(Alignment.Center)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.activity_close),
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.gutter),
        ) {
            Spacer(Modifier.height(spacing.between))
            SegmentedKind(selected = state.kind, onSelect = onSelectKind)
            if (state.splitCount > 0) {
                Spacer(Modifier.height(6.dp))
                // The sheet cannot edit a split, so it says the breakdown exists before an amount
                // change rescales it. Silence here made a rescaled split look like an invented one.
                Text(
                    text = pluralStringResource(
                        R.plurals.activity_split_note,
                        state.splitCount,
                        state.splitCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            state.netCost?.let { net ->
                Spacer(Modifier.height(6.dp))
                NetCostLine(net)
            }
            Spacer(Modifier.height(spacing.between))
            // A transfer has no category: the chip row folds away instead of popping out.
            AnimatedVisibility(
                visible = state.kind != TransactionKind.TRANSFER,
                enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            ) {
                Column {
                    FadingScrollRow(modifier = Modifier.fillMaxWidth()) {
                        state.categories.forEach { cat ->
                            CategoryChip(
                                name = cat.displayName(),
                                categoryKey = cat.icon,
                                selected = cat.id == state.selectedCategoryId,
                                // The marker is the recommendation, not the selection: it survives the
                                // tap that accepts it, and the ViewModel drops it when the user picks
                                // a different chip, so two chips never compete as "suggested".
                                suggested = cat.id == state.suggestedCategoryId,
                                suggestionSecondary = state.selectedCategoryId != null &&
                                    cat.id != state.selectedCategoryId,
                                onClick = { onSelectCategory(cat.id) },
                            )
                        }
                    }
                    Spacer(Modifier.height(spacing.tight))
                }
            }
            // One clean horizontal bar for secondary metadata: Account, Date, Note, Receipt.
            // Each dropdown is anchored inside its own Box so it opens directly under its chip.
            FadingScrollRow(modifier = Modifier.fillMaxWidth()) {
                val selectedAccount = state.accounts.firstOrNull { it.id == state.accountId }
                // An edit may point at an archived account the pickers no longer offer: the chip
                // still names it, and the amber line below says why Save waits.
                val accountName = (selectedAccount ?: state.allAccounts.firstOrNull { it.id == state.accountId })
                    ?.displayName()
                    ?: stringResource(R.string.activity_chip_account)
                if (state.kind == TransactionKind.TRANSFER) {
                    val toName = (
                        state.accounts.firstOrNull { it.id == state.toAccountId }
                            ?: state.allAccounts.firstOrNull { it.id == state.toAccountId }
                        )?.displayName()
                        ?: stringResource(R.string.activity_chip_to_account)
                    TransferAccountsControl(
                        fromName = accountName,
                        toName = toName,
                        fromExpanded = accountMenu,
                        toExpanded = toAccountMenu,
                        accounts = state.accounts,
                        fromAccountId = state.accountId,
                        onFromClick = { accountMenu = true },
                        onFromDismiss = { accountMenu = false },
                        onSelectFrom = {
                            accountMenu = false
                            onSelectAccount(it)
                        },
                        onToClick = { toAccountMenu = true },
                        onToDismiss = { toAccountMenu = false },
                        onSelectTo = {
                            toAccountMenu = false
                            onSelectToAccount(it)
                        },
                    )
                } else {
                    Box {
                        AssistChip(
                            onClick = { accountMenu = true },
                            leadingIcon = {
                                Icon(
                                    imageVector = accountTypeIcon(selectedAccount?.type),
                                    contentDescription = null,
                                    modifier = Modifier.size(AssistChipDefaults.IconSize),
                                )
                            },
                            label = { Text(accountName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                        DropdownMenu(expanded = accountMenu, onDismissRequest = { accountMenu = false }) {
                            state.accounts.forEach { account ->
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = accountTypeIcon(account.type),
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    text = { Text(account.displayName()) },
                                    onClick = {
                                        accountMenu = false
                                        onSelectAccount(account.id)
                                    },
                                )
                            }
                        }
                    }
                }

                // Right after the account: a refund is mostly «which purchase is this money for».
                if (state.kind == TransactionKind.INCOME) {
                    RefundChip(
                        target = state.refundTarget,
                        dangling = state.danglingRefundOf != null,
                        onClick = onOpenRefundPicker,
                    )
                }
                // Single smart date chip: shows Today / Yesterday / formatted date; opens quick menu.
                val dateLabel = when {
                    today != null && state.date == today -> stringResource(R.string.activity_chip_today)
                    today != null && state.date == today.minusDays(1) -> stringResource(R.string.activity_chip_yesterday)
                    state.date != null -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(state.date)
                    else -> stringResource(R.string.activity_chip_date)
                }
                Box {
                    AssistChip(
                        onClick = {
                            if (today != null) dateMenu = true else pickingDate = true
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.CalendarToday,
                                contentDescription = null,
                                modifier = Modifier.size(AssistChipDefaults.IconSize),
                            )
                        },
                        label = { Text(dateLabel, maxLines = 1) },
                    )
                    if (today != null) {
                        DropdownMenu(expanded = dateMenu, onDismissRequest = { dateMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.activity_chip_today)) },
                                onClick = {
                                    dateMenu = false
                                    onSetDate(today)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.activity_chip_yesterday)) },
                                onClick = {
                                    dateMenu = false
                                    onSetDate(today.minusDays(1))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.activity_date_other)) },
                                onClick = {
                                    dateMenu = false
                                    pickingDate = true
                                },
                            )
                        }
                    }
                }

                val hasNote = !state.note.isNullOrBlank()
                AssistChip(
                    onClick = { onToggleNote(!state.showNoteEditor) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.EditNote,
                            contentDescription = null,
                            modifier = Modifier.size(AssistChipDefaults.IconSize),
                        )
                    },
                    colors = if (hasNote || state.showNoteEditor) {
                        AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            leadingIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    } else {
                        AssistChipDefaults.assistChipColors()
                    },
                    label = {
                        Text(
                            text = state.note?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.activity_chip_note),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
                ReceiptChip(
                    receiptPath = state.receiptPath,
                    onScan = onScanReceipt,
                    onClear = onClearReceipt,
                )
            }
            state.chargeCurrency?.let { currency ->
                OutlinedTextField(
                    value = state.shownChargedText,
                    onValueChange = onSetChargedText,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.activity_charged_amount, currency.value)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = state.invalidCharge,
                    supportingText = if (state.invalidCharge) {
                        { Text(stringResource(R.string.activity_charged_invalid)) }
                    } else {
                        null
                    },
                )
            }
            // Save waits while a refund would give back more than its expense; this says why.
            state.refundProblem?.let { problem ->
                ProblemLine(text = refundProblemText(problem))
            }
            // Save stays disabled while a transfer cannot credit its destination; this line is
            // the reason, right under the accounts it is about.
            state.visibleTransferProblem?.let { problem ->
                TransferProblemLine(problem = problem)
            }
            AnimatedVisibility(
                visible = state.readingReceipt,
                enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            ) {
                Column(Modifier.padding(top = spacing.tight)) {
                    LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = stringResource(R.string.activity_receipt_reading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            if (state.receiptEngineLabel != null) {
                Text(
                    text = stringResource(R.string.activity_receipt_engine, state.receiptEngineLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
            }
            AnimatedVisibility(
                visible = state.showNoteEditor,
                enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            ) {
              Column {
                Spacer(Modifier.height(spacing.tight))
                // No second Save here: the primary button below commits this draft first, so the
                // note is never lost by typing it and tapping the obvious action.
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.activity_chip_note)) },
                    singleLine = true,
                )
              }
            }
            Spacer(Modifier.height(spacing.between))
            Numpad(onDigit = onDigit, onDecimal = onDecimal, onBackspace = onBackspace, onClear = onClearAmount)
        }
        Spacer(Modifier.height(spacing.between))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.gutter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.tight),
        ) {
            // Deleting is regular ink, not error red: DESIGN reserves red for an over-budget amount.
            // The swipe row's "Delete" uses the same neutral onSurfaceVariant.
            if (state.editingId != null && onDelete != null) {
                TextButton(onClick = onDelete, modifier = Modifier.heightIn(min = 56.dp)) {
                    Text(
                        text = stringResource(R.string.activity_delete),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(
                onClick = {
                    // Commit an open note editor first: state update is synchronous, so save()
                    // already sees the note the user typed.
                    if (state.showNoteEditor) onSetNote(noteDraft)
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onSave()
                },
                enabled = state.canSave,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
            ) {
                // While the write is in flight the label stays (state never replaces a label);
                // a small indicator beside it says the tap was taken.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AnimatedVisibility(visible = state.phase == SheetPhase.Saving) {
                        LoadingIndicator(modifier = Modifier.padding(end = 8.dp).size(24.dp))
                    }
                    Text(stringResource(R.string.activity_save))
                }
            }
        }
    }

    if (pickingDate) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = (state.date ?: today)?.toEpochDay()?.let { it * MILLIS_PER_DAY },
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            onSetDate(LocalDate.ofEpochDay(millis / MILLIS_PER_DAY))
                        }
                        pickingDate = false
                    },
                ) {
                    Text(stringResource(R.string.activity_date_set))
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingDate = false }) {
                    Text(stringResource(R.string.activity_date_cancel))
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

private const val MILLIS_PER_DAY = 86_400_000L

/**
 * «Refund of…» until linked, then «Refund · Zalando»: the chip names what it points at. A link
 * whose expense was deleted reads «Refund of a deleted expense» and stays until changed.
 */
@Composable
private fun RefundChip(target: RefundTarget?, dangling: Boolean, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        leadingIcon = {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.Undo,
                contentDescription = null,
                modifier = Modifier.size(AssistChipDefaults.IconSize),
            )
        },
        colors = if (target != null || dangling) {
            AssistChipDefaults.assistChipColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                leadingIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        } else {
            AssistChipDefaults.assistChipColors()
        },
        label = {
            Text(
                text = when {
                    target != null -> stringResource(R.string.activity_refund_chip_linked, target.title)
                    dangling -> stringResource(R.string.activity_refund_chip_dangling)
                    else -> stringResource(R.string.activity_refund_chip)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = Modifier.testTag("quick_add_refund_chip"),
    )
}

/** «€80 · refunded €30 · net cost €50» under the kind switch of a refunded expense. */
@Composable
private fun NetCostLine(net: NetCost) {
    val formatter = rememberMoneyFormatter()
    Text(
        text = stringResource(
            R.string.activity_refund_net_cost,
            formatter.format(net.expense, omitZeroFraction = true),
            formatter.format(net.refunded, omitZeroFraction = true),
            formatter.format(net.net, omitZeroFraction = true),
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag("quick_add_net_cost"),
    )
}

/** The amber reason line, shared by refund problems. */
@Composable
private fun ProblemLine(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = MaterialTheme.spacing.tight)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.tamekiColors.amber,
            modifier = Modifier.padding(top = 1.dp).size(18.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun refundProblemText(problem: RefundProblem): String {
    val formatter = rememberMoneyFormatter()
    return when (problem) {
        is RefundProblem.ExceedsExpense -> stringResource(
            R.string.activity_refund_problem_exceeds,
            formatter.format(problem.refundable, omitZeroFraction = true),
        )
        is RefundProblem.CurrencyMismatch -> stringResource(
            R.string.activity_refund_problem_currency,
            problem.expenseCurrency.value,
        )
        RefundProblem.BeforeExpense -> stringResource(R.string.activity_refund_problem_before)
        RefundProblem.NotAnExpense -> stringResource(R.string.activity_refund_problem_missing)
        is RefundProblem.BelowRefunds -> stringResource(
            R.string.activity_refund_problem_below,
            formatter.format(problem.refunded, omitZeroFraction = true),
        )
        is RefundProblem.HasRefunds -> stringResource(
            R.string.activity_refund_problem_has,
            formatter.format(problem.refunded, omitZeroFraction = true),
        )
        is RefundProblem.AfterRefunds -> stringResource(
            R.string.activity_refund_problem_after,
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(problem.firstRefund),
        )
    }
}

/**
 * «Refund of…»: recent expenses in the refund's currency, the same merchant first. A row names
 * what is left to refund when other refunds are linked already. «Not a refund» unlinks.
 */
@Composable
internal fun RefundPickerDialog(
    candidates: List<RefundCandidateUi>,
    currency: CurrencyCode,
    selectedId: Long?,
    canUnlink: Boolean = selectedId != null,
    onSelect: (Long) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val formatter = rememberMoneyFormatter()
    val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.activity_refund_chip)) },
        text = {
            if (candidates.isEmpty()) {
                Text(
                    text = stringResource(R.string.activity_refund_picker_empty, currency.value),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(candidates, key = { it.id }) { c ->
                        val partial = c.refundable != c.amount
                        // The row carries the selection, so TalkBack reads «selected» on the row
                        // it focuses; the check is only its picture.
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = MaterialTheme.spacing.touchTarget)
                                .selectable(
                                    selected = c.id == selectedId,
                                    role = Role.RadioButton,
                                    onClick = { onSelect(c.id) },
                                )
                                .padding(vertical = 8.dp)
                                .testTag("refund_candidate_${c.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = c.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = listOfNotNull(
                                        dates.format(c.date),
                                        c.charged?.let { stringResource(UiR.string.ui_amount_charged, formatter.format(it)) },
                                        if (partial) {
                                            stringResource(
                                                R.string.activity_refund_left,
                                                formatter.format(c.refundable, omitZeroFraction = true),
                                            )
                                        } else {
                                            null
                                        },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(MaterialTheme.spacing.tight))
                            Text(
                                text = formatter.format(c.amount, omitZeroFraction = true),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (c.id == selectedId) FontWeight.SemiBold else null,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (c.id == selectedId) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 8.dp).size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (canUnlink) {
                TextButton(onClick = onClear) { Text(stringResource(R.string.activity_refund_unlink)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.activity_date_cancel)) }
        },
    )
}

/**
 * One chip, no menu: launch the document scanner, or show a thumbnail + clear once attached.
 * Label stays "Receipt" / "Scontrino" either way (state never replaces the label).
 *
 * The attached state is a plain 48 dp pill with its own 48 dp clear button. The old nested
 * IconButton was 24 dp and failed the touch-target rule even though the label looked right.
 */
private fun accountTypeIcon(type: AccountType?) = when (type) {
    AccountType.CASH -> Icons.Outlined.AccountBalanceWallet
    AccountType.CARD -> Icons.Outlined.CreditCard
    AccountType.BANK -> Icons.Outlined.AccountBalance
    AccountType.SAVINGS -> Icons.Outlined.Savings
    AccountType.OTHER, null -> Icons.Outlined.AccountBalanceWallet
}

@Composable
private fun ReceiptChip(
    receiptPath: String?,
    onScan: () -> Unit,
    onClear: () -> Unit,
) {
    val label = stringResource(R.string.activity_chip_receipt)
    if (receiptPath == null) {
        AssistChip(
            onClick = onScan,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.DocumentScanner,
                    contentDescription = null,
                    modifier = Modifier.size(AssistChipDefaults.IconSize),
                )
            },
            label = { Text(label) },
        )
        return
    }
    val path = receiptPath
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ReceiptThumbnail(
                path = path,
                modifier = Modifier
                    .size(24.dp)
                    .clip(MaterialTheme.shapes.extraSmall),
            )
            Text(text = label, style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = onClear) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.activity_receipt_remove),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * One fact about why a transfer cannot be saved, in amber: attention, never error red. Shared by
 * the sheet (under the accounts) and the journal's fix list (under the row).
 */
@Composable
internal fun TransferProblemLine(problem: TransferProblem, modifier: Modifier = Modifier) {
    val text = transferProblemText(problem)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = MaterialTheme.spacing.tight)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        // Top: at 200% the reason wraps, and the icon belongs to its first line.
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.tamekiColors.amber,
            modifier = Modifier.padding(top = 1.dp).size(18.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Localized copy for a [TransferProblem]; shared by the sheet and the journal's fix list. */
@Composable
internal fun transferProblemText(problem: TransferProblem): String = when (problem) {
    TransferProblem.NoDestination -> stringResource(R.string.activity_transfer_no_destination)
    TransferProblem.ArchivedDestination -> stringResource(R.string.activity_transfer_archived_destination)
    TransferProblem.NoSource -> stringResource(R.string.activity_transfer_no_source)
    TransferProblem.SameAccount -> stringResource(R.string.activity_transfer_same_account)
    is TransferProblem.AccountCurrenciesDiffer -> stringResource(
        R.string.activity_transfer_currencies_differ,
        problem.from.value,
        problem.to.value,
    )
    is TransferProblem.AmountCurrencyDiffers -> stringResource(
        R.string.activity_transfer_amount_currency,
        problem.amount.value,
        problem.accounts.value,
    )
}

/**
 * The direction of a transfer as one control: "Carta → Conto". Two tap targets, one pill: the
 * arrow says what the two names mean, so they never read as two unrelated account chips.
 */
@Composable
private fun TransferAccountsControl(
    fromName: String,
    toName: String,
    fromExpanded: Boolean,
    toExpanded: Boolean,
    accounts: List<Account>,
    fromAccountId: Long?,
    onFromClick: () -> Unit,
    onFromDismiss: () -> Unit,
    onSelectFrom: (Long) -> Unit,
    onToClick: () -> Unit,
    onToDismiss: () -> Unit,
    onSelectTo: (Long) -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                TextButton(
                    onClick = onFromClick,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(text = fromName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = fromExpanded, onDismissRequest = onFromDismiss) {
                    accounts.forEach { account ->
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = accountTypeIcon(account.type),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            text = { Text(account.displayName()) },
                            onClick = { onSelectFrom(account.id) },
                        )
                    }
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = stringResource(R.string.activity_chip_to_account),
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Box {
                TextButton(
                    onClick = onToClick,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(text = toName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = toExpanded, onDismissRequest = onToDismiss) {
                    accounts.filter { it.id != fromAccountId }.forEach { account ->
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = accountTypeIcon(account.type),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            text = { Text(account.displayName()) },
                            onClick = { onSelectTo(account.id) },
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "Quick-add empty", showBackground = true, backgroundColor = 0xFFF2F0EA, widthDp = 411)
@Composable
internal fun QuickAddEmptyPreview() {
    TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
        QuickAddContent(
            state = sampleQuickAddEmpty(),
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

@Preview(name = "Quick-add filled", showBackground = true, backgroundColor = 0xFFF2F0EA, widthDp = 411)
@Composable
internal fun QuickAddFilledPreview() {
    TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
        QuickAddContent(
            state = sampleQuickAddFilled(),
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

@Preview(name = "Quick-add accepted suggestion", showBackground = true, backgroundColor = 0xFFF2F0EA, widthDp = 411)
@Composable
internal fun QuickAddAcceptedSuggestionPreview() {
    TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
        QuickAddContent(
            state = sampleQuickAddAcceptedSuggestion(),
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

@Preview(name = "Quick-add with receipt", showBackground = true, backgroundColor = 0xFFF2F0EA, widthDp = 411)
@Composable
internal fun QuickAddWithReceiptPreview() {
    TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
        QuickAddContent(
            state = sampleQuickAddWithReceipt(),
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

@Preview(name = "Quick-add transfer", showBackground = true, backgroundColor = 0xFFF2F0EA, widthDp = 411)
@Composable
internal fun QuickAddTransferPreview() {
    TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
        QuickAddContent(
            state = sampleQuickAddTransfer(),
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

internal fun sampleAccounts(): List<Account> {
    val eur = CurrencyCode("EUR")
    return listOf(
        Account(1, "Carta", eur, AccountType.CARD),
        Account(2, "Contanti", eur, AccountType.CASH),
        Account(3, "Conto", eur, AccountType.BANK),
    )
}

internal fun sampleCategories(): List<Category> = listOf(
    Category(1, "Alimentari", CategoryKind.EXPENSE, "groceries", 0xFF4CAF50),
    Category(2, "Caffè", CategoryKind.EXPENSE, "coffee", 0xFF795548),
    Category(3, "Trasporti", CategoryKind.EXPENSE, "transport", 0xFF2196F3),
    Category(4, "Ristorante", CategoryKind.EXPENSE, "restaurant", 0xFFE91E63),
)

internal fun sampleQuickAddEmpty(): QuickAddUiState {
    val day = LocalDate.of(2026, 11, 18)
    return QuickAddUiState(
        phase = SheetPhase.Editing,
        accounts = sampleAccounts(),
        accountId = 1,
        categories = sampleCategories(),
        date = day,
        today = day,
        currency = CurrencyCode("EUR"),
    )
}

internal fun sampleQuickAddFilled(): QuickAddUiState = sampleQuickAddEmpty().copy(
    amount = AmountDraft.fromMoney(Money(1250, CurrencyCode("EUR"))),
    selectedCategoryId = 2,
    // A ranker hint on a different chip: the screenshots must show selected and suggested apart.
    suggestedCategoryId = 1,
    merchant = "Bar Centrale",
    note = "Cappuccino",
)

/**
 * The usual first tap of a real flow: the ranker preselected a category and the user kept it.
 * The chip must still read as suggested, not lose the marker the moment it becomes selected.
 */
internal fun sampleQuickAddAcceptedSuggestion(): QuickAddUiState = sampleQuickAddFilled().copy(
    selectedCategoryId = 1,
    suggestedCategoryId = 1,
    merchant = "Esselunga",
)

internal fun sampleQuickAddWithReceipt(): QuickAddUiState = sampleQuickAddFilled().copy(
    receiptPath = "/nonexistent/receipt.jpg",
    receiptId = 1L,
    receiptEngineLabel = "Gemini Nano",
)

private fun sampleRefundedExpense() = dev.antomanc.tameki.core.model.entity.Transaction(
    id = 41,
    kind = dev.antomanc.tameki.core.model.entity.TransactionKind.EXPENSE,
    amount = Money(8000, CurrencyCode("EUR")),
    accountId = 1,
    merchant = "Zalando",
    occurredAt = java.time.LocalDateTime.of(2026, 10, 5, 12, 0),
)

/** An income linked to «Zalando» for more than is left on it: the chip names it, Save waits. */
internal fun sampleQuickAddRefundTooMuch(): QuickAddUiState = sampleQuickAddEmpty().copy(
    kind = TransactionKind.INCOME,
    amount = AmountDraft.fromMoney(Money(6000, CurrencyCode("EUR"))),
    merchant = "Zalando",
    refundTarget = RefundTarget(sampleRefundedExpense(), "Zalando", othersLinked = Money(5000, CurrencyCode("EUR"))),
)

/** Editing the refunded expense: «€80 · refunded €30 · net cost €50». */
internal fun sampleQuickAddNetCost(): QuickAddUiState = sampleQuickAddEmpty().copy(
    mode = QuickAddMode.Edit(41),
    amount = AmountDraft.fromMoney(Money(8000, CurrencyCode("EUR"))),
    merchant = "Zalando",
    selectedCategoryId = 2,
    linkedRefunds = Money(3000, CurrencyCode("EUR")),
)

/** A refund whose expense was deleted: the link stays, the chip says so. */
internal fun sampleQuickAddRefundDangling(): QuickAddUiState = sampleQuickAddEmpty().copy(
    mode = QuickAddMode.Edit(50),
    kind = TransactionKind.INCOME,
    amount = AmountDraft.fromMoney(Money(3000, CurrencyCode("EUR"))),
    merchant = "Zalando",
    danglingRefundOf = 41,
)

/** A refunded expense moved after its first refund: the amber line names that refund's day. */
internal fun sampleQuickAddAfterRefund(): QuickAddUiState = sampleQuickAddNetCost().copy(
    date = LocalDate.of(2026, 11, 18),
    firstRefundOn = LocalDate.of(2026, 11, 12),
)

internal fun sampleRefundCandidates(): List<RefundCandidateUi> = listOf(
    RefundCandidateUi(41, "Zalando", LocalDate.of(2026, 10, 5), Money(8000, CurrencyCode("EUR")), Money(5000, CurrencyCode("EUR"))),
    RefundCandidateUi(40, "Esselunga", LocalDate.of(2026, 11, 16), Money(4320, CurrencyCode("EUR")), Money(4320, CurrencyCode("EUR"))),
    RefundCandidateUi(39, "Amazon", LocalDate.of(2026, 11, 2), Money(2999, CurrencyCode("EUR")), Money(2999, CurrencyCode("EUR"))),
)

/** A credit in euro finding a dollar purchase through its actual charge. */
internal fun sampleForeignRefundCandidates(): List<RefundCandidateUi> = listOf(
    RefundCandidateUi(
        42, "Bookshop", LocalDate.of(2026, 11, 18), Money(1000, CurrencyCode("USD")), Money(1000, CurrencyCode("USD")),
        charged = Money(930, CurrencyCode("EUR")),
    ),
    RefundCandidateUi(
        41, "Zalando", LocalDate.of(2026, 10, 5), Money(8000, CurrencyCode("EUR")), Money(5000, CurrencyCode("EUR")),
    ),
)

internal fun sampleQuickAddTransfer(): QuickAddUiState = sampleQuickAddEmpty().copy(
    kind = TransactionKind.TRANSFER,
    amount = AmountDraft.fromMoney(Money(50000, CurrencyCode("EUR"))),
    accountId = 1,
    toAccountId = 3,
)

/** Editing a stored transfer into an archived account: the chip names it, Save waits for a fix. */
internal fun sampleQuickAddTransferArchived(): QuickAddUiState = sampleQuickAddTransfer().let { base ->
    val archived = Account(5, "Libretto", CurrencyCode("EUR"), AccountType.SAVINGS, archived = true)
    base.copy(
        mode = QuickAddMode.Edit(8),
        allAccounts = base.accounts + archived,
        toAccountId = 5,
        flagMissingDestination = true,
    )
}

/** Editing a stored transfer whose destination holds another currency: Save waits for a fix. */
internal fun sampleQuickAddTransferInvalid(): QuickAddUiState = sampleQuickAddTransfer().copy(
    mode = QuickAddMode.Edit(7),
    accounts = sampleAccounts() + Account(4, "Dollari", CurrencyCode("USD"), AccountType.BANK),
    toAccountId = 4,
    flagMissingDestination = true,
)
