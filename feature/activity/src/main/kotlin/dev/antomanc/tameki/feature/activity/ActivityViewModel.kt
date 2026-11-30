package dev.antomanc.tameki.feature.activity

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.cachedIn
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.account.AccountBalanceCalculator
import dev.antomanc.tameki.core.model.capture.DuplicateAnswerResult
import dev.antomanc.tameki.core.model.capture.InboxAcceptResult
import dev.antomanc.tameki.core.model.capture.InboxBookingRules
import dev.antomanc.tameki.core.model.capture.InboxDuplicateCheck
import dev.antomanc.tameki.core.model.capture.InboxLedger
import dev.antomanc.tameki.core.model.capture.PendingBooking
import dev.antomanc.tameki.core.model.capture.SequentialInboxLedger
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.TransferRules
import dev.antomanc.tameki.core.model.entity.validChargeFor
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.money.sumConverting
import dev.antomanc.tameki.core.model.money.toBaseOrNull
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.DayTotal
import dev.antomanc.tameki.core.model.repository.DeletedTransaction
import dev.antomanc.tameki.core.model.repository.InboxRepository
import dev.antomanc.tameki.core.model.repository.SettingsRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import dev.antomanc.tameki.core.ui.format.RelativeDates
import dev.antomanc.tameki.core.ui.format.TimeOfDay
import dev.antomanc.tameki.core.ui.components.RefundBadge
import dev.antomanc.tameki.core.ui.format.TransactionTitle
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityViewModel(
    private val transactions: TransactionRepository,
    private val categories: CategoryRepository,
    private val accounts: AccountRepository,
    private val inbox: InboxRepository,
    private val settings: SettingsRepository,
    private val exchangeRates: ExchangeRates,
    private val clock: Clock,
    /** Holds the open comparison and the statement shortcut’s current filters across process death. */
    private val savedState: SavedStateHandle = SavedStateHandle(),
    private val inboxLedger: InboxLedger = SequentialInboxLedger(inbox, transactions),
) : ViewModel() {

    private val filters = MutableStateFlow(savedState.get<Bundle>(KEY_STATEMENT_FILTERS)?.toFilters() ?: ActivityFilters())
    private val queryText = MutableStateFlow(filters.value.query)
    private var queryJob: Job? = null
    private val focusInbox = MutableStateFlow(false)
    private val showFilters = MutableStateFlow(false)

    /** What the current snackbar's Undo reverts. One offer at a time: a new event replaces it. */
    private sealed interface UndoOffer {
        val notice: ActivityNotice

        data class Delete(override val notice: ActivityNotice.Deleted, val deleted: DeletedTransaction) : UndoOffer
        data class Accept(
            override val notice: ActivityNotice.InboxAccepted,
            val transactionId: Long,
            val inboxItemId: Long,
        ) : UndoOffer

        /** A message with nothing to revert. */
        data class Info(override val notice: ActivityNotice.AlreadyHandled) : UndoOffer
    }

    private val undo = MutableStateFlow<UndoOffer?>(null)
    private var nextToken = 0L

    /** Inbox items whose one-tap confirm is being written; a second tap on them is ignored. */
    private val confirming = MutableStateFlow<Set<Long>>(emptySet())

    private val duplicates = InboxDuplicateCheck(transactions, inbox)

    /**
     * The capture whose confirm stopped on a likely duplicate, the question it raised, and the
     * movement «Record anyway» books (also the fallback when the compared one is gone).
     */
    private data class PendingDuplicate(val item: InboxItem, val prompt: DuplicatePrompt, val booking: Transaction)

    private val duplicate = MutableStateFlow<PendingDuplicate?>(null)

    init {
        // A question that was open when the process died comes back, checked against storage.
        savedState.get<Long>(KEY_DUPLICATE_ITEM)?.let { openComparison(it) }
    }

    /**
     * The clock's day. A period preset is relative to it ("this month" is a different window
     * tomorrow), so it is state, not a value captured when the filter is built: [refreshToday]
     * and [watchToday] move it, and every query re-resolves its bounds from it.
     */
    private val today = MutableStateFlow(LocalDate.now(clock))

    /** A timer for the day change while the screen stays open; null until the screen asks. */
    private var dayWatch: Job? = null

    private data class Shell(
        val filters: ActivityFilters,
        val queryText: String,
        val focusInbox: Boolean,
        val showFilters: Boolean,
        val notice: ActivityNotice?,
        val confirming: Set<Long> = emptySet(),
        val duplicate: DuplicatePrompt? = null,
    )

    private data class Catalog(
        val inbox: List<InboxItem>,
        val categories: List<Category>,
        val accounts: List<Account>,
        val base: CurrencyCode,
        val transfersToFix: Int = 0,
    )

    /** The day a preset resolves against, and the filter it resolved to that day. */
    private data class Window(
        val day: LocalDate,
        val repositoryFilter: TransactionFilter,
        val transfersToFix: Boolean = false,
    )

    private val window: Flow<Window> = combine(filters, today) { f, day ->
        Window(day = day, repositoryFilter = f.toRepo(day), transfersToFix = f.transfersToFix)
    }

    /** Every account, archived too: the transfer rule must know a destination that was archived. */
    private val ledger: Flow<List<Account>> = accounts.observeAll(includeArchived = true)

    /** How many stored transfers break the rule; counted by the database, never in memory. */
    private val transfersToFixCount: Flow<Int> = transactions.observeTransfersToFixCount().distinctUntilChanged()

    val uiState: StateFlow<ActivityUiState> = combine(
        combine(
            combine(filters, queryText, focusInbox, showFilters, undo) { f, text, focus, show, offer ->
                Shell(f, text, focus, show, offer?.notice)
            },
            confirming,
            duplicate,
        ) { shell, inFlight, question -> shell.copy(confirming = inFlight, duplicate = question?.prompt) },
        combine(
            inbox.observe(InboxStatus.PENDING),
            categories.observeAll(),
            ledger,
            settings.observeBaseCurrency(),
            transfersToFixCount,
        ) { pending, cats, accs, base, toFix ->
            Catalog(pending, cats, accs, base, toFix)
        },
    ) { shell, catalog ->
        ActivityUiState(
            filters = shell.filters,
            queryText = shell.queryText,
            showFilters = shell.showFilters,
            focusInbox = shell.focusInbox,
            inbox = catalog.inbox.map { item ->
                val hint = item.draft.categoryHint
                InboxRow(
                    item = item,
                    title = item.draft.merchant ?: hint ?: item.rawText.take(40),
                    amount = item.draft.amount,
                    // The icon comes from the category the hint resolves to, so an Italian
                    // "Alimentari" shows the groceries glyph rather than a missing key.
                    categoryKey = matchCategory(hint, catalog.categories)?.icon ?: "other",
                    confirming = item.id in shell.confirming,
                )
            },
            categories = catalog.categories,
            accounts = catalog.accounts.filter { !it.archived || it.id == shell.filters.accountId },
            notice = shell.notice,
            baseCurrency = catalog.base,
            transfersToFix = catalog.transfersToFix,
            duplicate = shell.duplicate,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivityUiState())

    /**
     * What the pager is keyed on. The rows themselves are part of the key: an edit that changes
     * only the merchant, note or category leaves the day totals identical, so a key without the
     * list would leave the PagingSource rendering the rows it captured when it was created.
     * A new key means a new pager generation, which is what repaints the list.
     *
     * The resolved filter and the day it was resolved on are in the key too: a preset's bounds
     * move at midnight, and the pager must follow the day instead of keeping yesterday's window.
     *
     * Internal so the ViewModel test can prove that a title edit produces a new key.
     */
    internal val pagingKeys: Flow<PagingKey> = combine(
        window,
        categories.observeAll(),
        combine(accounts.observeAll(), ledger) { active, all -> active to all },
        settings.observeBaseCurrency(),
        // A rate landing in the background must rebuild the day totals: rates live outside the
        // transactions table, so Room would never invalidate the pager for them.
        exchangeRates.updates,
    ) { w, cats, (accs, all), base, rates -> ListCatalog(w, cats, accs, base, rates, all) }
        .flatMapLatest { catalog ->
            val toFix = catalog.window.transfersToFix
            combine(
                // The database selects the broken transfers itself when the fix filter is on.
                transactions.observe(catalog.window.repositoryFilter).distinctUntilChanged(),
                // A transfer moves no money in or out of the day, so the fix list's headers carry
                // no amount at all, and its totals are never queried.
                if (toFix) flowOf(emptyList()) else transactions.observeDayTotals(catalog.window.repositoryFilter),
            ) { rows, totals ->
                PagingKey(
                    filter = catalog.window.repositoryFilter,
                    day = catalog.window.day,
                    categories = catalog.categories,
                    accounts = catalog.accounts,
                    base = catalog.base,
                    ratesRevision = catalog.ratesRevision,
                    totals = totals,
                    transactions = rows,
                    ledger = catalog.ledger,
                    transfersToFix = toFix,
                )
            }
        }
        // Room invalidation fires for the whole table: a write outside this filter still re-runs
        // both queries. Only a key whose content actually moved may restart the pager.
        .distinctUntilChanged()

    val listItems: Flow<PagingData<ActivityListItem>> = pagingKeys
        .flatMapLatest { key ->
            Pager(PagingConfig(pageSize = 60, enablePlaceholders = false)) { pagingSource(key) }.flow
        }
        .cachedIn(viewModelScope)

    /**
     * The expenses the refunds in [rows] give back, by id: in the list already, or read one by
     * one (a handful). A gone expense is simply absent; its refund still says «Refund».
     */
    private suspend fun refundTargets(rows: List<Transaction>): Map<Long, Transaction> {
        val byId = rows.associateBy { it.id }
        return rows.asSequence()
            .filter { it.kind == TransactionKind.INCOME }
            .mapNotNull { it.refundOf }
            .distinct()
            .toList()
            .mapNotNull { id -> byId[id] ?: transactions.get(id) }
            .filter { it.kind == TransactionKind.EXPENSE }
            .associateBy { it.id }
    }

    private fun pagingSource(key: PagingKey): PagingSource<Int, ActivityListItem> =
        object : PagingSource<Int, ActivityListItem>() {
            override fun getRefreshKey(state: PagingState<Int, ActivityListItem>): Int? = null

            // The whole filtered list is one page, so load only renders the key's snapshot: the
            // observation that produced it is what invalidates the pager.
            override suspend fun load(params: LoadParams<Int>): LoadResult<Int, ActivityListItem> =
                try {
                    LoadResult.Page(
                        data = buildItems(
                            transactions = key.transactions,
                            categories = key.categories,
                            accounts = key.accounts,
                            totals = key.totals,
                            today = key.day,
                            base = key.base,
                            rates = exchangeRates,
                            ledger = key.ledger,
                            dayAmounts = !key.transfersToFix,
                            refundTargets = refundTargets(key.transactions),
                            accountId = key.filter.accountId,
                        ),
                        prevKey = null,
                        nextKey = null,
                    )
                } catch (t: Throwable) {
                    LoadResult.Error(t)
                }
        }

    fun setFocusInbox(focus: Boolean) {
        focusInbox.value = focus
    }

    /**
     * The field shows every key at once; the list query follows 200 ms after the last key, so
     * typing a word does not restart the journal's queries once per letter. Clearing is immediate.
     */
    fun setQuery(query: String) {
        queryText.value = query
        queryJob?.cancel()
        if (query.isEmpty()) {
            setFilters(filters.value.copy(query = ""))
            return
        }
        queryJob = viewModelScope.launch {
            delay(QUERY_DEBOUNCE_MS)
            setFilters(filters.value.copy(query = query))
        }
    }

    /** Applies a category facet from another screen (insight bar, budget shortcut). */
    fun setCategoryFilter(categoryId: Long) {
        setFilters(filters.value.copy(categoryId = categoryId))
    }

    /** Applies an account facet from another screen (account balance card on Today). */
    fun setAccountFilter(accountId: Long) {
        setFilters(filters.value.copy(accountId = accountId))
    }

    fun restoreStatementWindow(accountId: Long, date: LocalDate) {
        if (savedState.contains(KEY_STATEMENT_FILTERS)) return
        applyFilters(ActivityFilters(accountId = accountId, statementDate = date))
    }

    /**
     * Re-reads the clock. The screen calls it when it comes back to the foreground: a preset's
     * bounds are relative to today, so a window resolved yesterday must not outlive the night
     * (the chip would say "This month" while the query still cut at yesterday).
     */
    fun refreshToday() {
        today.value = LocalDate.now(clock)
    }

    /**
     * Keeps today current while the screen stays open across midnight. Started by the route, not
     * by the ViewModel: no timer runs while nothing is looking at the list.
     */
    fun watchToday() {
        if (dayWatch?.isActive == true) return
        dayWatch = viewModelScope.launch {
            while (true) {
                val now = LocalDateTime.now(clock)
                val nextDay = now.toLocalDate().plusDays(1).atStartOfDay()
                delay(Duration.between(now, nextDay).toMillis().coerceAtLeast(1_000L))
                refreshToday()
            }
        }
    }

    fun openFilters(show: Boolean) {
        showFilters.value = show
    }

    fun applyFilters(next: ActivityFilters) {
        setFilters(next)
        if (next.query != queryText.value) queryText.value = next.query
        showFilters.value = false
    }

    private fun setFilters(next: ActivityFilters) {
        if (next.statementDate != null || savedState.contains(KEY_STATEMENT_FILTERS)) {
            savedState[KEY_STATEMENT_FILTERS] = next.toBundle()
        }
        filters.value = next
    }

    fun delete(transactionId: Long) {
        viewModelScope.launch {
            // The inbox ties go with the movement and come back with it on Undo.
            val deleted = transactions.deleteForUndo(transactionId) ?: return@launch
            // A token, not a sticky flag: two swipes in a row are two events, and each one raises
            // its own Undo snackbar. The offer replaces any earlier one.
            undo.value = UndoOffer.Delete(ActivityNotice.Deleted(++nextToken), deleted)
        }
    }

    fun dismissInbox(id: Long) {
        viewModelScope.launch { inbox.setStatus(id, InboxStatus.DISMISSED) }
    }

    /**
     * One-tap confirm for a capture that already carries an amount: match the hinted account and
     * category, book it, mark the inbox item accepted, and raise Undo. A draft with no amount is
     * not confirmable without inventing a number, so the caller opens the editor instead.
     * Account and time follow [InboxBookingRules], like the notification's Add and the review sheet.
     *
     * A capture that looks like a movement already recorded is not booked: the screen asks
     * ([ActivityUiState.duplicate]) and [alreadyRecorded] or [recordAnyway] answers.
     *
     * @return false when [item] cannot be booked here, so the screen falls back to review.
     */
    fun confirmInbox(item: InboxItem): Boolean {
        // Decided synchronously from the loaded catalog: with no account the editor opens, rather
        // than a tap that silently does nothing.
        val resolved = resolve(item, uiState.value.accounts) ?: return false
        // Already being written: the second tap is the same confirm, not a second booking.
        if (item.id in confirming.value) return true
        confirming.update { it + item.id }
        viewModelScope.launch {
            try {
                val prepared = prepare(item, resolved)
                val match = duplicates.find(prepared.booking)
                if (match != null) {
                    ask(item, prepared, match)
                    return@launch
                }
                book(item.id, prepared.transaction)
            } finally {
                confirming.update { it - item.id }
            }
        }
        return true
    }

    /**
     * The inbox notification's Compare (or a tap on it): shows the «Same payment?» question for
     * [itemId] again. Nothing is asked when the capture was handled since or no longer looks
     * like a recorded movement; it simply waits in the inbox.
     */
    fun openComparison(itemId: Long) {
        viewModelScope.launch { restoreComparison(itemId) }
    }

    /** «Already recorded»: the capture is dismissed, tied to the movement it repeats, and nothing is booked. */
    fun alreadyRecorded() {
        val pending = duplicate.value ?: return
        clearQuestion()
        viewModelScope.launch {
            // Checked again where the answer is written: if the compared movement went away or
            // was tied to another capture meanwhile, the answer no longer holds and this books.
            when (val result = inboxLedger.dismissAsDuplicate(pending.item.id, pending.prompt.matchId, pending.booking)) {
                DuplicateAnswerResult.Dismissed -> Unit
                is DuplicateAnswerResult.BookedInstead -> offerUndo(result.transactionId, pending.item.id)
                DuplicateAnswerResult.AlreadyHandled -> alreadyHandled()
            }
        }
    }

    /** «Record anyway»: books the capture as a one-tap confirm would have. */
    fun recordAnyway() {
        val pending = duplicate.value ?: return
        clearQuestion()
        if (pending.item.id in confirming.value) return
        confirming.update { it + pending.item.id }
        viewModelScope.launch {
            try {
                book(pending.item.id, pending.booking)
            } finally {
                confirming.update { it - pending.item.id }
            }
        }
    }

    /** The question was closed without an answer: the capture keeps waiting. */
    fun closeDuplicate() {
        clearQuestion()
    }

    /** Undo on the snackbar for [token]: reverts exactly the event that snackbar offered. */
    fun undo(token: Long) {
        val offer = undo.value?.takeIf { it.notice.token == token } ?: return
        undo.value = null
        viewModelScope.launch {
            when (offer) {
                is UndoOffer.Delete -> transactions.restore(offer.deleted)
                // One write: the movement goes and the capture is back in the inbox, untied.
                is UndoOffer.Accept -> inboxLedger.undoAccept(offer.inboxItemId, offer.transactionId)
                is UndoOffer.Info -> Unit
            }
        }
    }

    /** The account (and destination, for a transfer) [item] books on, or null when it needs review. */
    private data class Resolved(val amount: Money, val account: Account, val toAccount: Account?)

    /** What a confirm of one capture writes, and what the duplicate check compares. */
    private data class Prepared(val booking: PendingBooking, val transaction: Transaction)

    private fun resolve(item: InboxItem, accountList: List<Account>): Resolved? {
        val draft = item.draft
        val amount = draft.amount ?: return null
        // A transfer never borrows an account as its source (the same rule as the notification's
        // Add); anything else falls back to the preferred account.
        val account = InboxBookingRules.account(draft, accountList) ?: return null
        // A valid transfer books both sides like the notification's Add. An invalid one opens the
        // review sheet, which names the problem under the accounts and keeps Save disabled.
        val toAccount = if (draft.kind == TransactionKind.TRANSFER) {
            val to = TransferRules.accountByHint(draft.toAccountHint, accountList)
            if (TransferRules.check(account.id, to?.id, amount.currency, accountList) != null) return null
            to
        } else {
            null
        }
        return Resolved(amount, account, toAccount)
    }

    private suspend fun prepare(item: InboxItem, resolved: Resolved): Prepared {
        val draft = item.draft
        val transfer = draft.kind == TransactionKind.TRANSFER
        val occurredAt = InboxBookingRules.occurredAt(item, clock.zone)
        val category = if (transfer) null else matchCategory(draft.categoryHint, categories.observeAll().first())
        val transaction = Transaction(
            kind = draft.kind,
            amount = resolved.amount,
            chargedAmount = draft.chargedAmount?.takeIf {
                it.validChargeFor(draft.kind, resolved.amount.currency, resolved.account.currency)
            },
            accountId = resolved.account.id,
            toAccountId = resolved.toAccount?.id,
            categoryId = category?.id,
            merchant = draft.merchant,
            note = draft.note,
            occurredAt = occurredAt,
            source = item.origin,
        )
        val booking = PendingBooking(
            draft.kind, resolved.amount, resolved.account.id, draft.merchant, occurredAt, resolved.toAccount?.id,
            transaction.chargedAmount,
        )
        return Prepared(booking, transaction)
    }

    /** Claim, booking and link in one write; the notification's Add or the review sheet may have won. */
    private suspend fun book(itemId: Long, transaction: Transaction) {
        when (val result = inboxLedger.accept(itemId, transaction)) {
            is InboxAcceptResult.Booked -> offerUndo(result.transactionId, itemId)
            InboxAcceptResult.AlreadyHandled -> alreadyHandled()
        }
    }

    private fun offerUndo(transactionId: Long, itemId: Long) {
        undo.value = UndoOffer.Accept(ActivityNotice.InboxAccepted(++nextToken), transactionId, itemId)
    }

    private fun alreadyHandled() {
        undo.value = UndoOffer.Info(ActivityNotice.AlreadyHandled(++nextToken))
    }

    private fun ask(item: InboxItem, prepared: Prepared, match: Transaction) {
        val prompt = DuplicatePrompt.of(item.id, prepared.booking, match, today = LocalDate.now(clock))
        duplicate.value = PendingDuplicate(item, prompt, prepared.transaction)
        // Only the id: everything else is rebuilt from storage, so a question restored after
        // process death compares what is stored now, not a stale snapshot.
        savedState[KEY_DUPLICATE_ITEM] = item.id
    }

    private fun clearQuestion() {
        duplicate.value = null
        savedState.remove<Long>(KEY_DUPLICATE_ITEM)
    }

    /**
     * Rebuilds the question for [itemId] from what is stored now: after process death, or from
     * the notification. A one-tap confirm reviews nothing, so the capture itself is the input.
     */
    private suspend fun restoreComparison(itemId: Long) {
        val item = inbox.get(itemId)?.takeIf { it.status == InboxStatus.PENDING }
        val resolved = item?.let { resolve(it, accounts.observeAll().first()) }
        if (item == null || resolved == null) {
            clearQuestion()
            return
        }
        val prepared = prepare(item, resolved)
        val match = duplicates.find(prepared.booking)
        if (match == null) clearQuestion() else ask(item, prepared, match)
    }

    /**
     * The snackbar for [token] resolved. The notice is cleared so a tab return cannot replay it,
     * and its Undo expires. A newer event is left untouched.
     */
    fun acknowledgeNotice(token: Long) {
        undo.update { if (it?.notice?.token == token) null else it }
    }

    private fun matchCategory(hint: String?, categoryList: List<Category>): Category? {
        if (hint.isNullOrBlank()) return null
        val key = hint.lowercase().replace(' ', '_')
        return categoryList.firstOrNull {
            it.name.equals(hint, ignoreCase = true) ||
                it.customName?.equals(hint, ignoreCase = true) == true ||
                it.icon.equals(key, ignoreCase = true)
        }
    }

    private data class ListCatalog(
        val window: Window,
        val categories: List<Category>,
        val accounts: List<Account>,
        val base: CurrencyCode,
        val ratesRevision: Long,
        val ledger: List<Account>,
    )

    /**
     * The resolved filter, the day it was resolved on, and the catalogs it renders with: the rows
     * and totals it produced. Data-class equality is the whole invalidation contract.
     */
    internal data class PagingKey(
        val filter: TransactionFilter,
        val day: LocalDate,
        val categories: List<Category>,
        val accounts: List<Account>,
        val base: CurrencyCode,
        val ratesRevision: Long,
        val totals: List<DayTotal>,
        val transactions: List<Transaction>,
        val ledger: List<Account> = accounts,
        val transfersToFix: Boolean = false,
    )

    private fun ActivityFilters.toRepo(day: LocalDate): TransactionFilter {
        // The fix list is every broken transfer: a period chosen earlier must not hide old ones.
        val (from, to) = when {
            transfersToFix -> null to null
            statementDate != null -> AccountBalanceCalculator.reviewStart(statementDate) to statementDate
            else -> period.bounds(day)
        }
        return TransactionFilter(
            from = from,
            to = to,
            accountId = accountId,
            categoryId = categoryId,
            text = query.ifBlank { null },
            tag = tag,
            source = source,
            transfersToFix = transfersToFix,
        )
    }

    companion object {
        private const val QUERY_DEBOUNCE_MS = 200L
        private const val KEY_STATEMENT_FILTERS = "activity.statement.filters"
        private const val KEY_DUPLICATE_ITEM = "activity.duplicate.inboxId"

        suspend fun buildItems(
            transactions: List<Transaction>,
            categories: List<Category>,
            accounts: List<Account>,
            totals: List<DayTotal>,
            today: LocalDate,
            base: CurrencyCode,
            rates: ExchangeRates,
            locale: Locale = Locale.getDefault(),
            /** Every account, archived too, for the transfer rule; defaults to [accounts]. */
            ledger: List<Account> = accounts,
            /** False for the fix list: its day headers carry no amount. */
            dayAmounts: Boolean = true,
            /** The expenses the listed refunds give back, by id, for their «Refund · …» label. */
            refundTargets: Map<Long, Transaction> = emptyMap(),
            accountId: Long? = null,
        ): List<ActivityListItem> {
            val catById = categories.associateBy { it.id }
            val accById = accounts.associateBy { it.id }
            val ledgerById = ledger.associateBy { it.id }
            val totalsByDate = totals.groupBy { it.date }
            val grouped = transactions
                .sortedByDescending { it.occurredAt }
                .groupBy { it.occurredAt.toLocalDate() }
            val out = mutableListOf<ActivityListItem>()
            for ((date, txs) in grouped) {
                // Same sign convention as the rows: income is "+", spending is "−".
                // DayTotal keeps the two magnitudes apart, so the net is income minus expense.
                val label = dayLabel(date, today, locale)
                out += if (dayAmounts) {
                    val dayNets = totalsByDate[date].orEmpty().map { it.income - it.expense }
                    val converted = sumConverting(dayNets, base, date, rates)
                    ActivityListItem.Header(
                        date = date,
                        label = label,
                        net = converted.converted,
                        unconverted = converted.unconverted,
                    )
                } else {
                    ActivityListItem.Header(date = date, label = label, net = null)
                }
                for (tx in txs) {
                    val cat = tx.categoryId?.let { catById[it] }
                    val account = accById[tx.accountId]
                    val transfer = if (accountId != null && tx.kind == TransactionKind.TRANSFER &&
                        (tx.accountId == accountId || tx.toAccountId == accountId)
                    ) {
                        AccountTransfer(
                            from = ledgerById[tx.accountId],
                            to = tx.toAccountId?.let(ledgerById::get),
                            incoming = tx.accountId != accountId,
                        )
                    } else {
                        null
                    }
                    out += ActivityListItem.Row(
                        transaction = tx,
                        title = TransactionTitle.of(
                            merchant = tx.merchant,
                            category = cat,
                            account = account,
                            note = tx.note,
                            occurredAt = tx.occurredAt,
                            locale = locale,
                        ),
                        categoryKey = cat?.icon ?: "other",
                        // Account and time stay on the row: two purchases on the same day are only
                        // distinguishable by when they happened, and by which card paid.
                        meta = listOfNotNull(
                            if (transfer == null) account?.customName?.takeIf { it.isNotBlank() } ?: account?.name else null,
                            TimeOfDay.short(tx.occurredAt, locale),
                        ).joinToString(" · "),
                        income = tx.kind == TransactionKind.INCOME,
                        // The row keeps the original; a known rate adds the base value beside it.
                        converted = (account?.currency?.takeIf { it != tx.amount.currency } ?: base)
                            .takeIf { tx.chargedAmount == null && it != tx.amount.currency }
                            ?.let { rates.toBaseOrNull(tx.amount, it, date) },
                        accountTransfer = transfer,
                        transferProblem = TransferRules.problemOf(tx, ledger),
                        refund = tx.refundOf?.takeIf { tx.kind == TransactionKind.INCOME }?.let { target ->
                            RefundBadge(
                                refundTargets[target]?.let {
                                    TransactionTitle.of(
                                        merchant = it.merchant,
                                        category = it.categoryId?.let(catById::get),
                                        account = null,
                                        note = it.note,
                                        occurredAt = it.occurredAt,
                                        locale = locale,
                                    )
                                },
                            )
                        },
                    )
                }
            }
            return out
        }

        fun dayLabel(date: LocalDate, today: LocalDate, locale: Locale): String = when (date) {
            today -> RelativeDates.today(locale)
            today.minusDays(1) -> RelativeDates.yesterday(locale)
            else -> {
                val dow = date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
                val day = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date)
                "$dow · $day"
            }
        }
    }
}

private fun ActivityFilters.toBundle(): Bundle = Bundle().apply {
    putString("period", period.name)
    categoryId?.let { putLong("category", it) }
    accountId?.let { putLong("account", it) }
    putString("source", source?.name)
    putString("tag", tag)
    putString("query", query)
    putBoolean("transfersToFix", transfersToFix)
    statementDate?.let { putLong("statementDate", it.toEpochDay()) }
}

private fun Bundle.toFilters() = ActivityFilters(
    period = getString("period")?.let(ActivityPeriod::valueOf) ?: ActivityPeriod.ANY,
    categoryId = getLong("category").takeIf { containsKey("category") },
    accountId = getLong("account").takeIf { containsKey("account") },
    source = getString("source")?.let(TransactionSource::valueOf),
    tag = getString("tag"),
    query = getString("query").orEmpty(),
    transfersToFix = getBoolean("transfersToFix"),
    statementDate = getLong("statementDate").takeIf { containsKey("statementDate") }?.let(LocalDate::ofEpochDay),
)
