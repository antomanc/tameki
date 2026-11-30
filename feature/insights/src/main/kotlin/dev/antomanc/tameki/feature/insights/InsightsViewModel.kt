package dev.antomanc.tameki.feature.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.budget.BudgetPace
import dev.antomanc.tameki.core.model.budget.BudgetRefunds
import dev.antomanc.tameki.core.model.budget.BudgetRollover
import dev.antomanc.tameki.core.model.budget.Pace
import dev.antomanc.tameki.core.model.budget.PaceStatus
import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.model.entity.Budget
import dev.antomanc.tameki.core.model.entity.BudgetPeriod
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.CategoryKind
import dev.antomanc.tameki.core.model.entity.Goal
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.Worth
import dev.antomanc.tameki.core.model.insight.InsightInput
import dev.antomanc.tameki.core.model.insight.Insight
import dev.antomanc.tameki.core.model.insight.InsightRules
import dev.antomanc.tameki.core.model.insight.SavingsBreakdown
import dev.antomanc.tameki.core.model.insight.SavingsCalculation
import dev.antomanc.tameki.core.model.insight.SavingsInsights
import dev.antomanc.tameki.core.model.insight.SavingsLineStatus
import dev.antomanc.tameki.core.model.money.baseWithRateUpdates
import dev.antomanc.tameki.core.model.money.creditsToBase
import dev.antomanc.tameki.core.model.refund.RefundCredit
import dev.antomanc.tameki.core.model.refund.RefundLedger
import dev.antomanc.tameki.core.model.money.transactionToBaseOrNull
import dev.antomanc.tameki.core.model.repository.withRefundContext
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.money.recurringToBase
import dev.antomanc.tameki.core.model.money.sumConvertingDated
import dev.antomanc.tameki.core.model.money.toBaseOrNull
import dev.antomanc.tameki.core.model.recurring.CostNormalizer
import dev.antomanc.tameki.core.model.repository.BudgetRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.GoalRepository
import dev.antomanc.tameki.core.model.repository.InsightSnoozeRepository
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.repository.SettingsRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The structured content of an insight card; the screen turns it into a localised sentence. */
sealed interface InsightKind {
    data class Unused(val name: String, val worth: Worth) : InsightKind
    data class Overlap(val categoryName: String?) : InsightKind
    data class AnnualPlan(val name: String, val percent: Int) : InsightKind
    data class PriceIncrease(val name: String, val old: Money, val new: Money) : InsightKind
    data class TrialEnding(val name: String, val daysLeft: Int) : InsightKind
    data class CategorySpike(val categoryName: String, val percent: Int, val thisMonth: Money, val average: Money) : InsightKind
    /** [label] is the merchant or category; null for uncategorized purchases. */
    data class SmallFrequent(val label: String?, val count: Int, val monthly: Money) : InsightKind
    data class BudgetAtRisk(
        val budgetName: String,
        val spent: Money,
        val limit: Money,
        val expected: Money,
    ) : InsightKind
    data class NoSpendStreak(val days: Int) : InsightKind
}

/** Where the card's one action goes. The app owns what each of these opens. */
sealed interface InsightAction {
    data class OpenSubscription(val id: Long) : InsightAction
    data object ReviewSubscriptions : InsightAction
    data class SetBudget(val id: Long) : InsightAction
    data class OpenCategory(val id: Long) : InsightAction
    data object OpenActivity : InsightAction
}

data class InsightCardUi(
    val id: String,
    val kind: InsightKind,
    val saving: Money?,
    val action: InsightAction,
    /** The core:ui category hue/icon key the card wears, or "other". */
    val categoryKey: String = "other",
    /** A price rise over a year, shown as a warning: it is never a saving on its own. */
    val yearlyIncrease: Money? = null,
)

/** The action one breakdown line stands for, named after the plan or habit it acts on. */
sealed interface SavingsActionUi {
    data class Cancel(val name: String) : SavingsActionUi
    data class StopTrial(val name: String) : SavingsActionUi
    data class SwitchAnnual(val name: String) : SavingsActionUi
    /** [name] is the cheaper plan of the overlap, the one the saving drops; null when unknown. */
    data class DropOverlap(val name: String?) : SavingsActionUi
    data class PriceRise(val name: String) : SavingsActionUi
    /** [label] is the merchant or category; null for uncategorized purchases. */
    data class Habit(val label: String?) : SavingsActionUi
}

/** Whether a line adds to the total and, when it does not, why. */
sealed interface SavingsLineStatusUi {
    data object Counted : SavingsLineStatusUi
    /** Another action on the same plan counts instead; [sameAmount] when both save the same. */
    data class Overlapped(val countedBy: SavingsActionUi, val sameAmount: Boolean) : SavingsLineStatusUi
    /** [countedBy] already cancels the other plans of this overlap, so no duplicate is left. */
    data class OverlapEnded(val countedBy: SavingsActionUi) : SavingsLineStatusUi
    data object WarningOnly : SavingsLineStatusUi
    data object NoRate : SavingsLineStatusUi
}

/**
 * One line of the breakdown: the action, its yearly figure and how it is reached. [saving] is null
 * only for an overlap across currencies, which cannot name a figure without a rate.
 */
data class SavingsLineUi(
    val id: String,
    val action: SavingsActionUi,
    val saving: Money?,
    val calculation: SavingsCalculation?,
    val status: SavingsLineStatusUi,
    val estimate: Boolean = false,
)

/**
 * The hero total and everything behind it, from one [SavingsBreakdown]: the screen reads the
 * figure from here, so the number and its breakdown cannot disagree.
 */
data class SavingsBreakdownUi(
    val total: Money,
    val lines: List<SavingsLineUi> = emptyList(),
    /** Savings left out for lack of an exchange rate; the partial-total notice lists these. */
    val unconverted: List<Money> = emptyList(),
) {
    val counted: List<SavingsLineUi> get() = lines.filter { it.status == SavingsLineStatusUi.Counted }
    val notCounted: List<SavingsLineUi> get() = lines.filter { it.status != SavingsLineStatusUi.Counted }
}

/** A budget row: the pace numbers the bar needs, already in the base currency. */
data class BudgetUi(
    val id: Long,
    val name: String,
    val spent: Money,
    val limit: Money,
    val expected: Money,
    val status: PaceStatus,
    val period: BudgetPeriod,
    val categoryIds: Set<Long>,
    val rollover: Boolean,
    /** Linked refunds that arrived this period: they add to what may be spent, not to [limit]. */
    val refunds: Money = Money.zero(limit.currency),
) {
    /** What may be spent this period: the limit plus the refunds. The bar measures against it. */
    val available: Money get() = Money(limit.minor + refunds.minor, limit.currency)
}

/** A category offered when creating a budget. */
data class CategoryOptionUi(val id: Long, val name: String, val categoryKey: String)

data class GoalUi(
    val id: Long,
    val name: String,
    val saved: Money,
    val target: Money,
    val deadline: LocalDate?,
)

/** One month of the six-month spending chart. */
data class MonthSpend(val month: YearMonth, val amount: Money)

/** One category of this month's spending; [categoryId] is null for uncategorised expenses. */
data class CategorySpend(
    val categoryId: Long?,
    val categoryKey: String,
    val label: String?,
    val amount: Money,
)

/**
 * The Save tab: the one number that matters (possible yearly saving), the ranked opportunities
 * behind it, then budgets, goals and the trends. All money is in the base currency.
 */
data class InsightsUiState(
    val loading: Boolean = true,
    val currency: CurrencyCode = CurrencyCode("EUR"),
    val today: LocalDate = LocalDate.of(1970, 1, 1),
    val savings: SavingsBreakdownUi = SavingsBreakdownUi(total = Money.zero(CurrencyCode("EUR"))),
    val insights: List<InsightCardUi> = emptyList(),
    val budgets: List<BudgetUi> = emptyList(),
    val goals: List<GoalUi> = emptyList(),
    val months: List<MonthSpend> = emptyList(),
    val categories: List<CategorySpend> = emptyList(),
    val categoryOptions: List<CategoryOptionUi> = emptyList(),
    /** Movements with no exchange rate, left out of the spending charts. */
    val unconvertedSpending: List<Money> = emptyList(),
    /** The delete its snackbar can still undo, or null. A new token is a new snackbar. */
    val undoToken: Long? = null,
) {
    /** The hero figure: always the breakdown's own total. */
    val totalYearlySaving: Money get() = savings.total
}

/**
 * Builds the Save screen from repositories. Insight rules stay in [InsightRules]; the ranking and
 * every saving figure come from [SavingsInsights], so snoozing a card changes the hero honestly
 * instead of hiding a number that is still there.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InsightsViewModel(
    transactions: TransactionRepository,
    private val recurrings: RecurringRepository,
    private val budgets: BudgetRepository,
    private val goals: GoalRepository,
    private val categories: CategoryRepository,
    private val settings: SettingsRepository,
    private val snoozes: InsightSnoozeRepository,
    private val exchangeRates: ExchangeRates,
    private val clock: Clock,
) : ViewModel() {
    private data class Core(
        val recurrings: List<Recurring>,
        val budgets: List<Budget>,
        val goals: List<Goal>,
        val categories: List<Category>,
        val rules: InsightRules,
    )

    private val today: LocalDate get() = LocalDate.now(clock)

    /** What the last delete removed, kept while its snackbar is up so Undo can put it back. */
    private sealed interface PendingDelete {
        val token: Long

        data class BudgetDelete(override val token: Long, val budget: Budget) : PendingDelete
        data class GoalDelete(override val token: Long, val goal: Goal) : PendingDelete
    }

    private val pendingDelete = MutableStateFlow<PendingDelete?>(null)
    private var nextToken = 0L

    private val core: Flow<Core> = combine(
        recurrings.observeAll(),
        budgets.observeAll(),
        goals.observeAll(),
        categories.observeAll(),
        settings.observeInsightRules(),
    ) { recurrings, budgets, goals, categories, rules ->
        Core(recurrings, budgets, goals, categories, rules)
    }

    /**
     * Six months of expenses, from the first day of the fifth month before this one to today: the
     * range feeds the trend chart, the trailing average and every budget period.
     */
    private val expensesWindow: Flow<List<Transaction>> = settings.observeBaseCurrency()
        .flatMapLatest {
            val from = today.withDayOfMonth(1).minusMonths(5)
            transactions.observe(TransactionFilter(from = from, to = today))
        }

    /**
     * The refund credits of the refunds in the window, unconverted, up to today: a refund in the
     * window may give back an expense from before it, and its cap needs that expense and its other
     * refunds, read by id and through the `refundOf` index rather than the whole journal. A refund
     * dated after today gives nothing back yet.
     */
    private val refundCredits: Flow<List<RefundCredit>> = expensesWindow
        .mapLatest { window -> RefundLedger.credits(transactions.withRefundContext(window), asOf = today) }
        .distinctUntilChanged()

    val uiState: StateFlow<InsightsUiState> = combine(
        core,
        combine(expensesWindow, refundCredits) { window, credits -> window to credits },
        // Conversions answer from the cache; missing rates load in the background and re-emit here.
        exchangeRates.baseWithRateUpdates(settings.observeBaseCurrency()),
        snoozes.observeSnoozed(today),
        pendingDelete,
    ) { core, (transactions, credits), currency, snoozed, pending ->
        Quad(core, transactions, credits, currency, snoozed, pending?.token)
    }.mapLatest { quad ->
        build(quad.core, quad.transactions, quad.credits, quad.currency, quad.snoozed).copy(undoToken = quad.undoToken)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = InsightsUiState(),
    )

    private data class Quad(
        val core: Core,
        val transactions: List<Transaction>,
        val credits: List<RefundCredit>,
        val currency: CurrencyCode,
        val snoozed: Set<String>,
        val undoToken: Long?,
    )

    /** Puts one card away for 30 days. The date is stored, so it returns without a scheduler. */
    /** «Aggiorna cambio» beside a partial total: the screen follows through [ExchangeRates.updates]. */
    fun refreshRates() {
        viewModelScope.launch { runCatchingCancellable { exchangeRates.refreshRemoteRates() } }
    }

    fun snooze(insightId: String) {
        viewModelScope.launch { snoozes.snooze(insightId, today.plusDays(30)) }
    }

    fun saveBudget(
        id: Long?,
        name: String,
        categoryIds: Set<Long>,
        limit: Money,
        period: BudgetPeriod,
        rollover: Boolean,
    ) {
        viewModelScope.launch {
            budgets.upsert(
                Budget(
                    id = id ?: 0L,
                    name = name.trim(),
                    categoryIds = categoryIds,
                    limit = limit,
                    period = period,
                    rollover = rollover,
                ),
            )
        }
    }

    /**
     * Delete is immediate but reversible, like Activity: keep the row and raise an Undo event.
     * The snapshot and the counter land in one main-thread turn after the row is gone, so an
     * acknowledgement for an earlier delete can never drop this one's Undo.
     */
    fun deleteBudget(id: Long) {
        viewModelScope.launch {
            val budget = budgets.get(id) ?: return@launch
            budgets.delete(id)
            pendingDelete.value = PendingDelete.BudgetDelete(++nextToken, budget)
        }
    }

    /** Goals are archived rather than dropped, so Undo can restore the exact row. */
    fun deleteGoal(id: Long) {
        viewModelScope.launch {
            val goal = goals.get(id) ?: return@launch
            goals.archive(id, true)
            pendingDelete.value = PendingDelete.GoalDelete(++nextToken, goal)
        }
    }

    /** Undo on the snackbar for [token]: puts back exactly what that delete removed. */
    fun undoDelete(token: Long) {
        val pending = pendingDelete.value?.takeIf { it.token == token } ?: return
        pendingDelete.value = null
        viewModelScope.launch {
            when (pending) {
                is PendingDelete.BudgetDelete -> budgets.upsert(pending.budget)
                is PendingDelete.GoalDelete -> goals.archive(pending.goal.id, false)
            }
        }
    }

    /** The snackbar for [token] resolved; its Undo expires unless a newer delete replaced it. */
    fun acknowledgeDelete(token: Long) {
        pendingDelete.update { if (it?.token == token) null else it }
    }

    fun saveGoal(id: Long?, name: String, target: Money, deadline: LocalDate?) {
        viewModelScope.launch {
            val existing = id?.let { goals.get(it) }
            goals.upsert(
                Goal(
                    id = existing?.id ?: 0L,
                    name = name.trim(),
                    target = target,
                    saved = existing?.saved ?: Money.zero(target.currency),
                    deadline = deadline,
                    icon = existing?.icon ?: "other",
                ),
            )
        }
    }

    /** Adds money to a goal; a goal can pass its target, and the bar simply reads 100%. */
    fun addToGoal(id: Long, amount: Money) {
        viewModelScope.launch {
            val goal = goals.get(id) ?: return@launch
            if (goal.saved.currency != amount.currency) return@launch
            goals.upsert(goal.copy(saved = goal.saved + amount))
        }
    }

    private suspend fun build(
        core: Core,
        allTransactions: List<Transaction>,
        ledger: List<RefundCredit>,
        currency: CurrencyCode,
        snoozed: Set<String>,
    ): InsightsUiState {
        val day = today
        val monthStart = day.withDayOfMonth(1)
        val monthEnd = day.withDayOfMonth(day.lengthOfMonth())
        // The parent and its splits converted together: a budget sums splits per category, and a
        // foreign split left unconverted would be skipped while its refund is credited.
        val normalized = allTransactions.mapNotNull { tx -> exchangeRates.transactionToBaseOrNull(tx, currency) }
        // Each movement on its own date, exactly as `normalized` above converted it.
        val unconverted = sumConvertingDated(
            allTransactions.map { it.accountingAmount to it.occurredAt.toLocalDate() },
            currency,
            exchangeRates,
        ).unconverted
        val expenses = normalized.filter { it.kind == TransactionKind.EXPENSE }
        fun inRange(from: LocalDate, to: LocalDate) = expenses.filter {
            val date = it.occurredAt.toLocalDate()
            !date.isBefore(from) && !date.isAfter(to)
        }

        val thisMonth = inRange(monthStart, day)
        val trailingStart = monthStart.minusMonths(3)
        val trailing = inRange(trailingStart, monthStart.minusDays(1))

        val categoryById = core.categories.associateBy { it.id }
        // Each refund on the day it arrived, in the base currency, like every other movement.
        val credits = exchangeRates.creditsToBase(ledger, currency)
        fun creditsIn(from: LocalDate, to: LocalDate) = credits.filter { !it.on.isBefore(from) && !it.on.isAfter(to) }

        val budgetRows = core.budgets
            .filter { it.limit.currency == currency }
            .map { budget -> budgetRow(budget, expenses, credits, day) }
        val paces = budgetRows.associate { it.id to Pace(it.spent, it.limit, it.spent, it.status, it.refunds) }

        // Without any recorded expense a "streak" would be an invention, not a fact.
        val streak = if (expenses.isEmpty()) 0 else noSpendStreak(expenses, day)
        // Plans in the base currency, so their savings can add up; a plan with no rate keeps its
        // own currency and its saving is listed as left out, never dropped. Today does the same.
        val recurrings = core.recurrings.map { exchangeRates.recurringToBase(it, currency, day) }
        val recurringById = recurrings.associateBy { it.id }
        val insights = SavingsInsights.compute(
            InsightInput(
                recurrings = recurrings,
                transactionsThisMonth = thisMonth,
                transactionsTrailingThreeMonths = trailing,
                budgets = core.budgets,
                budgetPaces = paces,
                noSpendStreakDays = streak,
                rules = core.rules,
                refundsThisMonth = creditsIn(monthStart, monthEnd),
                refundsTrailingThreeMonths = creditsIn(trailingStart, monthStart.minusDays(1)),
                fullyRefundedExpenseIds = ledger.filter { it.closesExpense }.map { it.expense.id }.toSet(),
                refundedByExpense = credits.groupBy { it.expense.id }
                    .mapValues { (_, list) -> Money(list.sumOf { it.amount.minor }, currency) },
            ),
            day,
        ).filterNot { it.id in snoozed }

        val cards = insights
            .mapNotNull { insight ->
                card(
                    insight = insight,
                    recurringById = recurringById,
                    categoryById = categoryById,
                    budgetsById = budgetRows.associateBy { it.id },
                    today = day,
                )
            }
            .take(MaxCards)
        val breakdown = SavingsBreakdown.compose(insights, recurrings, currency)

        return InsightsUiState(
            loading = false,
            currency = currency,
            today = day,
            savings = breakdownUi(breakdown, recurringById, categoryById),
            insights = cards,
            budgets = budgetRows,
            goals = core.goals.map {
                GoalUi(it.id, it.name, it.saved, it.target, it.deadline)
            },
            months = monthTotals(expenses, day, months = Months, currency = currency),
            categories = categoryTotals(thisMonth, categoryById, limit = 6, currency = currency),
            categoryOptions = core.categories
                .filter { it.kind == CategoryKind.EXPENSE }
                .map { CategoryOptionUi(it.id, it.resolvedName(), it.icon) },
            unconvertedSpending = unconverted,
        )
    }

    private fun breakdownUi(
        breakdown: SavingsBreakdown,
        recurringById: Map<Long, Recurring>,
        categoryById: Map<Long, Category>,
    ): SavingsBreakdownUi {
        val actions = breakdown.lines.associate { it.insight.id to action(it.insight, recurringById, categoryById) }
        return SavingsBreakdownUi(
            total = breakdown.total,
            lines = breakdown.lines.mapNotNull { line ->
                val action = actions[line.insight.id] ?: return@mapNotNull null
                SavingsLineUi(
                    id = line.insight.id,
                    action = action,
                    saving = line.saving,
                    calculation = line.calculation,
                    status = when (val status = line.status) {
                        SavingsLineStatus.Counted -> SavingsLineStatusUi.Counted
                        SavingsLineStatus.NoRate -> SavingsLineStatusUi.NoRate
                        SavingsLineStatus.WarningOnly -> SavingsLineStatusUi.WarningOnly
                        is SavingsLineStatus.Overlapped -> {
                            val countedBy = actions[status.countedInsightId] ?: return@mapNotNull null
                            SavingsLineStatusUi.Overlapped(countedBy, status.sameAmount)
                        }
                        is SavingsLineStatus.OverlapEnded -> {
                            val countedBy = actions[status.countedInsightId] ?: return@mapNotNull null
                            SavingsLineStatusUi.OverlapEnded(countedBy)
                        }
                    },
                    estimate = (line.insight as? Insight.SmallFrequentSpend)?.estimate == true,
                )
            },
            unconverted = breakdown.unconverted,
        )
    }

    private fun action(
        insight: Insight,
        recurringById: Map<Long, Recurring>,
        categoryById: Map<Long, Category>,
    ): SavingsActionUi? {
        fun name(id: Long) = recurringById[id]?.name
        return when (insight) {
            is Insight.UnusedSubscription -> name(insight.recurringId)?.let(SavingsActionUi::Cancel)
            is Insight.TrialEnding -> name(insight.recurringId)?.let(SavingsActionUi::StopTrial)
            is Insight.AnnualPlanSaving -> name(insight.recurringId)?.let(SavingsActionUi::SwitchAnnual)
            is Insight.PriceIncrease -> name(insight.recurringId)?.let(SavingsActionUi::PriceRise)
            is Insight.OverlappingSubscriptions -> SavingsActionUi.DropOverlap(
                SavingsBreakdown.overlapTarget(insight, recurringById)?.name,
            )
            is Insight.SmallFrequentSpend -> SavingsActionUi.Habit(
                insight.merchant ?: insight.categoryId?.let { categoryById[it]?.resolvedName() },
            )
            is Insight.CategorySpike,
            is Insight.BudgetAtRisk,
            is Insight.NoSpendStreak,
            -> null
        }
    }

    private fun budgetRow(
        budget: Budget,
        expenses: List<Transaction>,
        credits: List<RefundCredit>,
        today: LocalDate,
    ): BudgetUi {
        val currency = budget.limit.currency
        val (start, end) = periodBounds(budget.period, today)
        val spent = sumExpenses(expenses, budget.categoryIds, start, today, currency)
        // A refund frees margin in the period its money arrives, for the categories it was spent in.
        val refunds = BudgetRefunds.inPeriod(credits, budget.categoryIds, start, end, currency)
        val previousStart = if (budget.period == BudgetPeriod.WEEK) start.minusWeeks(1) else start.minusMonths(1)
        val previousEnd = start.minusDays(1)
        val previousSpent = sumExpenses(expenses, budget.categoryIds, previousStart, previousEnd, currency)
        val previousRefunds = BudgetRefunds.inPeriod(credits, budget.categoryIds, previousStart, previousEnd, currency)
        val previousUnspent = BudgetRollover.unspent(budget, previousSpent, previousRefunds)
        val pace = BudgetPace.evaluate(
            budget = budget,
            spentSoFar = spent,
            periodStart = start,
            periodEnd = end,
            today = today,
            previousPeriodUnspent = previousUnspent,
            refunds = refunds,
        )
        return BudgetUi(
            id = budget.id,
            name = budget.name,
            spent = pace.spent,
            limit = pace.limit,
            expected = expectedByToday(pace.available, start, end, today),
            status = pace.status,
            period = budget.period,
            categoryIds = budget.categoryIds,
            rollover = budget.rollover,
            refunds = pace.refunds,
        )
    }

    private fun card(
        insight: dev.antomanc.tameki.core.model.insight.Insight,
        recurringById: Map<Long, Recurring>,
        categoryById: Map<Long, Category>,
        budgetsById: Map<Long, BudgetUi>,
        today: LocalDate,
    ): InsightCardUi? {
        fun categoryName(id: Long): String? = categoryById[id]?.resolvedName()
        fun recurringCategoryKey(id: Long): String =
            recurringById[id]?.categoryId?.let { categoryById[it]?.icon } ?: "other"
        return when (insight) {
            is dev.antomanc.tameki.core.model.insight.Insight.UnusedSubscription -> {
                val name = recurringById[insight.recurringId]?.name ?: return null
                InsightCardUi(
                    id = insight.id,
                    kind = InsightKind.Unused(name, insight.worth),
                    saving = insight.yearlySaving,
                    action = InsightAction.OpenSubscription(insight.recurringId),
                    categoryKey = recurringCategoryKey(insight.recurringId),
                )
            }
            is dev.antomanc.tameki.core.model.insight.Insight.OverlappingSubscriptions -> InsightCardUi(
                id = insight.id,
                kind = InsightKind.Overlap(categoryById[insight.categoryId]?.resolvedName()),
                saving = insight.yearlySaving,
                action = InsightAction.ReviewSubscriptions,
                categoryKey = categoryById[insight.categoryId]?.icon ?: "other",
            )
            is dev.antomanc.tameki.core.model.insight.Insight.AnnualPlanSaving -> {
                val recurring = recurringById[insight.recurringId] ?: return null
                val yearly = CostNormalizer.yearly(recurring)
                val percent = percentOf(insight.yearlySaving.minor, yearly.minor)
                InsightCardUi(
                    id = insight.id,
                    kind = InsightKind.AnnualPlan(recurring.name, percent),
                    saving = insight.yearlySaving,
                    action = InsightAction.OpenSubscription(insight.recurringId),
                    categoryKey = recurringCategoryKey(insight.recurringId),
                )
            }
            is dev.antomanc.tameki.core.model.insight.Insight.PriceIncrease -> {
                val name = recurringById[insight.recurringId]?.name ?: return null
                InsightCardUi(
                    id = insight.id,
                    kind = InsightKind.PriceIncrease(name, insight.old, insight.new),
                    saving = null,
                    yearlyIncrease = insight.yearlySaving,
                    action = InsightAction.OpenSubscription(insight.recurringId),
                    categoryKey = recurringCategoryKey(insight.recurringId),
                )
            }
            is dev.antomanc.tameki.core.model.insight.Insight.TrialEnding -> {
                val name = recurringById[insight.recurringId]?.name ?: return null
                InsightCardUi(
                    id = insight.id,
                    kind = InsightKind.TrialEnding(
                        name = name,
                        daysLeft = ChronoUnit.DAYS.between(today, insight.endsOn).toInt(),
                    ),
                    saving = insight.yearlySaving,
                    action = InsightAction.OpenSubscription(insight.recurringId),
                    categoryKey = recurringCategoryKey(insight.recurringId),
                )
            }
            is dev.antomanc.tameki.core.model.insight.Insight.CategorySpike -> InsightCardUi(
                id = insight.id,
                kind = InsightKind.CategorySpike(
                    categoryName = categoryName(insight.categoryId) ?: return null,
                    percent = percentOf(insight.thisMonth.minor - insight.average.minor, insight.average.minor),
                    thisMonth = insight.thisMonth,
                    average = insight.average,
                ),
                saving = insight.yearlySaving,
                action = InsightAction.OpenCategory(insight.categoryId),
                categoryKey = categoryById[insight.categoryId]?.icon ?: "other",
            )
            is dev.antomanc.tameki.core.model.insight.Insight.SmallFrequentSpend -> {
                val categoryId = insight.categoryId
                InsightCardUi(
                    id = insight.id,
                    kind = InsightKind.SmallFrequent(
                        label = insight.merchant ?: categoryId?.let { categoryName(it) },
                        count = insight.count,
                        monthly = insight.monthly,
                    ),
                    saving = insight.yearlySaving,
                    action = categoryId
                        ?.let { InsightAction.OpenCategory(it) }
                        ?: InsightAction.OpenActivity,
                    categoryKey = categoryId?.let { categoryById[it]?.icon } ?: "other",
                )
            }
            is dev.antomanc.tameki.core.model.insight.Insight.BudgetAtRisk -> {
                val budget = budgetsById[insight.budgetId] ?: return null
                InsightCardUi(
                    id = insight.id,
                    kind = InsightKind.BudgetAtRisk(
                        budgetName = budget.name,
                        spent = budget.spent,
                        limit = budget.limit,
                        expected = budget.expected,
                    ),
                    saving = null,
                    action = InsightAction.SetBudget(insight.budgetId),
                    categoryKey = "other",
                )
            }
            is dev.antomanc.tameki.core.model.insight.Insight.NoSpendStreak -> InsightCardUi(
                id = insight.id,
                kind = InsightKind.NoSpendStreak(insight.days),
                saving = null,
                action = InsightAction.OpenActivity,
            )
        }
    }

    private companion object {
        const val MaxCards = 6
        const val Months = 6
    }
}
