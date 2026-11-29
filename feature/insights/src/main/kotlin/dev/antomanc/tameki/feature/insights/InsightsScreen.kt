package dev.antomanc.tameki.feature.insights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.budget.Pace
import dev.antomanc.tameki.core.model.budget.PaceStatus
import dev.antomanc.tameki.core.model.entity.BudgetPeriod
import dev.antomanc.tameki.core.model.entity.Worth
import dev.antomanc.tameki.core.model.insight.SavingsCalculation
import dev.antomanc.tameki.core.ui.components.PartialTotalNotice
import dev.antomanc.tameki.core.ui.components.AmountText
import dev.antomanc.tameki.core.ui.components.CategoryBar
import dev.antomanc.tameki.core.ui.components.CategoryBars
import dev.antomanc.tameki.core.ui.components.EmptyState
import dev.antomanc.tameki.core.ui.components.InsightCard
import dev.antomanc.tameki.core.ui.components.MonthBar
import dev.antomanc.tameki.core.ui.components.MonthlyBars
import dev.antomanc.tameki.core.ui.components.PaceBar
import dev.antomanc.tameki.core.ui.components.SectionHeader
import dev.antomanc.tameki.core.ui.format.rememberMoneyFormatter
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import dev.antomanc.tameki.core.ui.theme.TamekiType
import dev.antomanc.tameki.core.ui.theme.rememberMotionEnabled
import dev.antomanc.tameki.core.ui.theme.spacing
import dev.antomanc.tameki.core.ui.theme.tamekiColors
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle as JavaTextStyle
import org.koin.androidx.compose.koinViewModel
import androidx.compose.runtime.saveable.rememberSaveable
import dev.antomanc.tameki.core.ui.components.OneShotSnackbar
import dev.antomanc.tameki.core.ui.components.DelayedLoading

/**
 * Entry point of the Save tab. The app owns navigation: opening a subscription, the review flow
 * and a category's transactions all leave through callbacks.
 */
@Composable
fun InsightsRoute(
    snackbarHostState: SnackbarHostState,
    onOpenSubscription: (Long) -> Unit,
    onReviewSubscriptions: () -> Unit,
    onOpenCategory: (Long) -> Unit,
    onOpenActivity: () -> Unit,
    openBudget: Boolean = false,
    modifier: Modifier = Modifier,
    viewModel: InsightsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    InsightsScreen(
        state = state,
        snackbarHostState = snackbarHostState,
        onSnooze = viewModel::snooze,
        onOpenSubscription = onOpenSubscription,
        onReviewSubscriptions = onReviewSubscriptions,
        onOpenCategory = onOpenCategory,
        onOpenActivity = onOpenActivity,
        onSaveBudget = viewModel::saveBudget,
        onDeleteBudget = viewModel::deleteBudget,
        onUndoDelete = viewModel::undoDelete,
        onAcknowledgeDelete = viewModel::acknowledgeDelete,
        onSaveGoal = viewModel::saveGoal,
        onDeleteGoal = viewModel::deleteGoal,
        onAddToGoal = viewModel::addToGoal,
        onRefreshRates = viewModel::refreshRates,
        openBudget = openBudget,
        modifier = modifier,
    )
}

/** Where a sheet is in the Save screen: closed, or editing one of the three forms. */
private sealed interface Sheet {
    data object None : Sheet
    data class Budget(val id: Long?) : Sheet
    data class Goal(val id: Long?) : Sheet
    data class AddMoney(val goal: GoalUi) : Sheet
    data object Breakdown : Sheet
}

/**
 * The Save tab, stateless. One hero number, the ranked cards with one action each, then budgets,
 * goals and the two charts. Sheets keep their own text fields; everything that touches data goes
 * back through a callback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InsightsScreen(
    state: InsightsUiState,
    onSnooze: (String) -> Unit,
    onOpenSubscription: (Long) -> Unit,
    onReviewSubscriptions: () -> Unit,
    onOpenCategory: (Long) -> Unit,
    onOpenActivity: () -> Unit,
    onSaveBudget: (Long?, String, Set<Long>, Money, BudgetPeriod, Boolean) -> Unit,
    onDeleteBudget: (Long) -> Unit,
    onSaveGoal: (Long?, String, Money, LocalDate?) -> Unit,
    onDeleteGoal: (Long) -> Unit,
    onAddToGoal: (Long, Money) -> Unit,
    onUndoDelete: (Long) -> Unit = {},
    onAcknowledgeDelete: (Long) -> Unit = {},
    onRefreshRates: () -> Unit = {},
    modifier: Modifier = Modifier,
    openBudget: Boolean = false,
    /** The app's single host, owned by the root scaffold: features never draw their own. */
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val spacing = MaterialTheme.spacing
    // "Set budget" from Today is a one-shot request: the consumed flag lives in this entry's saved
    // state, so returning to the tab (which restores the entry with its old argument) does not
    // reopen the sheet the user already closed.
    var openBudgetConsumed by rememberSaveable { mutableStateOf(false) }
    var sheet by remember {
        mutableStateOf<Sheet>(if (openBudget && !openBudgetConsumed) Sheet.Budget(null) else Sheet.None)
    }
    LaunchedEffect(Unit) {
        if (openBudget && !openBudgetConsumed) sheet = Sheet.Budget(null)
        openBudgetConsumed = true
    }

    // Same contract as Activity: every delete raises its own token, acknowledged when the
    // snackbar resolves, so a tab return cannot replay an Undo for a budget that is already gone.
    OneShotSnackbar(
        token = state.undoToken,
        host = snackbarHostState,
        message = stringResource(R.string.insights_deleted),
        actionLabel = stringResource(R.string.insights_undo),
        onAction = onUndoDelete,
        onResolved = onAcknowledgeDelete,
    )

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            // Same app bar as Today, Activity and Recurring: switching tabs must not move the
            // content to the top edge. The title says where you are; the hero below does the rest.
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Text(
                        stringResource(R.string.insights_title),
                        modifier = Modifier.semantics { heading() },
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        if (state.loading) {
            DelayedLoading(Modifier.padding(padding))
            return@Scaffold
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val twoColumn = maxWidth >= 840.dp
            val primaryItems: LazyListScope.() -> Unit = {
                // A total of zero with savings still waiting for a rate is partial, not empty.
                if (!state.totalYearlySaving.isZero || state.savings.unconverted.isNotEmpty()) {
                    item(key = "hero") {
                        val formatter = rememberMoneyFormatter(baseCurrency = state.currency)
                        Column {
                            // The figure opens the lines that make it up.
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(
                                        onClickLabel = stringResource(R.string.insights_breakdown_open),
                                        role = Role.Button,
                                        onClick = { sheet = Sheet.Breakdown },
                                    ),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = stringResource(R.string.insights_hero_label),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                AmountText(
                                    amount = state.totalYearlySaving,
                                    style = TamekiType.hero,
                                    color = MaterialTheme.tamekiColors.leaf,
                                    dimMinorUnits = true,
                                    omitZeroMinorUnits = true,
                                )
                            }
                            PartialTotalNotice(
                                unconverted = state.savings.unconverted,
                                formatter = formatter,
                                onRefreshRates = onRefreshRates,
                            )
                        }
                    }
                }

                if (state.insights.isEmpty()) {
                    item(key = "insights_empty") {
                        EmptyState(
                            title = stringResource(R.string.insights_empty_title),
                            body = stringResource(R.string.insights_empty_body),
                            actionLabel = stringResource(R.string.insights_empty_action),
                            onAction = { sheet = Sheet.Budget(null) },
                            modifier = Modifier.padding(top = spacing.group),
                        )
                    }
                } else {
                    items(state.insights, key = { it.id }) { card ->
                        val copy = insightCopy(card.kind)
                        InsightCard(
                            title = copy.title,
                            body = copy.body,
                            actionLabel = actionLabel(card.kind),
                            yearlySaving = card.saving,
                            yearlyIncrease = card.yearlyIncrease,
                            onAction = {
                                when (val action = card.action) {
                                    is InsightAction.OpenSubscription -> onOpenSubscription(action.id)
                                    InsightAction.ReviewSubscriptions -> onReviewSubscriptions()
                                    is InsightAction.OpenCategory -> onOpenCategory(action.id)
                                    InsightAction.OpenActivity -> onOpenActivity()
                                    is InsightAction.SetBudget -> sheet = Sheet.Budget(action.id)
                                }
                            },
                            onDismiss = { onSnooze(card.id) },
                            categoryKey = card.categoryKey,
                            modifier = Modifier.padding(top = spacing.group),
                        )
                    }
                }

                item(key = "budgets_header") {
                    SectionHeader(
                        title = stringResource(R.string.insights_budgets),
                        actionLabel = if (state.budgets.isEmpty()) null else stringResource(R.string.insights_add),
                        onAction = if (state.budgets.isEmpty()) null else ({ sheet = Sheet.Budget(null) }),
                    )
                }
                if (state.budgets.isEmpty()) {
                    item(key = "budgets_empty") {
                        EmptyText(
                            title = stringResource(R.string.insights_budget_empty),
                            body = stringResource(R.string.insights_budget_empty_body),
                            actionLabel = stringResource(R.string.insights_add),
                            onAction = { sheet = Sheet.Budget(null) },
                        )
                    }
                } else {
                    items(state.budgets, key = { "budget-row-${it.id}" }) { budget ->
                        BudgetRow(
                            budget = budget,
                            onClick = { sheet = Sheet.Budget(budget.id) },
                        )
                    }
                }

                item(key = "goals_header") {
                    SectionHeader(
                        title = stringResource(R.string.insights_goals),
                        actionLabel = if (state.goals.isEmpty()) null else stringResource(R.string.insights_add),
                        onAction = if (state.goals.isEmpty()) null else ({ sheet = Sheet.Goal(null) }),
                    )
                }
                if (state.goals.isEmpty()) {
                    item(key = "goals_empty") {
                        EmptyText(
                            title = stringResource(R.string.insights_goal_empty),
                            body = stringResource(R.string.insights_goal_empty_body),
                            actionLabel = stringResource(R.string.insights_add),
                            onAction = { sheet = Sheet.Goal(null) },
                        )
                    }
                } else {
                    items(state.goals, key = { "goal-row-${it.id}" }) { goal ->
                        GoalRow(
                            goal = goal,
                            onClick = { sheet = Sheet.Goal(goal.id) },
                            onAddMoney = { sheet = Sheet.AddMoney(goal) },
                        )
                    }
                }
            }

            val chartItems: LazyListScope.() -> Unit = {
                item(key = "months_header") {
                    SectionHeader(
                        title = stringResource(R.string.insights_trends_months),
                        supporting = stringResource(R.string.insights_trends_so_far),
                    )
                }
                item(key = "months_chart") {
                    Column {
                        MonthlyBars(bars = state.months.map { MonthBar(monthLabel(it.month), it.amount) })
                        // Movements with no rate are left out of the bars, and the chart says so.
                        PartialTotalNotice(
                            unconverted = state.unconvertedSpending,
                            formatter = rememberMoneyFormatter(baseCurrency = state.currency),
                            onRefreshRates = onRefreshRates,
                        )
                    }
                }

                item(key = "categories_header") {
                    SectionHeader(title = stringResource(R.string.insights_trends_categories))
                }
                item(key = "categories_chart") {
                    CategoryBars(
                        rows = state.categories.map {
                            CategoryBar(
                                label = it.label ?: stringResource(R.string.insights_uncategorized),
                                amount = it.amount,
                                categoryKey = it.categoryKey,
                                onClick = it.categoryId?.let { id -> { onOpenCategory(id) } },
                            )
                        },
                    )
                }
            }

            if (twoColumn) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = spacing.gutter),
                    horizontalArrangement = Arrangement.spacedBy(spacing.section),
                ) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentPadding = PaddingValues(
                            top = spacing.group,
                            bottom = spacing.section + 72.dp,
                        ),
                        content = primaryItems,
                    )
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentPadding = PaddingValues(
                            top = spacing.group,
                            bottom = spacing.section + 72.dp,
                        ),
                        content = chartItems,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = spacing.gutter,
                        end = spacing.gutter,
                        top = spacing.group,
                        bottom = spacing.section + 72.dp,
                    ),
                ) {
                    primaryItems()
                    chartItems()
                }
            }
        }
    }

    when (val current = sheet) {
        Sheet.None -> Unit
        is Sheet.Budget -> {
            val initial = current.id?.let { id -> state.budgets.firstOrNull { it.id == id } }
            BudgetSheet(
                initial = initial,
                categories = state.categoryOptions,
                currency = state.currency,
                onDismiss = { sheet = Sheet.None },
                onSave = { name, categoryIds, limit, period, rollover ->
                    onSaveBudget(current.id, name, categoryIds, limit, period, rollover)
                    sheet = Sheet.None
                },
                onDelete = initial?.let { budget ->
                    {
                        onDeleteBudget(budget.id)
                        sheet = Sheet.None
                    }
                },
            )
        }
        is Sheet.Goal -> {
            val initial = current.id?.let { id -> state.goals.firstOrNull { it.id == id } }
            GoalSheet(
                initial = initial,
                currency = state.currency,
                today = state.today,
                onDismiss = { sheet = Sheet.None },
                onSave = { name, target, deadline ->
                    onSaveGoal(current.id, name, target, deadline)
                    sheet = Sheet.None
                },
                onDelete = initial?.let { goal ->
                    {
                        onDeleteGoal(goal.id)
                        sheet = Sheet.None
                    }
                },
            )
        }
        Sheet.Breakdown -> SavingsBreakdownSheet(
            savings = state.savings,
            onDismiss = { sheet = Sheet.None },
            onRefreshRates = onRefreshRates,
        )
        is Sheet.AddMoney -> AddMoneySheet(
            goal = current.goal,
            currency = state.currency,
            onDismiss = { sheet = Sheet.None },
            onAdd = { amount ->
                onAddToGoal(current.goal.id, amount)
                sheet = Sheet.None
            },
        )
    }
}

@Composable
private fun BudgetRow(budget: BudgetUi, onClick: () -> Unit) {
    val spacing = MaterialTheme.spacing
    val formatter = rememberMoneyFormatter()
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = spacing.between),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(spacing.cardPadding),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = budget.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(
                        if (budget.period == BudgetPeriod.WEEK) {
                            R.string.insights_budget_week_label
                        } else {
                            R.string.insights_budget_month_label
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            PaceBar(spent = budget.spent, expected = budget.expected, budget = budget.available)
            // The limit stays the one the user set; refunds are named beside it as extra margin.
            val limitText = stringResource(R.string.insights_budget_limit_amount, formatter.formatWhole(budget.limit))
            Text(
                text = if (budget.refunds.minor > 0L) {
                    limitText + " · " + stringResource(
                        R.string.insights_budget_refunds,
                        formatter.format(budget.refunds, omitZeroFraction = true),
                    )
                } else {
                    limitText
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun GoalRow(goal: GoalUi, onClick: () -> Unit, onAddMoney: () -> Unit) {
    val spacing = MaterialTheme.spacing
    val formatter = rememberMoneyFormatter()
    val ratio = if (goal.target.minor <= 0L) 0f else {
        (goal.saved.minor.toFloat() / goal.target.minor.toFloat()).coerceIn(0f, 1f)
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = spacing.between),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(spacing.cardPadding),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = MaterialTheme.spacing.touchTarget)
                        .clickable(onClick = onClick),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = goal.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(
                            R.string.insights_goal_progress,
                            formatter.formatWhole(goal.saved),
                            formatter.formatWhole(goal.target),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = onAddMoney,
                    modifier = Modifier.heightIn(min = MaterialTheme.spacing.touchTarget),
                ) {
                    Text(stringResource(R.string.insights_goal_add_money))
                }
            }
            Spacer(Modifier.height(6.dp))
            val motionEnabled = rememberMotionEnabled()
            val strokePx = with(LocalDensity.current) { 6.dp.toPx() }
            val stroke = remember(strokePx) { Stroke(width = strokePx, cap = StrokeCap.Round) }
            LinearWavyProgressIndicator(
                progress = { ratio },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.tamekiColors.leaf,
                trackColor = MaterialTheme.tamekiColors.track,
                stroke = stroke,
                trackStroke = stroke,
                waveSpeed = if (motionEnabled) WavyProgressIndicatorDefaults.LinearDeterminateWavelength else 0.dp,
            )
        }
    }
}

@Composable
private fun EmptyText(
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Column(Modifier.padding(top = 4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onAction, modifier = Modifier.padding(top = 4.dp)) {
            Text(actionLabel)
        }
    }
}

/**
 * The single verb that captures this opportunity. It names the outcome, never the destination:
 * "Disdici" on an unused subscription opens its detail, where the cancel action lives.
 */
@Composable
private fun actionLabel(kind: InsightKind): String = stringResource(
    when (kind) {
        is InsightKind.Unused -> R.string.insights_action_cancel
        is InsightKind.Overlap -> R.string.insights_action_compare
        is InsightKind.AnnualPlan -> R.string.insights_action_plan
        is InsightKind.PriceIncrease -> R.string.insights_action_review
        is InsightKind.TrialEnding -> R.string.insights_action_decide
        is InsightKind.CategorySpike -> R.string.insights_action_activity
        is InsightKind.SmallFrequent -> R.string.insights_action_activity
        is InsightKind.BudgetAtRisk -> R.string.insights_action_budget
        is InsightKind.NoSpendStreak -> R.string.insights_action_activity
    },
)

/** A card's one-sentence title and its optional one-line fact. */
private data class InsightCopy(val title: String, val body: String?)

@Composable
private fun insightCopy(kind: InsightKind): InsightCopy {
    val formatter = rememberMoneyFormatter()
    return when (kind) {
        is InsightKind.Unused -> InsightCopy(
            title = stringResource(
                if (kind.worth == Worth.UNUSED) {
                    R.string.insights_card_unused_never
                } else {
                    R.string.insights_card_unused_rarely
                },
                kind.name,
            ),
            body = null,
        )
        is InsightKind.Overlap -> InsightCopy(
            title = stringResource(R.string.insights_card_overlap),
            body = kind.categoryName?.let { stringResource(R.string.insights_card_overlap_body, it) },
        )
        is InsightKind.AnnualPlan -> InsightCopy(
            title = stringResource(R.string.insights_card_annual, kind.name),
            body = stringResource(R.string.insights_card_annual_body, kind.percent),
        )
        is InsightKind.PriceIncrease -> InsightCopy(
            title = stringResource(R.string.insights_card_price, kind.name),
            body = stringResource(
                R.string.insights_card_price_body,
                formatter.format(kind.old),
                formatter.format(kind.new),
            ),
        )
        is InsightKind.TrialEnding -> InsightCopy(
            title = if (kind.daysLeft <= 0) {
                stringResource(R.string.insights_card_trial, kind.name)
            } else {
                pluralStringResource(R.plurals.insights_card_trial_days, kind.daysLeft, kind.name, kind.daysLeft)
            },
            body = null,
        )
        is InsightKind.CategorySpike -> InsightCopy(
            title = stringResource(R.string.insights_card_spike, kind.categoryName, kind.percent),
            body = stringResource(
                R.string.insights_card_spike_body,
                formatter.formatWhole(kind.thisMonth),
                formatter.formatWhole(kind.average),
            ),
        )
        is InsightKind.SmallFrequent -> InsightCopy(
            title = stringResource(
                R.string.insights_card_frequent,
                kind.label ?: stringResource(R.string.insights_uncategorized),
                kind.count,
            ),
            body = stringResource(R.string.insights_card_frequent_body, formatter.formatWhole(kind.monthly)),
        )
        is InsightKind.BudgetAtRisk -> InsightCopy(
            title = stringResource(R.string.insights_card_budget, kind.budgetName),
            body = stringResource(
                R.string.insights_card_budget_body,
                formatter.formatWhole(kind.spent),
                formatter.formatWhole(kind.expected),
            ),
        )
        is InsightKind.NoSpendStreak -> InsightCopy(
            title = pluralStringResource(R.plurals.insights_card_streak, kind.days, kind.days),
            body = null,
        )
    }
}

@Composable
private fun monthLabel(month: YearMonth): String {
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val locale = configuration.locales[0]
    return month.month.getDisplayName(JavaTextStyle.SHORT, locale)
}

@Preview(name = "Save · light", showBackground = true, backgroundColor = 0xFFF2F0EA, widthDp = 400, heightDp = 1400)
@Composable
private fun InsightsLightPreview() {
    TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
        Box(Modifier.background(MaterialTheme.colorScheme.background)) {
            InsightsScreen(
                state = sampleInsightsState(),
                onSnooze = {},
                onOpenSubscription = {},
                onReviewSubscriptions = {},
                onOpenCategory = {},
                onOpenActivity = {},
                onSaveBudget = { _, _, _, _, _, _ -> },
                onDeleteBudget = {},
                onSaveGoal = { _, _, _, _ -> },
                onDeleteGoal = {},
                onAddToGoal = { _, _ -> },
            )
        }
    }
}

@Preview(name = "Save · dark", showBackground = true, backgroundColor = 0xFF141513, widthDp = 400, heightDp = 1400)
@Composable
private fun InsightsDarkPreview() {
    TamekiTheme(darkTheme = true, dynamicColor = false, motionEnabled = false) {
        Box(Modifier.background(MaterialTheme.colorScheme.background)) {
            InsightsScreen(
                state = sampleInsightsState(),
                onSnooze = {},
                onOpenSubscription = {},
                onReviewSubscriptions = {},
                onOpenCategory = {},
                onOpenActivity = {},
                onSaveBudget = { _, _, _, _, _, _ -> },
                onDeleteBudget = {},
                onSaveGoal = { _, _, _, _ -> },
                onDeleteGoal = {},
                onAddToGoal = { _, _ -> },
            )
        }
    }
}

/** Realistic Italian sample: savings, one budget ahead, two goals, six months of bars. */
internal fun sampleInsightsState(today: LocalDate = LocalDate.of(2026, 11, 18)): InsightsUiState {
    val eur = CurrencyCode("EUR")
    fun money(minor: Long) = Money(minor, eur)
    return InsightsUiState(
        loading = false,
        currency = eur,
        today = today,
        savings = sampleSavingsBreakdown(),
        insights = listOf(
            InsightCardUi(
                id = "unused-4",
                kind = InsightKind.Unused("DAZN", Worth.RARELY),
                saving = money(41988),
                action = InsightAction.OpenSubscription(4),
                categoryKey = "sport",
            ),
            InsightCardUi(
                id = "annual-2",
                kind = InsightKind.AnnualPlan("Spotify", 17),
                saving = money(3480),
                action = InsightAction.OpenSubscription(2),
                categoryKey = "music",
            ),
            InsightCardUi(
                id = "trial-3",
                kind = InsightKind.TrialEnding("Disney+", 3),
                saving = money(10788),
                action = InsightAction.OpenSubscription(3),
                categoryKey = "streaming",
            ),
            InsightCardUi(
                id = "budget-1",
                kind = InsightKind.BudgetAtRisk(
                    budgetName = "Alimentari",
                    spent = money(31240),
                    limit = money(35000),
                    expected = money(21000),
                ),
                saving = null,
                action = InsightAction.SetBudget(1),
            ),
        ),
        budgets = listOf(
            BudgetUi(
                id = 1,
                name = "Alimentari",
                spent = money(31240),
                limit = money(35000),
                expected = money(24500),
                status = PaceStatus.AT_RISK,
                period = BudgetPeriod.MONTH,
                categoryIds = setOf(1L),
                rollover = false,
            ),
            BudgetUi(
                id = 2,
                name = "Svago",
                spent = money(4800),
                limit = money(12000),
                expected = money(8400),
                status = PaceStatus.ON_TRACK,
                period = BudgetPeriod.MONTH,
                categoryIds = setOf(14L),
                rollover = true,
            ),
        ),
        goals = listOf(
            GoalUi(1, "Vacanza in Sicilia", money(68000), money(120000), today.plusMonths(8)),
            GoalUi(2, "MacBook", money(32000), money(150000), null),
        ),
        months = listOf(
            MonthSpend(YearMonth.of(2026, 6), money(91200)),
            MonthSpend(YearMonth.of(2026, 7), money(104500)),
            MonthSpend(YearMonth.of(2026, 8), money(98700)),
            MonthSpend(YearMonth.of(2026, 9), money(128450)),
            MonthSpend(YearMonth.of(2026, 10), money(110200)),
            MonthSpend(YearMonth.of(2026, 11), money(74200)),
        ),
        categories = listOf(
            CategorySpend(1, "groceries", "Alimentari", money(31240)),
            CategorySpend(6, "home", "Casa", money(21500)),
            CategorySpend(2, "restaurant", "Ristorante", money(14900)),
            CategorySpend(4, "transport", "Trasporti", money(8600)),
            CategorySpend(19, "streaming", "Streaming", money(3297)),
        ),
        categoryOptions = listOf(
            CategoryOptionUi(1, "Alimentari", "groceries"),
            CategoryOptionUi(2, "Ristorante", "restaurant"),
            CategoryOptionUi(6, "Casa", "home"),
            CategoryOptionUi(14, "Svago", "entertainment"),
            CategoryOptionUi(19, "Streaming", "streaming"),
        ),
    )
}

/**
 * The sample hero's lines: DAZN, Disney+ and Spotify from the cards plus a coffee habit, with the
 * Spotify yearly plan left out because cancelling it saves more. The total is their sum.
 */
internal fun sampleSavingsBreakdown(): SavingsBreakdownUi {
    val eur = CurrencyCode("EUR")
    fun money(minor: Long) = Money(minor, eur)
    fun yearly(price: Long, result: Long, sharedWith: Int = 1) = SavingsCalculation.YearlyCost(
        price = money(price),
        timesPerYear = java.math.BigDecimal(12),
        sharedWith = sharedWith,
        result = money(result),
    )
    val dazn = SavingsActionUi.Cancel("DAZN")
    val lines = listOf(
        SavingsLineUi("unused-4", dazn, money(41988), yearly(3499, 41988), SavingsLineStatusUi.Counted),
        SavingsLineUi(
            "frequent-Bar Centrale",
            SavingsActionUi.Habit("Bar Centrale"),
            money(22260),
            SavingsCalculation.Habit(money(3710), 50, money(22260)),
            SavingsLineStatusUi.Counted,
            estimate = true,
        ),
        SavingsLineUi(
            "trial-3",
            SavingsActionUi.StopTrial("Disney+"),
            money(10788),
            yearly(899, 10788),
            SavingsLineStatusUi.Counted,
        ),
        SavingsLineUi(
            "annual-2",
            SavingsActionUi.SwitchAnnual("Spotify"),
            money(3480),
            SavingsCalculation.AnnualSwitch(yearly(1099, 13188), money(9708), money(3480)),
            SavingsLineStatusUi.Counted,
        ),
        SavingsLineUi(
            "annual-4",
            SavingsActionUi.SwitchAnnual("DAZN"),
            money(11988),
            SavingsCalculation.AnnualSwitch(yearly(3499, 41988), money(30000), money(11988)),
            SavingsLineStatusUi.Overlapped(countedBy = dazn, sameAmount = false),
        ),
        SavingsLineUi(
            "price-2",
            SavingsActionUi.PriceRise("Spotify"),
            money(2400),
            SavingsCalculation.PriceRise(money(899), money(1099), java.math.BigDecimal(12), 1, money(2400)),
            SavingsLineStatusUi.WarningOnly,
        ),
    )
    return SavingsBreakdownUi(
        total = money(lines.filter { it.status == SavingsLineStatusUi.Counted }.sumOf { it.saving?.minor ?: 0L }),
        lines = lines,
    )
}
