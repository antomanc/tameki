package dev.antomanc.tameki.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.account.AccountBalanceCalculator
import dev.antomanc.tameki.core.model.account.AccountsTotalCalculator
import dev.antomanc.tameki.core.model.budget.AvailableToSpendCalculator
import dev.antomanc.tameki.core.model.budget.BudgetRefunds
import dev.antomanc.tameki.core.model.budget.PreviousPeriod
import dev.antomanc.tameki.core.model.coroutines.CombinedStateFlow
import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.Budget
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.Worth
import dev.antomanc.tameki.core.model.insight.InsightInput
import dev.antomanc.tameki.core.model.insight.InsightRules
import dev.antomanc.tameki.core.model.insight.SavingsInsights
import dev.antomanc.tameki.core.model.money.baseWithRateUpdates
import dev.antomanc.tameki.core.model.money.creditsToBase
import dev.antomanc.tameki.core.model.refund.RefundLedger
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.money.sumConvertingDated
import dev.antomanc.tameki.core.model.money.recurringToBase
import dev.antomanc.tameki.core.model.money.postedOnAccount
import dev.antomanc.tameki.core.model.money.toBaseOrNull
import dev.antomanc.tameki.core.model.money.transactionToBaseOrNull
import dev.antomanc.tameki.core.model.privacy.BalanceReveal
import dev.antomanc.tameki.core.model.recurring.RecurrenceCalculator
import dev.antomanc.tameki.core.model.recurring.asCharged
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.BudgetRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.InboxRepository
import dev.antomanc.tameki.core.model.repository.InsightSnoozeRepository
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.repository.SettingsRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import dev.antomanc.tameki.core.ui.brand.BrandCatalog
import dev.antomanc.tameki.core.ui.components.RecurringFlag
import dev.antomanc.tameki.core.ui.components.RefundBadge
import dev.antomanc.tameki.core.ui.format.RelativeDates
import dev.antomanc.tameki.core.ui.format.TimeOfDay
import dev.antomanc.tameki.core.ui.format.TransactionTitle
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val transactions: TransactionRepository,
    private val recurrings: RecurringRepository,
    private val budgets: BudgetRepository,
    private val categories: CategoryRepository,
    private val accounts: AccountRepository,
    private val inbox: InboxRepository,
    private val snoozes: InsightSnoozeRepository,
    private val settings: SettingsRepository,
    private val exchangeRates: ExchangeRates,
    private val clock: Clock,
    private val balanceReveal: BalanceReveal,
    private val brandCatalog: BrandCatalog = BrandCatalog(emptyList()),
) : ViewModel() {

    private val today: LocalDate get() = LocalDate.now(clock)

    private data class Core(
        val budgets: List<Budget>,
        val recurrings: List<Recurring>,
        val categories: List<Category>,
        val pending: List<InboxItem>,
        val rules: InsightRules,
        val dismissedInsights: Set<String>,
    )

    // The hero never waits for the network: conversions answer from the cache, missing rates load
    // in the background, and the base flow below re-emits when they land.
    private val content: Flow<HomeUiState> = combine(
        exchangeRates.baseWithRateUpdates(settings.observeBaseCurrency()),
        combine(
            combine(
                budgets.observeAll(),
                recurrings.observeAll(),
                categories.observeAll(),
            ) { b, r, c -> Triple(b, r, c) },
            combine(
                inbox.observe(InboxStatus.PENDING),
                settings.observeInsightRules(),
                snoozes.observeSnoozed(today),
            ) { p, rules, dismissed -> Triple(p, rules, dismissed) },
        ) { catalog, extras ->
            Core(
                budgets = catalog.first,
                // An ending plan's only upcoming charge is its final one, at that charge's amount.
                recurrings = catalog.second.map { it.asCharged() },
                categories = catalog.third,
                pending = extras.first,
                rules = extras.second,
                dismissedInsights = extras.third,
            )
        },
        settings.observeBaseCurrency().flatMapLatest { monthTransactions() },
        recentTransactions(),
        accounts.observeAll(),
    ) { base, core, monthTx, recentTx, accountList ->
        Quad(base, core, monthTx, recentTx, accountList)
    }.mapLatest { (base, core, monthTx, recentTx, accountList) ->
        val day = today
        val normalizedMonth = normalizeTransactions(monthTx, base)
        // Three full months before this one: the denominator for a category spike. Passing this
        // month's own rows made every average equal today's spend, so no spike could ever fire.
        val trailingStart = day.withDayOfMonth(1).minusMonths(3)
        val trailingEnd = day.withDayOfMonth(1).minusDays(1)
        val normalizedTrailing = normalizeTransactions(
            recentTx.filter {
                val date = it.occurredAt.toLocalDate()
                !date.isBefore(trailingStart) && !date.isAfter(trailingEnd)
            },
            base,
        )
        val normalizedRecurring = normalizeRecurrings(core.recurrings, base, day)
        // Rows keep their original amount; these maps only add the base-currency value beside it.
        // A missing rate stays missing: no row invents a converted figure.
        val shown = recentTx.take(RECENT_ROWS)
        // Only the rows Today lists: converting the whole history for five rows was wasted work.
        val accountCurrencies = accountList.associate { it.id to it.currency }
        val recentConverted = shown.mapNotNull { tx ->
            val currency = accountCurrencies[tx.accountId]?.takeIf { it != tx.amount.currency } ?: base
            if (tx.chargedAmount != null || tx.amount.currency == currency) return@mapNotNull null
            exchangeRates.toBaseOrNull(tx.amount, currency, tx.occurredAt.toLocalDate())
                ?.let { tx.id to it }
        }.toMap()
        val recurringConverted = core.recurrings.mapNotNull { recurring ->
            if (recurring.amount.currency == base) return@mapNotNull null
            exchangeRates.toBaseOrNull(recurring.amount, base, day)?.let { recurring.id to it }
        }.toMap()
        val unconverted = collectUnconverted(monthTx, core.recurrings, base, day)
        // Refunds read the journal Today already holds for the balances: the expense they give
        // back may be from an earlier month. Nothing dated after today is credited yet.
        val ledger = RefundLedger.credits(recentTx, asOf = day)
        val credits = exchangeRates.creditsToBase(ledger, base)
        val monthStart = day.withDayOfMonth(1)
        val monthEnd = day.withDayOfMonth(day.lengthOfMonth())
        // The previous month, for a rollover budget: the same figure Save carries in.
        val previousStart = monthStart.minusMonths(1)
        val previousEnd = monthStart.minusDays(1)
        val previousSpent = normalizeTransactions(
            recentTx.filter {
                it.kind == TransactionKind.EXPENSE && it.occurredAt.toLocalDate().let { d -> !d.isBefore(previousStart) && !d.isAfter(previousEnd) }
            },
            base,
        ).fold(Money.zero(base)) { acc, tx -> if (tx.amount.currency == base) acc + tx.amount else acc }
        val hero = AvailableToSpendCalculator.compute(
            budgets = core.budgets,
            transactionsThisMonth = normalizedMonth,
            recurrings = normalizedRecurring,
            today = day,
            baseCurrency = base,
            refundsThisMonth = BudgetRefunds.inPeriod(credits, emptySet(), monthStart, monthEnd, base),
            previousMonth = PreviousPeriod(
                spent = previousSpent,
                refunds = BudgetRefunds.inPeriod(credits, emptySet(), previousStart, previousEnd, base),
            ),
        )
        // The pace reads what may be spent: the pool plus the margin refunds freed.
        val pool = (hero.budgetLimit ?: hero.incomeThisMonth.takeIf { !it.isZero })
            ?.let { it + hero.refundsThisMonth }
        val expected = pool?.let { AvailableToSpendCalculator.expectedByToday(it, day) }
        val renewals = nextSevenDays(core.recurrings, day, recurringConverted)
        val insights = SavingsInsights.compute(
            InsightInput(
                recurrings = normalizedRecurring,
                transactionsThisMonth = normalizedMonth,
                transactionsTrailingThreeMonths = normalizedTrailing,
                budgets = core.budgets,
                rules = core.rules,
                refundsThisMonth = credits.filter { !it.on.isBefore(monthStart) && !it.on.isAfter(monthEnd) },
                refundsTrailingThreeMonths = credits.filter { !it.on.isBefore(trailingStart) && !it.on.isAfter(trailingEnd) },
                fullyRefundedExpenseIds = ledger.filter { it.closesExpense }.map { it.expense.id }.toSet(),
                refundedByExpense = credits.groupBy { it.expense.id }
                    .mapValues { (_, list) -> Money(list.sumOf { it.amount.minor }, base) },
            ),
            day,
        ).filterNot { it.id in core.dismissedInsights }
        val catById = core.categories.associateBy { it.id }
        val recById = core.recurrings.associateBy { it.id }
        val accById = accountList.associateBy { it.id }
        val byId = recentTx.associateBy { it.id }
        val top = insights.firstOrNull()?.let { insight ->
            InsightPresentation.present(
                insight = insight,
                recurringName = { id -> recById[id]?.name },
                categoryName = { id -> catById[id]?.resolvedName() },
            )
        }
        val accountPostings = recentTx.mapNotNull { tx ->
            if (tx.occurredAt.toLocalDate() > day) return@mapNotNull null
            exchangeRates.postedOnAccount(tx, accountCurrencies[tx.accountId])
        }
        val balances = AccountBalanceCalculator.compute(accountList, accountPostings, through = day)
        val accountBalances = balances.map { HomeAccountBalance(account = it.account, balance = it.balance) }
        // Today's rate, like the hero's upcoming charges: a balance is what the money is worth now.
        val accountsTotal = AccountsTotalCalculator.compute(balances, base, day, exchangeRates)
        HomeUiState(
            loading = false,
            baseCurrency = base,
            hero = hero,
            expectedByToday = expected,
            unconverted = unconverted,
            accountBalances = accountBalances,
            accountsTotal = accountsTotal,
            renewals = renewals.take(3),
            hasMoreRenewals = renewals.size > 3,
            topInsight = top,
            pendingInboxCount = core.pending.size,
            recent = shown.map { tx ->
                val cat = tx.categoryId?.let { catById[it] }
                HomeTransaction(
                    transaction = tx,
                    title = TransactionTitle.of(
                        merchant = tx.merchant,
                        category = cat,
                        account = null,
                        note = tx.note,
                        occurredAt = tx.occurredAt,
                    ),
                    categoryKey = cat?.icon ?: "other",
                    // Same quiet meta as Activity: which account paid, and when.
                    meta = listOfNotNull(
                        accById[tx.accountId]?.resolvedName()?.takeIf { it.isNotBlank() },
                        TimeOfDay.short(tx.occurredAt),
                    ).joinToString(" · "),
                    income = tx.kind == TransactionKind.INCOME,
                    converted = recentConverted[tx.id],
                    // A linked refund says so, and what it gives back: it is not plain income.
                    refund = tx.refundOf?.takeIf { tx.kind == TransactionKind.INCOME }?.let { target ->
                        val expense = byId[target]?.takeIf { it.kind == TransactionKind.EXPENSE }
                        RefundBadge(
                            expense?.let {
                                TransactionTitle.of(
                                    merchant = it.merchant,
                                    category = it.categoryId?.let(catById::get),
                                    account = null,
                                    note = it.note,
                                    occurredAt = it.occurredAt,
                                )
                            },
                        )
                    },
                )
            },
        )
    }

    /**
     * (option on, balances hidden). Kept apart from [content] so revealing or masking never
     * recomputes the summary, and shared eagerly (a DataStore key and an in-memory flag) so it is
     * current the moment Today is drawn again, even after the summary stopped collecting. Masked
     * until the setting has been read, so a cold start cannot paint figures first.
     */
    private val privacy: StateFlow<Pair<Boolean, Boolean>> = combine(
        settings.observeHideBalancesOnOpen(),
        balanceReveal.revealed,
    ) { hideOnOpen, revealed -> hideOnOpen to BalanceReveal.hidden(hideOnOpen, revealed) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialValue = false to true)

    private val summary: StateFlow<HomeUiState> = content.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    // Combined on read, not cached: a summary replayed after Today was away still gets today's
    // masking. A cached combine replayed the revealed figures for a frame after a re-mask.
    val uiState: StateFlow<HomeUiState> = CombinedStateFlow(summary, privacy) { state, (hideOnOpen, hidden) ->
        state.copy(hideBalancesOnOpen = hideOnOpen, balancesHidden = hidden)
    }

    /** «Aggiorna cambio» beside a partial total: the hero follows through [ExchangeRates.updates]. */
    fun refreshRates() {
        viewModelScope.launch { runCatchingCancellable { exchangeRates.refreshRemoteRates() } }
    }

    /** The eye beside the hero: reveals or masks every balance on Today together. */
    fun toggleBalances() = balanceReveal.toggle()

    /**
     * Puts the card away for thirty days — the same snooze the Save tab uses — so the next-best
     * insight can take its place without resurrecting one the user already dismissed, and the
     * choice survives process death and tab switches.
     */
    fun dismissInsight() {
        val id = uiState.value.topInsight?.insight?.id ?: return
        viewModelScope.launch { snoozes.snooze(id, today.plusDays(30)) }
    }

    private data class Quad(
        val base: CurrencyCode,
        val core: Core,
        val monthTx: List<Transaction>,
        val recentTx: List<Transaction>,
        val accounts: List<Account>,
    )

    /** Each movement in [base] on its own day, its splits with it (the Save tab converts the same way). */
    private suspend fun normalizeTransactions(
        list: List<Transaction>,
        base: CurrencyCode,
    ): List<Transaction> = list.mapNotNull { tx -> exchangeRates.transactionToBaseOrNull(tx, base) }

    /**
     * The conversion the Save tab uses, so a plan shows the same figures on both screens. A plan
     * without a rate keeps its own currency: the hero skips it (and lists it as unconverted), the
     * insights still see it.
     */
    private suspend fun normalizeRecurrings(
        list: List<Recurring>,
        base: CurrencyCode,
        day: LocalDate,
    ): List<Recurring> = list.map { exchangeRates.recurringToBase(it, base, day) }

    private suspend fun collectUnconverted(
        monthTx: List<Transaction>,
        recurrings: List<Recurring>,
        base: CurrencyCode,
        day: LocalDate,
    ): List<Money> {
        // The same dates the hero converts with: a movement on its own day, a plan on today.
        val amounts = buildList {
            monthTx.forEach { add(it.accountingAmount to it.occurredAt.toLocalDate()) }
            recurrings.forEach { add(it.amount to day) }
        }
        return sumConvertingDated(amounts, base, exchangeRates).unconverted
    }

    private fun monthTransactions(): Flow<List<Transaction>> {
        val day = today
        return transactions.observe(
            TransactionFilter(from = day.withDayOfMonth(1), to = day.withDayOfMonth(day.lengthOfMonth())),
        )
    }

    private fun recentTransactions(): Flow<List<Transaction>> = transactions.observe(TransactionFilter())

    private companion object {
        const val RECENT_ROWS = 5
    }

    private fun nextSevenDays(
        list: List<Recurring>,
        day: LocalDate,
        converted: Map<Long, Money>,
    ): List<HomeRenewal> {
        val end = day.plusDays(7)
        val rows = mutableListOf<Pair<LocalDate, Recurring>>()
        for (r in list) {
            if (r.status != RecurringStatus.ACTIVE && r.status != RecurringStatus.TRIAL) continue
            val dates = RecurrenceCalculator.occurrencesBetween(r, day, end)
            for (d in dates) {
                if (!d.isBefore(day)) rows += d to r
            }
        }
        return rows
            .sortedWith(compareBy({ it.first }, { it.second.name }))
            .map { (date, r) ->
                HomeRenewal(
                    recurring = r,
                    relativeDate = relative(day, date),
                    flags = flagsFor(r, day),
                    brandColor = brandCatalog.find(r.brandKey)?.accent,
                    converted = converted[r.id],
                )
            }
            .distinctBy { it.recurring.id }
    }

    private fun relative(today: LocalDate, date: LocalDate): String =
        RelativeDates.inDays(ChronoUnit.DAYS.between(today, date).toInt())

    private fun flagsFor(r: Recurring, today: LocalDate): Set<RecurringFlag> {
        val out = mutableSetOf<RecurringFlag>()
        val trial = r.trialEndsOn
        if (r.status == RecurringStatus.TRIAL && r.endsOn == null && trial != null) {
            val left = ChronoUnit.DAYS.between(today, trial)
            if (left in 0..7) out += RecurringFlag.TRIAL_ENDING
        }
        // A plan already cancelled with one charge left: its price or worth asks nothing more.
        if (r.endsOn != null) return out
        if (r.priceHistory.size >= 2) {
            val last = r.priceHistory.maxBy { it.since }
            val prev = r.priceHistory.filter { it.since.isBefore(last.since) }.maxByOrNull { it.since }
            if (prev != null && last.amount.minor > prev.amount.minor) out += RecurringFlag.PRICE_UP
        }
        when (r.worth) {
            Worth.RARELY -> out += RecurringFlag.RARELY_USED
            Worth.UNUSED -> out += RecurringFlag.UNUSED
            Worth.LOVE, Worth.OK, null -> Unit
        }
        return out
    }
}
