package dev.antomanc.tameki.feature.subscriptions

import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.model.recurring.RecurrenceCalculator
import dev.antomanc.tameki.core.model.recurring.RecurringLifecycle
import dev.antomanc.tameki.core.model.recurring.asCharged
import dev.antomanc.tameki.core.model.recurring.isEnding
import dev.antomanc.tameki.core.model.recurring.isRunning
import dev.antomanc.tameki.core.model.recurring.upcoming
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Worth
import dev.antomanc.tameki.core.model.money.baseWithRateUpdates
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.money.sumConverting
import dev.antomanc.tameki.core.model.money.toBaseOrNull
import dev.antomanc.tameki.core.model.recurring.CostNormalizer
import dev.antomanc.tameki.core.model.recurring.SubscriptionReview
import dev.antomanc.tameki.core.model.recurring.RecurringDetector
import dev.antomanc.tameki.core.model.recurring.RecurringSuggestionScans
import dev.antomanc.tameki.core.model.recurring.SuggestionScan
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.repository.RecurringSuggestionRepository
import dev.antomanc.tameki.core.model.repository.SettingsRepository
import dev.antomanc.tameki.core.ui.components.RecurringFlag
import java.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import dev.antomanc.tameki.core.model.repository.AccountRepository
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** Which total the hero figure shows; tapping the figure switches it. */
enum class CostPeriod { MONTH, YEAR }

/** The three statuses the list can show; [ACTIVE] includes trials, which are still running. */
enum class StatusFilter { ACTIVE, PAUSED, CANCELLED }

/** One day of the 30-day strip: a dot when something renews, a marker when it is tapped. */
data class StripDay(
    val date: LocalDate,
    val hasRenewal: Boolean,
    val isToday: Boolean,
    val isSelected: Boolean,
)

/** A recurring payment ready to be drawn: no formatting, every string is localised in the UI. */
data class RecurringRowUi(
    val id: Long,
    val name: String,
    val brandKey: String?,
    /** The plan's own amount, in its own currency: the row never hides what is charged. */
    val amount: Money,
    val yearly: Money,
    val cycle: Cycle,
    val nextDate: LocalDate,
    val type: RecurringType,
    val status: RecurringStatus,
    val categoryKey: String?,
    val flags: Set<RecurringFlag>,
    /** The same amount in the base currency, when [amount] is foreign and a rate exists. */
    val converted: Money? = null,
    /** The final charge of a plan cancelled with one charge left; null for every other plan. */
    val endsOn: LocalDate? = null,
)

/**
 * A monthly payment the journal suggests: what the «Possible recurring» card shows. [charges] are
 * the dates of the charges that justify it, oldest first.
 */
data class SuggestionUi(
    val key: String,
    val name: String,
    val amount: Money,
    val charges: List<LocalDate>,
    val accountName: String? = null,
    val revision: String = "",
)

/**
 * The whole Recurring tab in one immutable value: the hero total (monthly or yearly), the counts
 * per type, the 30-day strip, the filters and the rows sorted by next charge.
 */
data class SubscriptionsUiState(
    val loading: Boolean = true,
    val currency: CurrencyCode = CurrencyCode("EUR"),
    val today: LocalDate = LocalDate.of(1970, 1, 1),
    val period: CostPeriod = CostPeriod.MONTH,
    val totalMonthly: Money = Money.zero(CurrencyCode("EUR")),
    val totalYearly: Money = Money.zero(CurrencyCode("EUR")),
    val subscriptionCount: Int = 0,
    val billCount: Int = 0,
    val incomeCount: Int = 0,
    val days: List<StripDay> = emptyList(),
    val typeFilter: RecurringType? = null,
    val statusFilter: StatusFilter = StatusFilter.ACTIVE,
    val rows: List<RecurringRowUi> = emptyList(),
    val isEmpty: Boolean = false,
    val canReview: Boolean = false,
    val unconverted: List<Money> = emptyList(),
    /** Monthly payments found in the journal that no plan covers yet, newest first. */
    val suggestions: List<SuggestionUi> = emptyList(),
    /** Raised by each dismissal so its Undo snackbar shows once; null when none is pending. */
    val dismissToken: Long? = null,
) {
    /** The figure the hero shows for the current [period]. */
    val total: Money get() = if (period == CostPeriod.YEAR) totalYearly else totalMonthly
}

/**
 * Recurring tab: normalised totals, counts, the calendar strip and the list. Filtering is app
 * state, so it lives here next to the repository flows; all the money math is delegated to
 * [CostNormalizer] and every date comes from the injected [Clock].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SubscriptionsViewModel(
    private val recurrings: RecurringRepository,
    settings: SettingsRepository,
    private val exchangeRates: ExchangeRates,
    private val suggestions: RecurringSuggestionRepository,
    private val suggestionScans: RecurringSuggestionScans,
    private val clock: Clock,
    private val accounts: AccountRepository,
) : ViewModel() {
    /** A dismissal the snackbar can still undo. */
    private data class PendingDismiss(val token: Long, val key: String)

    private val pendingDismiss = MutableStateFlow<PendingDismiss?>(null)
    private var nextToken = 0L

    private data class Filters(
        val period: CostPeriod = CostPeriod.MONTH,
        val type: RecurringType? = null,
        val status: StatusFilter = StatusFilter.ACTIVE,
        val day: LocalDate? = null,
    )

    private val filters = MutableStateFlow(Filters())

    private val openings = MutableStateFlow(0L)
    private val dismissalMutex = Mutex()

    fun onRecurringOpened() {
        openings.update { it + 1 }
        suggestionScans.onRecurringOpened()
    }

    private val validatedScan = combine(suggestions.observeScan(), openings) { scan, _ -> scan }
        .mapLatest { scan ->
            scan?.copy(candidates = runCatchingCancellable {
                suggestions.validate(scan.candidates, LocalDate.now(clock))
            }.getOrDefault(emptyList()))
        }

    private val suggestionInputs = combine(
        validatedScan,
        suggestions.observeDismissed(),
        pendingDismiss,
    ) { scan, dismissed, pending -> Triple(scan, dismissed, pending) }

    // Rates load in the background when a conversion needs them; the list re-runs when they land.
    val uiState: StateFlow<SubscriptionsUiState> = combine(
        recurrings.observeAll(),
        exchangeRates.baseWithRateUpdates(settings.observeBaseCurrency()),
        filters,
        suggestionInputs,
    ) { all, currency, filter, (scan, dismissed, pending) ->
        Inputs(all, currency, filter, scan, dismissed, pending)
    }.mapLatest { input ->
        val today = LocalDate.now(clock)
        val found = RecurringDetector.visible(input.scan?.candidates.orEmpty(), input.all, input.dismissed, today)
        val byMerchant = found.groupBy(RecurringDetector::merchantIdentity)
        build(input.all, input.currency, input.filter).copy(
            suggestions = found.map { candidate ->
                val peers = byMerchant[RecurringDetector.merchantIdentity(candidate)].orEmpty()
                val accountName = if (peers.any { it.accountId != candidate.accountId }) {
                    accounts.get(candidate.accountId)?.resolvedName()
                } else {
                    null
                }
                SuggestionUi(
                    key = candidate.key,
                    name = candidate.name,
                    amount = candidate.amount,
                    charges = candidate.charges.map { it.date },
                    accountName = accountName,
                    revision = candidate.revision,
                )
            },
            dismissToken = input.pending?.token,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SubscriptionsUiState(),
    )

    /** «Ignore» on a suggestion: hidden for good, unless the same merchant shows a new pattern. */
    fun dismissSuggestion(key: String) {
        viewModelScope.launch {
            dismissalMutex.withLock {
                if (runCatchingCancellable { suggestions.dismiss(key, LocalDate.now(clock)) }.isSuccess) {
                    pendingDismiss.value = PendingDismiss(++nextToken, key)
                }
            }
        }
    }

    fun undoDismiss(token: Long) {
        val pending = pendingDismiss.value?.takeIf { it.token == token } ?: return
        acknowledgeDismiss(token)
        viewModelScope.launch {
            dismissalMutex.withLock {
                runCatchingCancellable { suggestions.undismiss(pending.key) }
            }
        }
    }

    fun acknowledgeDismiss(token: Long) {
        pendingDismiss.update { if (it?.token == token) null else it }
    }

    fun togglePeriod() = filters.update {
        it.copy(period = if (it.period == CostPeriod.MONTH) CostPeriod.YEAR else CostPeriod.MONTH)
    }

    fun selectDay(date: LocalDate) = filters.update {
        it.copy(day = if (it.day == date) null else date)
    }

    fun setTypeFilter(type: RecurringType?) = filters.update {
        it.copy(type = if (it.type == type) null else type)
    }

    fun setStatusFilter(status: StatusFilter) = filters.update { it.copy(status = status) }

    /** «Aggiorna cambio» beside a partial total: the totals follow through [ExchangeRates.updates]. */
    fun refreshRates() {
        viewModelScope.launch { runCatchingCancellable { exchangeRates.refreshRemoteRates() } }
    }

    /** A filtered-empty list must offer the way out: reset every facet, keep the chosen period. */
    fun clearFilters() = filters.update {
        it.copy(type = null, status = StatusFilter.ACTIVE, day = null)
    }

    private suspend fun build(
        all: List<Recurring>,
        currency: CurrencyCode,
        filter: Filters,
    ): SubscriptionsUiState {
        val today = LocalDate.now(clock)
        // Dates as of today: a plan nobody logs still renews on the calendar. An ending plan's row
        // shows the final charge it still has, at that charge's amount.
        val mine = all.map { RecurringLifecycle.settle(it, today).asCharged() }
        // Every plan stays a row; only the totals need a rate. A plan with no known rate is
        // listed with its own currency and reported as unconverted, never silently dropped.
        val converted = mine.associate { r ->
            r.id to (exchangeRates.toBaseOrNull(r.amount, currency, today)?.let { r.copy(amount = it) })
        }
        val running = mine.filter { it.isRunning }
        // A plan cancelled with one charge left still has that charge on the calendar, but it is
        // no longer a monthly cost: the total drops the moment the user confirms the cancellation.
        val ongoing = running.filter { !it.isEnding }
        val costs = ongoing.filter { it.type != RecurringType.INCOME }
        val unconverted = sumConverting(costs.map { it.amount }, currency, today, exchangeRates).unconverted
        val convertedCosts = costs.mapNotNull { converted[it.id] }
        val totalMonthly = convertedCosts.fold(Money.zero(currency)) { acc, r -> acc + CostNormalizer.monthly(r) }
        val totalYearly = convertedCosts.fold(Money.zero(currency)) { acc, r -> acc + CostNormalizer.yearly(r) }

        val horizon = today.plusDays(StripDays.toLong() - 1)
        // Every renewal in the window, not just the next one: a weekly plan has four dots.
        val renewalsByPlan = running.associate { r ->
            r.id to RecurrenceCalculator.upcoming(r, today, horizon).toSet()
        }
        val renewalDates = renewalsByPlan.values.flatten().toSet()
        // A day picked yesterday is no longer on the strip: drop it rather than filter to nothing.
        val day = filter.day?.takeIf { !it.isBefore(today) }
        val days = (0 until StripDays).map { offset ->
            val date = today.plusDays(offset.toLong())
            StripDay(
                date = date,
                hasRenewal = date in renewalDates,
                isToday = offset == 0,
                isSelected = day == date,
            )
        }

        val visible = mine
            .filter { matchesStatus(it, filter.status) }
            .filter { filter.type == null || it.type == filter.type }
            .filter { day == null || day in renewalsByPlan[it.id].orEmpty() }
            .sortedWith(compareBy({ it.nextDate }, { it.name.lowercase() }))

        return SubscriptionsUiState(
            loading = false,
            currency = currency,
            today = today,
            period = filter.period,
            totalMonthly = totalMonthly,
            totalYearly = totalYearly,
            subscriptionCount = ongoing.count { it.type == RecurringType.SUBSCRIPTION },
            billCount = ongoing.count { it.type == RecurringType.BILL },
            incomeCount = ongoing.count { it.type == RecurringType.INCOME },
            days = days,
            typeFilter = filter.type,
            statusFilter = filter.status,
            rows = visible.map { plan -> row(converted[plan.id], plan, currency, today) },
            isEmpty = mine.isEmpty(),
            canReview = running.any { SubscriptionReview.isDue(it, today) },
            unconverted = unconverted,
        )
    }

    private fun matchesStatus(recurring: Recurring, status: StatusFilter): Boolean =
        when (status) {
            StatusFilter.ACTIVE -> recurring.isRunning
            StatusFilter.PAUSED -> recurring.status == RecurringStatus.PAUSED
            StatusFilter.CANCELLED -> recurring.status == RecurringStatus.CANCELLED
        }

    private fun row(
        convertedRecurring: Recurring?,
        original: Recurring,
        base: CurrencyCode,
        today: LocalDate,
    ): RecurringRowUi = RecurringRowUi(
        id = original.id,
        name = original.name,
        brandKey = original.brandKey,
        amount = original.amount,
        converted = convertedRecurring?.amount?.takeIf { original.amount.currency != base },
        // The yearly figure is a base-currency comparison, so it uses the converted copy; with no
        // rate it stays in the plan's own currency.
        yearly = CostNormalizer.yearly(convertedRecurring ?: original),
        cycle = original.cycle,
        nextDate = original.nextDate,
        type = original.type,
        status = original.status,
        categoryKey = null,
        // A cancelled plan's worth or trial flags would nag about a decision already taken.
        flags = if (original.isEnding) emptySet() else flagsOf(original, today),
        endsOn = original.endsOn.takeIf { original.isEnding },
    )

    private fun flagsOf(recurring: Recurring, today: LocalDate): Set<RecurringFlag> {
        val flags = mutableSetOf<RecurringFlag>()
        when (recurring.worth) {
            Worth.RARELY -> flags += RecurringFlag.RARELY_USED
            Worth.UNUSED -> flags += RecurringFlag.UNUSED
            Worth.LOVE, Worth.OK, null -> Unit
        }
        if (recurring.status == RecurringStatus.TRIAL) {
            val trial = recurring.trialEndsOn
            if (trial != null) {
                val daysLeft = java.time.temporal.ChronoUnit.DAYS.between(today, trial)
                if (daysLeft in 0..7) flags += RecurringFlag.TRIAL_ENDING
            }
        }
        if (recentPriceIncrease(recurring, today)) flags += RecurringFlag.PRICE_UP
        return flags
    }

    /** A price that went up in the last 90 days: the same window the insights use. */
    private fun recentPriceIncrease(recurring: Recurring, today: LocalDate): Boolean {
        val history = recurring.priceHistory.sortedBy { it.since }
        if (history.size < 2) return false
        val latest = history.last()
        val previous = history[history.lastIndex - 1]
        if (latest.amount.currency != previous.amount.currency) return false
        if (latest.amount.minor <= previous.amount.minor) return false
        val age = ChronoUnit.DAYS.between(latest.since, today)
        return age in 0..90
    }

    private data class Inputs(
        val all: List<Recurring>,
        val currency: CurrencyCode,
        val filter: Filters,
        val scan: SuggestionScan?,
        val dismissed: Set<String>,
        val pending: PendingDismiss?,
    )

    private companion object {
        const val StripDays = 30
    }
}
