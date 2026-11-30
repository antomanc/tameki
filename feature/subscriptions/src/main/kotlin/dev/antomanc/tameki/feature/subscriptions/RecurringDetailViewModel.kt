package dev.antomanc.tameki.feature.subscriptions

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.PricePoint
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Worth
import dev.antomanc.tameki.core.model.recurring.CostNormalizer
import dev.antomanc.tameki.core.model.recurring.RecurrenceCalculator
import dev.antomanc.tameki.core.model.recurring.RecurringLifecycle
import dev.antomanc.tameki.core.model.recurring.amountOn
import dev.antomanc.tameki.core.model.recurring.nextRenewals
import dev.antomanc.tameki.core.model.recurring.isRunning
import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.AutoLogger
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.repository.ReminderScheduler
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One step of the price history, ready to be drawn. */
data class PricePointUi(val amount: Money, val since: LocalDate)

/**
 * Everything the detail screen shows: the plan cost and the user's share, the price history, the
 * next three charges and the actions available for the current status.
 */
/**
 * Where the detail screen is. Loading → Loaded or Missing; Loaded → Deleting → Deleted (the route
 * leaves). A row that disappears while Deleting is the delete landing, never "not found".
 */
enum class DetailPhase { Loading, Loaded, Missing, Deleting, Deleted }

data class RecurringDetailUiState(
    val phase: DetailPhase = DetailPhase.Loading,
    val id: Long = 0,
    val name: String = "",
    val brandKey: String? = null,
    val type: RecurringType = RecurringType.SUBSCRIPTION,
    val status: RecurringStatus = RecurringStatus.ACTIVE,
    /** The cancel its snackbar can still undo, or null. A new token is a new snackbar. */
    val undoToken: Long? = null,
    val amount: Money = Money.zero(CurrencyCode("EUR")),
    val cycle: Cycle = Cycle(1, CycleUnit.MONTH),
    val monthly: Money = Money.zero(CurrencyCode("EUR")),
    val yearly: Money = Money.zero(CurrencyCode("EUR")),
    val yourMonthly: Money = Money.zero(CurrencyCode("EUR")),
    val yourYearly: Money = Money.zero(CurrencyCode("EUR")),
    val sharedWith: Int = 1,
    val priceHistory: List<PricePointUi> = emptyList(),
    val nextDates: List<LocalDate> = emptyList(),
    val trialEndsOn: LocalDate? = null,
    val cancelUrl: String? = null,
    val worth: Worth? = null,
    val accountName: String? = null,
    val categoryName: String? = null,
    val note: String? = null,
    val today: LocalDate = LocalDate.of(1970, 1, 1),
    /** The final charge of a plan cancelled with one charge left; null for every other plan. */
    val endsOn: LocalDate? = null,
    /** What that final charge costs; null for every plan without one. */
    val finalCharge: Money? = null,
    /** The «Did you cancel?» sheet, or null when it is closed. */
    val cancelSheet: CancelSheetUi? = null,
) {
    val isPaused: Boolean get() = status == RecurringStatus.PAUSED
    val isCancelled: Boolean get() = status == RecurringStatus.CANCELLED

    /** Cancelled with one charge left: running for that charge only. */
    val isEnding: Boolean get() = endsOn != null && !isCancelled
    val loading: Boolean get() = phase == DetailPhase.Loading
    val found: Boolean get() = phase == DetailPhase.Loaded
    /** The user confirmed Delete; the route leaves the screen once the row is gone. */
    val deleted: Boolean get() = phase == DetailPhase.Deleted

    /** Only a subscription can be cancelled with a provider; a bill or income is paused or deleted. */
    val canCancel: Boolean get() = type == RecurringType.SUBSCRIPTION && !isCancelled && !isEnding
}

/**
 * Detail of one recurring payment. Cost figures come from [CostNormalizer], so a family plan shows
 * the whole price and the user's share separately instead of guessing.
 */
class RecurringDetailViewModel(
    private val recurrings: RecurringRepository,
    accounts: AccountRepository,
    categories: CategoryRepository,
    private val reminders: ReminderScheduler,
    private val autoLogger: AutoLogger,
    private val clock: Clock,
    savedState: SavedStateHandle,
) : ViewModel() {
    private enum class Removal { None, Deleting, Deleted }

    /** The row a CANCEL replaced, kept while its snackbar can still Undo. */
    private data class PendingCancel(val original: Recurring, val token: Long)

    private val id = MutableStateFlow<Long?>(null)
    private val removal = MutableStateFlow(Removal.None)
    private val pendingCancel = MutableStateFlow<PendingCancel?>(null)
    private val cancelDraft = CancelDraftHolder(savedState, viewModelScope) { planId ->
        recurrings.get(planId)?.let { RecurringLifecycle.settle(it, LocalDate.now(clock)) }
    }
    private var nextToken = 0L

    val uiState: StateFlow<RecurringDetailUiState> = combine(
        id,
        recurrings.observeAll(),
        accounts.observeAll(includeArchived = true),
        categories.observeAll(includeArchived = true),
        combine(removal, pendingCancel, cancelDraft.draft) { r, p, d -> Triple(r, p, d) },
    ) { recurringId, all, accountList, categoryList, (removalState, pending, draft) ->
        if (recurringId == null) return@combine RecurringDetailUiState()
        when (removalState) {
            Removal.Deleting -> return@combine RecurringDetailUiState(phase = DetailPhase.Deleting)
            Removal.Deleted -> return@combine RecurringDetailUiState(phase = DetailPhase.Deleted)
            Removal.None -> Unit
        }
        val today = LocalDate.now(clock)
        val stored = all.firstOrNull { it.id == recurringId }
            ?: return@combine RecurringDetailUiState(phase = DetailPhase.Missing)
        val recurring = RecurringLifecycle.settle(stored, today)
        RecurringDetailUiState(
            phase = DetailPhase.Loaded,
            undoToken = pending?.token,
            id = recurring.id,
            name = recurring.name,
            brandKey = recurring.brandKey,
            type = recurring.type,
            status = recurring.status,
            amount = recurring.amount,
            cycle = recurring.cycle,
            monthly = CostNormalizer.monthly(recurring.copy(sharedWith = 1)),
            yearly = CostNormalizer.yearly(recurring.copy(sharedWith = 1)),
            yourMonthly = CostNormalizer.monthly(recurring),
            yourYearly = CostNormalizer.yearly(recurring),
            sharedWith = recurring.sharedWith,
            priceHistory = recurring.priceHistory.sortedBy { it.since }.map { PricePointUi(it.amount, it.since) },
            // A paused or cancelled plan has no upcoming charges: listing them would invent money.
            nextDates = if (recurring.isRunning) nextDates(recurring, 3) else emptyList(),
            trialEndsOn = recurring.trialEndsOn,
            cancelUrl = recurring.cancelUrl,
            worth = recurring.worth,
            accountName = accountList.firstOrNull { it.id == recurring.accountId }?.resolvedName(),
            categoryName = categoryList.firstOrNull { it.id == recurring.categoryId }?.resolvedName(),
            note = recurring.note,
            today = today,
            endsOn = recurring.endsOn.takeIf { recurring.isRunning },
            finalCharge = recurring.endsOn?.takeIf { recurring.isRunning }?.let { recurring.amountOn(it) },
            cancelSheet = draft?.takeIf { it.plan.id == recurring.id }?.toUi(today, autoLogger),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = RecurringDetailUiState(),
    )

    /**
     * Binds the screen to [id]. Called again after a rotation or a return from Edit with the same
     * id, which must not drop a pending Undo nor a delete in progress.
     */
    fun prepare(id: Long) {
        if (this.id.value == id) return
        this.id.value = id
        pendingCancel.value = null
        // A sheet restored after process death belongs to this plan and stays open.
        if (cancelDraft.planId != id) cancelDraft.dismiss()
        removal.value = Removal.None
    }

    fun rate(worth: Worth) = update {
        it.copy(worth = worth, worthRatedOn = LocalDate.now(clock))
    }

    fun pause() = transition { RecurringLifecycle.pause(it) }

    fun resume() = transition { RecurringLifecycle.resume(it, LocalDate.now(clock)) }

    /** Brings a cancelled or ending plan back; its reminders return with it. */
    fun reactivate() = transition { RecurringLifecycle.reactivate(it, LocalDate.now(clock)) }

    /**
     * Applies a status change and makes the reminders match it exactly: the same rules as review
     * and edit, from [RecurringLifecycle], so a resumed trial keeps its trial reminder and a
     * resumed plan reminds with its own lead time on its real next date.
     */
    private fun transition(change: (Recurring) -> Recurring) {
        val recurringId = id.value ?: return
        viewModelScope.launch {
            val current = caughtUp(recurringId) ?: return@launch
            val next = change(current)
            if (next == current) return@launch
            recurrings.upsert(next)
            reminders.syncWith(next, LocalDate.now(clock))
        }
    }

    /**
     * The plan as stored, after logging any auto-log charge already due: a paused or cancelled
     * plan renews from the day it comes back, so a charge owed before that would otherwise be lost.
     * A failed catch-up is left to the daily worker; the status change still goes through.
     */
    private suspend fun caughtUp(recurringId: Long): Recurring? {
        val stored = recurrings.get(recurringId) ?: return null
        val today = LocalDate.now(clock)
        if (!RecurringLifecycle.needsCatchUpBefore(stored, today)) return stored
        runCatchingCancellable { autoLogger.logDueCharges(today) }
        return recurrings.get(recurringId)
    }

    /**
     * Opens the «Did you cancel?» sheet. Nothing about the plan changes here: the caller may open
     * [RecurringDetailUiState.cancelUrl] too, and the sheet is waiting when the user comes back.
     */
    fun startCancel() {
        val recurringId = id.value ?: return
        viewModelScope.launch {
            val stored = recurrings.get(recurringId) ?: return@launch
            cancelDraft.open(RecurringLifecycle.settle(stored, LocalDate.now(clock)), LocalDate.now(clock))
        }
    }

    fun setFinalChargeDue(due: Boolean) = cancelDraft.setFinalChargeDue(due)

    fun setFinalChargeOn(date: LocalDate) = cancelDraft.setFinalChargeOn(date)

    fun setFinalChargeAmount(amount: Money?) = cancelDraft.setFinalChargeAmount(amount)

    /** Not yet: the sheet closes and the plan stays exactly as it was. */
    fun dismissCancel() = cancelDraft.dismiss()

    /**
     * The user confirmed the cancellation. The plan closes now, or keeps only its final charge
     * ([RecurringLifecycle.confirmCancel]); the reminders follow, and the original row is kept
     * until its Undo snackbar goes away, exactly like the review flow.
     */
    fun confirmCancel() {
        val recurringId = id.value ?: return
        val draft = cancelDraft.draft.value ?: return
        val today = LocalDate.now(clock)
        if (!draft.confirmation.isValid(draft.plan, today)) return
        viewModelScope.launch {
            if (!draft.toUi(today, autoLogger).canConfirm || cancelDraft.draft.value !== draft) return@launch
            cancelDraft.take()
            val (original, cancelled) = confirmedCancel(recurrings, autoLogger, recurringId, draft.confirmation, today)
                ?: return@launch
            recurrings.upsert(cancelled)
            reminders.syncWith(cancelled, today)
            pendingCancel.value = PendingCancel(original, ++nextToken)
        }
    }

    /** Steps back from the cancellation behind [token]: status, worth and reminders as they were. */
    fun undoCancel(token: Long) {
        val pending = pendingCancel.value?.takeIf { it.token == token } ?: return
        pendingCancel.value = null
        viewModelScope.launch {
            recurrings.upsert(pending.original)
            reminders.syncWith(pending.original, LocalDate.now(clock))
        }
    }

    /** The snackbar for [token] went away; a later Undo must not resurrect a stale cancel. */
    fun acknowledgeCancelUndo(token: Long) {
        pendingCancel.update { if (it?.token == token) null else it }
    }

    /**
     * Removes the recurring row and its reminders immediately. The caller receives the deleted row
     * so it can offer Undo in a snackbar, per DESIGN.md: deletes are never confirmation dialogs.
     */
    fun delete(onDeleted: (Recurring) -> Unit = {}) {
        val recurringId = id.value ?: return
        if (removal.value != Removal.None) return
        // Deleting before the write: the row vanishing from the database is then read as the
        // delete landing, not as "this plan does not exist".
        removal.value = Removal.Deleting
        viewModelScope.launch {
            val snapshot = recurrings.get(recurringId)
            if (snapshot == null) {
                removal.value = Removal.Deleted
                return@launch
            }
            recurrings.delete(recurringId)
            reminders.cancelRecurringReminder(recurringId)
            reminders.cancelTrialEnding(recurringId)
            onDeleted(snapshot)
            removal.value = Removal.Deleted
        }
    }

    private fun update(transform: (Recurring) -> Recurring) {
        val recurringId = id.value ?: return
        viewModelScope.launch {
            val current = recurrings.get(recurringId) ?: return@launch
            recurrings.upsert(transform(current))
        }
    }

    private fun nextDates(recurring: Recurring, count: Int): List<LocalDate> =
        RecurrenceCalculator.nextRenewals(recurring, LocalDate.now(clock), count)
}
