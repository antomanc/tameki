package dev.antomanc.tameki.feature.activity

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.TransferProblem
import dev.antomanc.tameki.core.ui.components.DayHeader
import dev.antomanc.tameki.core.ui.components.EmptyState
import dev.antomanc.tameki.core.ui.components.FadingScrollRow
import dev.antomanc.tameki.core.ui.components.SelectableChip
import dev.antomanc.tameki.core.ui.components.SectionHeader
import dev.antomanc.tameki.core.ui.components.TransactionRow
import dev.antomanc.tameki.core.ui.components.refundMeta
import dev.antomanc.tameki.core.ui.seed.displayName
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import dev.antomanc.tameki.core.ui.theme.spacing
import dev.antomanc.tameki.core.ui.theme.tamekiColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import org.koin.androidx.compose.koinViewModel
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalConfiguration
import dev.antomanc.tameki.core.model.account.AccountBalanceCalculator
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import dev.antomanc.tameki.core.ui.components.OneShotSnackbar

@Composable
fun ActivityRoute(
    snackbarHostState: SnackbarHostState,
    openInbox: Boolean = false,
    categoryId: Long? = null,
    accountId: Long? = null,
    /** From the inbox notification: the capture whose «Same payment?» comparison to show. */
    compareInboxId: Long? = null,
    statementEpochDay: Long? = null,
    onAddMovement: () -> Unit,
    onEditTransaction: (Long) -> Unit,
    onAcceptInbox: (InboxItem) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ActivityViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val paging = viewModel.listItems.collectAsLazyPagingItems()
    // Route arguments are one-shot requests. The flag lives in this entry's saved state, so
    // coming back to the tab (which restores the entry with its old arguments) never re-applies a
    // category filter the user has since cleared, nor scrolls to the inbox again.
    var argsConsumed by rememberSaveable { mutableStateOf(false) }
    // The ViewModel restores the current filters or applies the statement shortcut on first open.
    LaunchedEffect(viewModel) {
        if (accountId != null && statementEpochDay != null) {
            viewModel.restoreStatementWindow(accountId, LocalDate.ofEpochDay(statementEpochDay))
        }
    }
    LaunchedEffect(Unit) {
        if (argsConsumed) return@LaunchedEffect
        argsConsumed = true
        if (openInbox) viewModel.setFocusInbox(true)
        // A category bar opens the journal already filtered to the category it names, instead of
        // dropping the user into an unfiltered list they have to narrow again.
        if (categoryId != null) viewModel.setCategoryFilter(categoryId)
        if (accountId != null && statementEpochDay == null) viewModel.setAccountFilter(accountId)
        if (compareInboxId != null) viewModel.openComparison(compareInboxId)
    }
    // A preset's bounds are relative to the clock. Re-resolve them when the screen comes back
    // (opening the app the next day is the usual case) and again at midnight if it stays open,
    // so the chip's selection and the query can never disagree about what "this month" is.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshToday() }
    LaunchedEffect(Unit) { viewModel.watchToday() }
    ActivityScreen(
        state = state,
        paging = paging,
        snackbarHostState = snackbarHostState,
        onQueryChange = viewModel::setQuery,
        onOpenFilters = { viewModel.openFilters(true) },
        onCloseFilters = { viewModel.openFilters(false) },
        onApplyFilters = viewModel::applyFilters,
        onAddMovement = onAddMovement,
        onDelete = viewModel::delete,
        onUndo = viewModel::undo,
        onAcknowledgeNotice = viewModel::acknowledgeNotice,
        onEdit = onEditTransaction,
        // A capture that already has an amount is confirmable in one tap, as PRODUCT promises;
        // a partial draft still opens the editor instead of inventing what is missing.
        onAcceptInbox = { item ->
            if (!viewModel.confirmInbox(item)) onAcceptInbox(item)
        },
        // Tapping the row looks at it: it opens the editor prefilled, never books it.
        onReviewInbox = onAcceptInbox,
        onDismissInbox = viewModel::dismissInbox,
        onInboxFocused = { viewModel.setFocusInbox(false) },
        onAlreadyRecorded = viewModel::alreadyRecorded,
        onRecordAnyway = viewModel::recordAnyway,
        onCloseDuplicate = viewModel::closeDuplicate,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ActivityScreen(
    state: ActivityUiState,
    paging: LazyPagingItems<ActivityListItem>?,
    staticItems: List<ActivityListItem> = emptyList(),
    onQueryChange: (String) -> Unit,
    onOpenFilters: () -> Unit,
    onCloseFilters: () -> Unit,
    onApplyFilters: (ActivityFilters) -> Unit,
    onAddMovement: () -> Unit,
    onDelete: (Long) -> Unit,
    onUndo: (Long) -> Unit,
    onAcknowledgeNotice: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    onAcceptInbox: (InboxItem) -> Unit,
    onDismissInbox: (Long) -> Unit,
    onReviewInbox: (InboxItem) -> Unit = onAcceptInbox,
    onInboxFocused: () -> Unit = {},
    onAlreadyRecorded: () -> Unit = {},
    onRecordAnyway: () -> Unit = {},
    onCloseDuplicate: () -> Unit = {},
    /** The app's single host, owned by the root scaffold: features never draw their own. */
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    modifier: Modifier = Modifier,
) {
    val spacing = MaterialTheme.spacing
    val deletedLabel = stringResource(R.string.activity_deleted)
    val savedLabel = stringResource(R.string.activity_saved)
    val undoLabel = stringResource(R.string.activity_undo)
    val alreadyHandledLabel = stringResource(R.string.activity_inbox_already_handled)
    val listState = rememberLazyListState()

    // One decision for the whole list area, taken outside the lazy scope. A refresh that is still
    // running says nothing, and a failed one says so instead of borrowing the words of an empty
    // list: "no movements" is a fact about the data, not about the read.
    val hasRows = paging?.let { it.itemCount > 0 } ?: staticItems.any { it is ActivityListItem.Row }
    val emptyKind = activityEmptyKind(
        hasRows = hasRows,
        refresh = paging?.loadState?.refresh ?: LoadState.NotLoading(endOfPaginationReached = true),
        noMatch = state.filters.noMatch,
    )
    // Never two "Clear filters" buttons for one tap. The no-match state names the cause and keeps
    // its own button, so the header's copy steps aside; BOTH keeps both, because there the empty
    // state clears the search, which is a different action.
    val headerClearVisible = state.filters.hasSheetFacets &&
        !(emptyKind == ActivityEmptyKind.NO_MATCH && state.filters.noMatch == ActivityNoMatch.FILTERS)

    // Long + dismissable: a swipe is easy to trigger by accident, so Undo stays reachable far
    // longer than the default short snackbar. One effect for every journal event, keyed on the
    // event's token, acknowledged when it resolves so a tab return cannot replay it.
    OneShotSnackbar(
        token = state.notice?.token,
        host = snackbarHostState,
        message = when (state.notice) {
            is ActivityNotice.InboxAccepted -> savedLabel
            is ActivityNotice.AlreadyHandled -> alreadyHandledLabel
            else -> deletedLabel
        },
        actionLabel = undoLabel.takeIf { state.notice !is ActivityNotice.AlreadyHandled },
        onAction = onUndo,
        onResolved = onAcknowledgeNotice,
    )

    state.duplicate?.let { prompt ->
        DuplicateDialog(
            prompt = prompt,
            onAlreadyRecorded = onAlreadyRecorded,
            onRecordAnyway = onRecordAnyway,
            onDismiss = onCloseDuplicate,
        )
    }

    // "Open the inbox" from Today or a notification: bring the list to the top, where the inbox
    // section sits, then let go of the request.
    LaunchedEffect(state.focusInbox) {
        if (state.focusInbox) {
            listState.animateScrollToItem(0)
            onInboxFocused()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Text(
                        stringResource(R.string.activity_title),
                        modifier = Modifier.semantics { heading() },
                    )
                },
                actions = {
                    val facetCount = state.filters.facetCount
                    IconButton(onClick = onOpenFilters) {
                        BadgedBox(
                            badge = {
                                if (facetCount > 0) {
                                    Badge(
                                        // Tonal accent, never error red: in Tameki red means an
                                        // over-budget amount, not "a filter is on".
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ) {
                                        // The count is visual; TalkBack hears it in the icon label.
                                        Text(
                                            text = facetCount.toString(),
                                            modifier = Modifier.clearAndSetSemantics {},
                                        )
                                    }
                                }
                            },
                        ) {
                            Icon(
                                imageVector = if (facetCount > 0) Icons.Filled.Tune else Icons.Outlined.Tune,
                                contentDescription = if (facetCount > 0) {
                                    stringResource(R.string.activity_filters_active, facetCount)
                                } else {
                                    stringResource(R.string.activity_filters)
                                },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(
                top = spacing.group,
                bottom = spacing.section + 72.dp,
            ),
        ) {
            val gutter = Modifier.padding(horizontal = spacing.gutter)
            item(key = "header") {
                Column(gutter) {
                    TextField(
                        value = state.queryText,
                        onValueChange = onQueryChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = CircleShape,
                        placeholder = { Text(stringResource(R.string.activity_search)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                            )
                        },
                        // Search clears itself: "Clear filters" below must never erase a typed query.
                        trailingIcon = if (state.queryText.isNotEmpty()) {
                            {
                                IconButton(onClick = { onQueryChange("") }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.activity_clear_search),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        colors = TextFieldDefaults.colors(
                            // Highest container shade: the pill must read on dark paper too.
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                        ),
                    )
                    // The fix list shows every broken transfer whatever the period, so the period
                    // chips step aside while it is on instead of narrowing nothing.
                    if (!state.filters.transfersToFix) {
                        Spacer(Modifier.height(spacing.tight))
                        PeriodChips(filters = state.filters, onApply = onApplyFilters)
                    }
                    if (state.transfersToFix > 0 && !state.filters.transfersToFix) {
                        Spacer(Modifier.height(spacing.tight))
                        TransfersToFixNotice(
                            count = state.transfersToFix,
                            onReview = { onApplyFilters(state.filters.showingTransfersToFix()) },
                        )
                    }
                    if (state.filters.hasSheetFacets) {
                        Spacer(Modifier.height(spacing.tight))
                        ActiveFilterChips(
                            filters = state.filters,
                            categories = state.categories,
                            accounts = state.accounts,
                            onApply = onApplyFilters,
                        )
                        if (headerClearVisible) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                // The period chips above are a separate control: clearing the sheet's
                                // facets must not silently move the period selection.
                                TextButton(onClick = { onApplyFilters(state.filters.clearedSheetFacets()) }) {
                                    Text(stringResource(R.string.activity_clear_filters))
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.height(spacing.tight))
                    }
                }
            }
            if (state.inbox.isNotEmpty()) {
                item(key = "inbox-header") {
                    SectionHeader(
                        title = stringResource(R.string.activity_inbox),
                        modifier = Modifier.animateItem().then(gutter),
                    )
                }
                items(state.inbox, key = { "inbox-${it.item.id}" }) { row ->
                    InboxItemRow(
                        row = row,
                        onAccept = { onAcceptInbox(row.item) },
                        onReview = { onReviewInbox(row.item) },
                        onDismiss = { onDismissInbox(row.item.id) },
                        modifier = Modifier.animateItem().then(gutter),
                    )
                }
            }
            if (paging != null) {
                // DESIGN.md wants sticky day headers. stickyHeader is a LazyListScope call, so the
                // list is built per index: peek decides Header vs Row (peek never triggers loads),
                // and the content still calls paging[index] so prefetch keeps working.
                repeat(paging.itemCount) { index ->
                    when (val peeked = paging.peek(index)) {
                        is ActivityListItem.Header -> stickyHeader(key = "h-${peeked.date}") {
                            paging[index]
                            StickyDay(peeked, state.baseCurrency)
                        }
                        is ActivityListItem.Row -> item(key = "t-${peeked.transaction.id}") {
                            paging[index]
                            SwipeRow(peeked, onDelete, onEdit, modifier = Modifier.animateItem().then(gutter))
                        }
                        null -> item(key = "placeholder-$index") {
                            paging[index]
                        }
                    }
                }
            } else {
                staticItems.forEach { item ->
                    when (item) {
                        is ActivityListItem.Header -> stickyHeader(key = "h-${item.date}") {
                            StickyDay(item, state.baseCurrency)
                        }
                        is ActivityListItem.Row -> item(key = "t-${item.transaction.id}") {
                            SwipeRow(item, onDelete, onEdit, modifier = Modifier.animateItem().then(gutter))
                        }
                    }
                }
            }
            when (emptyKind) {
                ActivityEmptyKind.BASE -> if (state.inbox.isEmpty()) {
                    // Actionable, not decorative: no category avatar for a journal with no rows,
                    // and the button opens the same quick-add the FAB does. A pending capture in
                    // the Inbox is not a transaction, so the Inbox section above already fills
                    // the screen and this message would only repeat it.
                    item(key = "empty") {
                        EmptyState(
                            modifier = Modifier.animateItem().then(gutter),
                            title = stringResource(R.string.activity_empty_title),
                            actionLabel = stringResource(R.string.activity_add_movement),
                            onAction = onAddMovement,
                        )
                    }
                }
                ActivityEmptyKind.NO_MATCH -> {
                    val noMatch = state.filters.noMatch
                    if (noMatch != null) {
                        item {
                            Box(gutter) {
                                NoMatchEmpty(
                                    reason = noMatch,
                                    filters = state.filters,
                                    onQueryChange = onQueryChange,
                                    onApplyFilters = onApplyFilters,
                                )
                            }
                        }
                    }
                }
                // A failed read is not an empty journal: say what happened and offer the retry.
                ActivityEmptyKind.ERROR -> item {
                    EmptyState(
                        title = stringResource(R.string.activity_load_failed),
                        modifier = gutter,
                        actionLabel = stringResource(R.string.activity_retry),
                        onAction = { paging?.retry() },
                    )
                }
                null -> Unit
            }
        }
    }

    if (state.showFilters) {
        FilterSheet(
            filters = state.filters,
            categories = state.categories,
            accounts = state.accounts,
            onDismiss = onCloseFilters,
            onApply = onApplyFilters,
        )
    }
}

@Composable
private fun NoMatchEmpty(
    reason: ActivityNoMatch,
    filters: ActivityFilters,
    onQueryChange: (String) -> Unit,
    onApplyFilters: (ActivityFilters) -> Unit,
) {
    val title = stringResource(R.string.activity_no_matches_title)
    // One pattern for every body ("No movements match …"), one action scoped to the cause the
    // body names: the button always removes what is actually hiding the rows.
    when (reason) {
        ActivityNoMatch.SEARCH -> EmptyState(
            title = title,
            body = stringResource(R.string.activity_no_matches_body),
            actionLabel = stringResource(R.string.activity_clear_search),
            onAction = { onQueryChange("") },
        )
        ActivityNoMatch.FILTERS -> EmptyState(
            title = title,
            body = stringResource(R.string.activity_no_matches_filters_body),
            actionLabel = stringResource(R.string.activity_clear_filters),
            onAction = { onApplyFilters(filters.clearedSheetFacets()) },
        )
        ActivityNoMatch.PERIOD -> EmptyState(
            title = title,
            body = stringResource(R.string.activity_no_matches_period_body),
            actionLabel = stringResource(R.string.activity_clear_period),
            onAction = { onApplyFilters(filters.clearedPeriod()) },
        )
        // Clearing the search is the smaller loss: the typed text is deliberate, the facets are
        // kept, and if the list is still empty the filters/period state offers its own way out.
        ActivityNoMatch.BOTH -> EmptyState(
            title = title,
            body = stringResource(R.string.activity_no_matches_both_body),
            actionLabel = stringResource(R.string.activity_clear_search),
            onAction = { onQueryChange("") },
        )
    }
}

@Composable
private fun StickyDay(item: ActivityListItem.Header, baseCurrency: CurrencyCode) {
    DayHeader(
        label = item.label,
        total = item.net,
        unconverted = item.unconverted,
        baseCurrency = baseCurrency,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeRow(
    item: ActivityListItem.Row,
    onDelete: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Opaque row content is required: the delete layer sits behind it, full-bleed, and must never
    // show through the row. clipToBounds keeps that layer inside the row while it slides, instead
    // of painting over the day header or the neighbouring rows.
    // Neutral highest container instead of errorContainer: DESIGN reserves red for over-budget
    // only, deletion is feedback, not an error.
    // The dismissal is accepted: the row keeps its swiped-away position while Room and paging
    // catch up, instead of snapping back and then vanishing. The list removes it by key, so it
    // cannot stay dismissed forever.
    key(item.transaction.id) {
        val haptics = LocalHapticFeedback.current
        val deleteLabel = stringResource(R.string.activity_delete)
        val threshold = SwipeToDismissBoxDefaults.positionalThreshold
        // Deliberately not saveable. Material calls onDismiss as soon as a box composes in a
        // dismissed state, and a LazyColumn restores saveable state for a returning key: after
        // Undo the row came back already swiped away and was deleted again on the spot.
        val dismissState = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
        // onDismiss also re-runs whenever its lambda changes while the row waits to leave the
        // list: one swipe is one delete.
        var deleteSent by remember { mutableStateOf(false) }
        SwipeToDismissBox(
            state = dismissState,
            modifier = modifier.clipToBounds(),
            onDismiss = { value ->
                if (value == SwipeToDismissBoxValue.EndToStart && !deleteSent) {
                    deleteSent = true
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onDelete(item.transaction.id)
                }
            },
            backgroundContent = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        // The label is a visual affordance for sighted users; the row itself
                        // exposes "Delete" as an accessibility action, so this layer must not
                        // become a second, non-actionable TalkBack stop.
                        .clearAndSetSemantics {}
                        .padding(horizontal = MaterialTheme.spacing.gutter),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = deleteLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            // Swiping one way only: the other direction used to delete by accident.
            enableDismissFromStartToEnd = false,
            enableDismissFromEndToStart = true,
        ) {
            val transfer = item.accountTransfer
            val amount = item.transaction.amount
            TransactionRow(
                title = item.title,
                amount = if (transfer?.incoming == false) amount.negate() else amount,
                categoryKey = item.categoryKey,
                chargedAmount = item.transaction.chargedAmount,
                converted = if (transfer?.incoming == false) item.converted?.negate() else item.converted,
                modifier = Modifier.fillMaxWidth(),
                containerColor = MaterialTheme.colorScheme.background,
                meta = refundMeta(item.refund, item.meta),
                // A broken transfer says what is wrong on its own amber line, the same one the edit
                // sheet shows under the accounts; tapping the row opens that sheet.
                supporting = {
                    if (transfer != null) {
                        val unknown = stringResource(R.string.activity_transfer_unknown_account)
                        Text(
                            stringResource(
                                R.string.activity_transfer_endpoints,
                                transfer.from?.displayName() ?: unknown,
                                transfer.to?.displayName() ?: unknown,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    item.transferProblem?.let { TransferProblemLine(problem = it) }
                },
                income = item.income || transfer?.incoming == true,
                onClick = { onEdit(item.transaction.id) },
                // TalkBack cannot swipe: the destructive action lives on the row's own merged
                // semantics, so it is reachable from the node that is actually focused.
                onDelete = { onDelete(item.transaction.id) },
            )
        }
    }
}

/**
 * The period presets under search. They only set the preset; category and account stay in the
 * Tune sheet, so the two surfaces never fight over the same field. The chip is selected by the
 * preset itself, so it stays selected when the clock crosses midnight — the ViewModel resolves
 * the bounds from today, and the two can never disagree.
 */
@Composable
private fun PeriodChips(
    filters: ActivityFilters,
    onApply: (ActivityFilters) -> Unit,
) {
    // One scrolling line: at 200% font scale the four presets wrap into three rows and push the
    // journal below the fold. The fade says there is more, the way every chip row does.
    FadingScrollRow(modifier = Modifier.fillMaxWidth()) {
        filters.statementDate?.let { date ->
            val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(LocalConfiguration.current.locales[0])
            SelectableChip(
                selected = true,
                onClick = { onApply(filters.clearedPeriod()) },
                label = stringResource(
                    R.string.activity_statement_period,
                    AccountBalanceCalculator.reviewStart(date).format(formatter),
                    date.format(formatter),
                ),
            )
        }
        ActivityPeriod.entries.forEach { preset ->
            SelectableChip(
                selected = preset.isSelected(filters),
                onClick = { onApply(filters.copy(period = preset, statementDate = null)) },
                label = stringResource(preset.labelRes),
            )
        }
    }
}

/**
 * One removable chip per active facet under the period presets: a filter you cannot see is a
 * filter you cannot trust, and a period is already visible in its own chip.
 */
@Composable
private fun ActiveFilterChips(
    filters: ActivityFilters,
    categories: List<Category>,
    accounts: List<Account>,
    onApply: (ActivityFilters) -> Unit,
) {
    val categoryChip = filters.categoryId
        ?.let { id -> categories.firstOrNull { it.id == id } }
        ?.let { it.displayName() to filters.copy(categoryId = null) }
    val accountChip = filters.accountId
        ?.let { id -> accounts.firstOrNull { it.id == id } }
        ?.let { it.displayName() to filters.copy(accountId = null) }
    val sourceChip = filters.source
        ?.let { stringResource(it.labelRes()) to filters.copy(source = null) }
    val tagChip = filters.tag?.let { it to filters.copy(tag = null) }
    val fixChip = if (filters.transfersToFix) {
        stringResource(R.string.activity_filter_transfers_to_fix) to filters.copy(transfersToFix = false)
    } else {
        null
    }
    val chips = listOfNotNull(fixChip, categoryChip, accountChip, sourceChip, tagChip)
    // An id can outlive its category or account; the header's Clear filters still removes it.
    if (chips.isEmpty()) return

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chips.forEach { (label, next) ->
            InputChip(
                selected = true,
                onClick = { onApply(next) },
                label = { Text(label) },
                shape = CircleShape,
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.activity_filter_remove),
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
    }
}

/**
 * Stored transfers that cannot credit their destination. One line of fact and one action: the
 * fix happens row by row in the edit sheet, so the notice only opens the list of them.
 */
@Composable
private fun TransfersToFixNotice(count: Int, onReview: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.tamekiColors.amber,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = pluralStringResource(R.plurals.activity_transfers_to_fix, count, count),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            TextButton(onClick = onReview) {
                Text(stringResource(R.string.activity_transfers_review))
            }
        }
    }
}

@Composable
private fun InboxItemRow(
    row: InboxRow,
    onAccept: () -> Unit,
    onReview: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        // Amber "pending" ink until it is confirmed; a tap opens the editor to look before booking.
        TransactionRow(
            title = row.title,
            amount = row.amount,
            categoryKey = row.categoryKey,
            pending = true,
            onClick = onReview,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onAccept()
                },
                enabled = !row.confirming,
            ) { Text(stringResource(R.string.activity_accept)) }
            TextButton(onClick = onDismiss, enabled = !row.confirming) {
                Text(stringResource(R.string.activity_dismiss))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(
    filters: ActivityFilters,
    categories: List<Category>,
    accounts: List<Account>,
    onDismiss: () -> Unit,
    onApply: (ActivityFilters) -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    var draft by remember(filters) { mutableStateOf(filters) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        // Apply is pinned: accounts and categories can outgrow a short screen (or 200% text), and
        // the one action must never be what scrolls away.
        Column(
            Modifier
                .padding(MaterialTheme.spacing.gutter)
                .imePadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.activity_filters),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                // A draft is reset without closing: the sheet must be editable both ways before
                // it is applied. Only the facets this sheet shows are cleared — the period chips
                // are not here, so touching them would be an invisible side effect. Same label as
                // the header's action, because it does the same thing.
                TextButton(
                    onClick = { draft = draft.clearedSheetFacets() },
                    enabled = draft.hasSheetFacets,
                ) {
                    Text(stringResource(R.string.activity_clear_filters))
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.activity_filter_category), style = MaterialTheme.typography.labelLarge)
                // Full list in a scrolling row: a category beyond the first eight must stay reachable.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SelectableChip(
                        selected = draft.categoryId == null,
                        onClick = { draft = draft.copy(categoryId = null) },
                        label = stringResource(R.string.activity_filter_any),
                    )
                    categories.forEach { cat ->
                        SelectableChip(
                            selected = draft.categoryId == cat.id,
                            // Same toggle as account and source: tapping the selected chip
                            // releases the facet instead of requiring the separate Any chip.
                            onClick = {
                                draft = draft.copy(
                                    categoryId = if (draft.categoryId == cat.id) null else cat.id,
                                )
                            },
                            label = cat.displayName(),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.activity_filter_account), style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SelectableChip(
                        selected = draft.accountId == null,
                        onClick = { draft = draft.copy(accountId = null) },
                        label = stringResource(R.string.activity_filter_any),
                    )
                    accounts.forEach { account ->
                        SelectableChip(
                            selected = draft.accountId == account.id,
                            onClick = {
                                draft = draft.copy(
                                    accountId = if (draft.accountId == account.id) null else account.id,
                                )
                            },
                            label = account.displayName(),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.activity_filter_source), style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SelectableChip(
                        selected = draft.source == null,
                        onClick = { draft = draft.copy(source = null) },
                        label = stringResource(R.string.activity_filter_any),
                    )
                    SourceChipValues.forEach { source ->
                        SelectableChip(
                            selected = draft.source == source,
                            onClick = {
                                draft = draft.copy(source = if (draft.source == source) null else source)
                            },
                            label = stringResource(source.labelRes()),
                        )
                    }
                }
            }
            Spacer(Modifier.height(MaterialTheme.spacing.group))
            Button(
                onClick = { onApply(draft) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.activity_filter_apply))
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * Every origin a transaction can have. Imports are not exotic: a CSV migration or an AI paste
 * creates exactly the rows someone may want to find again, so the filter is exhaustive and its
 * labels name the real provenance.
 */
private val SourceChipValues: List<TransactionSource> = TransactionSource.entries

private fun TransactionSource.labelRes(): Int = when (this) {
    TransactionSource.MANUAL -> R.string.activity_source_manual
    TransactionSource.RECEIPT -> R.string.activity_source_receipt
    TransactionSource.NOTIFICATION -> R.string.activity_source_notification
    TransactionSource.AI_IMPORT -> R.string.activity_source_ai_import
    TransactionSource.AUTOMATION -> R.string.activity_source_automation
    TransactionSource.RECURRING -> R.string.activity_source_recurring
    TransactionSource.CSV_IMPORT -> R.string.activity_source_csv_import
    TransactionSource.OPENING_BALANCE -> R.string.activity_source_opening_balance
}

@Preview(name = "Activity · inbox", showBackground = true, backgroundColor = 0xFFF2F0EA, widthDp = 411, heightDp = 891)
@Composable
private fun ActivityPreview() {
    TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
        ActivityScreen(
            state = sampleActivityState(),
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

internal fun sampleActivityState(filters: ActivityFilters = ActivityFilters()): ActivityUiState {
    val eur = CurrencyCode("EUR")
    return ActivityUiState(
        filters = filters,
        inbox = listOf(
            InboxRow(
                item = InboxItem(
                    id = 1,
                    draft = TransactionDraft(
                        kind = TransactionKind.EXPENSE,
                        amount = Money(1250, eur),
                        merchant = "Esselunga",
                        categoryHint = "Alimentari",
                    ),
                    origin = TransactionSource.NOTIFICATION,
                    rawText = "Pagamento di 12,50 EUR presso Esselunga",
                    receivedAt = Instant.parse("2026-11-18T10:00:00Z"),
                ),
                title = "Esselunga",
                amount = Money(1250, eur),
                categoryKey = "groceries",
            ),
        ),
        categories = sampleCategories(),
        accounts = sampleAccounts(),
    )
}

internal fun sampleActivityItems(): List<ActivityListItem> {
    val eur = CurrencyCode("EUR")
    val day = LocalDate.of(2026, 11, 18)
    return listOf(
        ActivityListItem.Header(
            date = day,
            label = "Oggi",
            net = Money(4470, eur),
        ),
        ActivityListItem.Row(
            transaction = Transaction(
                id = 10,
                kind = TransactionKind.EXPENSE,
                amount = Money(4320, eur),
                accountId = 1,
                merchant = "Esselunga",
                occurredAt = LocalDateTime.of(2026, 11, 18, 18, 42),
            ),
            title = "Esselunga",
            categoryKey = "groceries",
            meta = "Carta",
            income = false,
        ),
        ActivityListItem.Row(
            transaction = Transaction(
                id = 11,
                kind = TransactionKind.EXPENSE,
                amount = Money(150, eur),
                accountId = 1,
                merchant = "Bar Centrale",
                occurredAt = LocalDateTime.of(2026, 11, 18, 8, 10),
            ),
            title = "Bar Centrale",
            categoryKey = "coffee",
            meta = "Carta",
            income = false,
        ),
    )
}

/** A day with a linked refund: the row says «Rimborso · Zalando», and one whose expense is gone «Rimborso». */
internal fun sampleActivityRefundItems(): List<ActivityListItem> {
    val eur = CurrencyCode("EUR")
    val refund = Transaction(
        id = 30,
        kind = TransactionKind.INCOME,
        amount = Money(3000, eur),
        accountId = 1,
        merchant = "Zalando",
        occurredAt = LocalDateTime.of(2026, 11, 18, 9, 30),
        refundOf = 41,
    )
    return sampleActivityItems() + listOf(
        ActivityListItem.Row(
            transaction = refund,
            title = "Zalando",
            categoryKey = "other",
            meta = "Carta · 09:30",
            income = true,
            refund = dev.antomanc.tameki.core.ui.components.RefundBadge("Zalando"),
        ),
        ActivityListItem.Row(
            transaction = refund.copy(id = 31, merchant = "Amazon", refundOf = 7),
            title = "Amazon",
            categoryKey = "other",
            meta = "Carta · 08:15",
            income = true,
            refund = dev.antomanc.tameki.core.ui.components.RefundBadge(null),
        ),
    )
}

/** The journal with two stored transfers that cannot credit their destination. */
internal fun sampleActivityTransfersToFixState(filters: ActivityFilters = ActivityFilters()): ActivityUiState =
    sampleActivityState(filters).copy(inbox = emptyList(), transfersToFix = 2)

/** A day of the fix list: each broken transfer names its own problem under the row. */
internal fun sampleActivityTransfersToFixItems(): List<ActivityListItem> {
    val eur = CurrencyCode("EUR")
    val day = LocalDate.of(2026, 11, 18)
    val transfer = Transaction(
        id = 20,
        kind = TransactionKind.TRANSFER,
        amount = Money(50000, eur),
        accountId = 1,
        occurredAt = LocalDateTime.of(2026, 11, 18, 9, 30),
    )
    return listOf(
        ActivityListItem.Header(date = day, label = "Oggi", net = null),
        ActivityListItem.Row(
            transaction = transfer,
            title = "Carta",
            categoryKey = "other",
            meta = "Carta · 09:30",
            income = false,
            transferProblem = TransferProblem.NoDestination,
        ),
        ActivityListItem.Row(
            transaction = transfer.copy(id = 21, toAccountId = 4, amount = Money(12000, eur)),
            title = "Carta",
            categoryKey = "other",
            meta = "Carta · 08:05",
            income = false,
            transferProblem = TransferProblem.AccountCurrenciesDiffer(eur, CurrencyCode("USD")),
        ),
        ActivityListItem.Row(
            transaction = transfer.copy(id = 22, toAccountId = 5, amount = Money(30000, eur)),
            title = "Carta",
            categoryKey = "other",
            meta = "Carta · 07:40",
            income = false,
            transferProblem = TransferProblem.ArchivedDestination,
        ),
    )
}
