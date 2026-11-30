package dev.antomanc.tameki.feature.activity

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.capture.DuplicateAnswerResult
import dev.antomanc.tameki.core.model.capture.InboxAcceptResult
import dev.antomanc.tameki.core.model.capture.InboxBookingRules
import dev.antomanc.tameki.core.model.capture.InboxDuplicateCheck
import dev.antomanc.tameki.core.model.capture.InboxLedger
import dev.antomanc.tameki.core.model.capture.PendingBooking
import dev.antomanc.tameki.core.model.capture.SequentialInboxLedger
import dev.antomanc.tameki.core.model.entity.CategoryKind
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.SplitAllocator
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind as ModelKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.TransferRules
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.DeletedTransaction
import dev.antomanc.tameki.core.model.repository.InboxRepository
import dev.antomanc.tameki.core.model.repository.ReceiptRepository
import dev.antomanc.tameki.core.model.repository.SettingsRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import dev.antomanc.tameki.core.model.refund.RefundLedger
import dev.antomanc.tameki.core.model.refund.RefundRuleException
import dev.antomanc.tameki.core.model.repository.CheckedWrite
import dev.antomanc.tameki.core.model.refund.RefundRules
import dev.antomanc.tameki.core.ui.components.TransactionKind
import dev.antomanc.tameki.core.ui.format.MoneyFormatter
import dev.antomanc.tameki.core.ui.format.TransactionTitle
import dev.antomanc.tameki.scan.api.ReceiptEngine
import dev.antomanc.tameki.scan.api.ReceiptReader
import dev.antomanc.tameki.scan.api.ReceiptScanOrchestrator
import dev.antomanc.tameki.scan.api.ReceiptScanReady
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class QuickAddViewModel(
    private val transactions: TransactionRepository,
    private val accounts: AccountRepository,
    private val categories: CategoryRepository,
    private val receipts: ReceiptRepository,
    private val inbox: InboxRepository,
    private val settings: SettingsRepository,
    private val receiptReader: ReceiptReader,
    private val clock: Clock,
    private val appContext: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Holds an open «Same payment?» question and the reviewed form across process death. */
    private val savedState: SavedStateHandle = SavedStateHandle(),
    private val inboxLedger: InboxLedger = SequentialInboxLedger(inbox, transactions),
) : ViewModel() {

    private val _state = MutableStateFlow(QuickAddUiState())
    val uiState: StateFlow<QuickAddUiState> = _state.asStateFlow()

    /** What the snackbar's Undo reverts, keyed by the notice token that offered it. */
    private sealed interface UndoAction {
        /** A create: Undo deletes the new row. */
        data class DeleteCreated(val id: Long) : UndoAction

        /** An edit: Undo puts the row back as it was. */
        data class Restore(val before: Transaction) : UndoAction

        /** A delete: Undo puts the deleted row back, with the inbox items tied to it. */
        data class Reinsert(val deleted: DeletedTransaction) : UndoAction

        /** A reviewed capture was booked: Undo deletes the row and puts the capture back in the inbox. */
        data class UnbookInbox(val inboxId: Long, val transactionId: Long) : UndoAction
    }

    private val duplicates = InboxDuplicateCheck(transactions, inbox)

    private var undoable: Pair<Long, UndoAction>? = null
    private var nextToken = 0L

    /**
     * The record being edited. Saving must change only what the user touched: the time of day,
     * provenance, tags and recurring link of the original entry survive the edit.
     */
    private var editingOriginal: Transaction? = null

    /**
     * When the capture under review happened ([InboxBookingRules.occurredAt]). The sheet edits
     * only the day, so saving keeps this clock time instead of the moment of the tap.
     */
    private var reviewedCapture: LocalDateTime? = null

    /** What «Record anyway» books, and the fallback for «Already recorded», while the question is open. */
    private var questionBooking: Transaction? = null

    private val scanOrchestrator = ReceiptScanOrchestrator(
        copyToReceiptStorage = { source -> withContext(io) { copyReceipt(source).absolutePath } },
        upsertReceipt = { receipt -> receipts.upsert(receipt) },
        reader = receiptReader,
        clock = clock,
    )

    init {
        viewModelScope.launch {
            combine(
                combine(accounts.observeAll(), accounts.observeAll(includeArchived = true)) { active, all ->
                    active to all
                },
                categories.observeAll(),
                categories.observeMerchantCategoryMemory(),
                transactions.observe(TransactionFilter()),
                settings.observeBaseCurrency(),
            ) { (accountList, allAccounts), categoryList, memory, recent, base ->
                CatalogSnapshot(accountList, categoryList, memory, recent.take(80), base, allAccounts)
            }.collect { snap ->
                val s = _state.value
                val ranked = CategoryRanker.rank(
                    categories = snap.categories,
                    kind = categoryKind(s.kind),
                    merchant = s.merchant,
                    hint = null,
                    merchantMemory = snap.memory,
                    recent = snap.recent,
                    now = LocalDateTime.now(clock),
                )
                _state.update { current ->
                    // The catalog refreshes on every write. It may fill a missing account, but the
                    // currency belongs to the form: an edit of a USD movement stays USD however
                    // often the database emits.
                    val pickedAccount = if (current.accountId == null) snap.accounts.firstOrNull() else null
                    current.copy(
                        accounts = snap.accounts,
                        allAccounts = snap.allAccounts,
                        accountId = current.accountId ?: pickedAccount?.id,
                        categories = ranked,
                        currency = if (pickedAccount != null && current.money().minor == 0L) {
                            pickedAccount.currency
                        } else if (!current.visible) {
                            snap.accounts.firstOrNull { it.id == current.accountId }?.currency ?: snap.base
                        } else {
                            current.currency
                        },
                    )
                }
            }
        }
    }

    init {
        // A question that was open when the process died comes back, checked against storage.
        if (savedState.contains(KEY_INBOX)) restoreQuestion()
    }

    private data class CatalogSnapshot(
        val accounts: List<dev.antomanc.tameki.core.model.entity.Account>,
        val categories: List<dev.antomanc.tameki.core.model.entity.Category>,
        val memory: Map<String, Long>,
        val recent: List<Transaction>,
        val base: CurrencyCode,
        val allAccounts: List<dev.antomanc.tameki.core.model.entity.Account>,
    )

    /** Opens a fresh sheet, keeping only the pending notice (its snackbar may still be up). */
    private fun fresh(block: QuickAddUiState.() -> QuickAddUiState): QuickAddUiState =
        QuickAddUiState(notice = _state.value.notice, allAccounts = _state.value.allAccounts).block()

    fun openNew() {
        editingOriginal = null
        viewModelScope.launch {
            val base = settings.observeBaseCurrency().first()
            val accountList = accounts.observeAll().first()
            val day = LocalDate.now(clock)
            _state.value = fresh {
                copy(
                    phase = SheetPhase.Editing,
                    currency = accountList.firstOrNull()?.currency ?: base,
                    accountId = accountList.firstOrNull()?.id,
                    date = day,
                    today = day,
                    accounts = accountList,
                )
            }
            refreshCategories()
        }
    }

    fun openEdit(transactionId: Long) {
        viewModelScope.launch {
            val tx = transactions.get(transactionId) ?: return@launch
            val ledger = accounts.observeAll(includeArchived = true).first()
            // Only the rows the link needs, by id and through the refundOf index.
            val link = tx.refundOf?.takeIf { tx.kind == ModelKind.INCOME }
            val target = link
                ?.let { id -> transactions.get(id) }
                ?.takeIf { it.kind == ModelKind.EXPENSE }
                ?.let { refundTarget(it, refundId = tx.id) }
            // A link whose expense is gone stays as it is (it gives nothing back) until the user
            // unlinks or relinks it: editing only the note must not clear it.
            val dangling = link.takeIf { target == null }
            val own = if (tx.kind == ModelKind.EXPENSE) transactions.refundsOf(listOf(tx.id)) else emptyList()
            val linked = RefundLedger.linkedTotal(tx, own).takeIf { tx.kind == ModelKind.EXPENSE && it.minor > 0L }
            val firstRefund = own.minOfOrNull { it.occurredAt.toLocalDate() }.takeIf { linked != null }
            editingOriginal = tx
            _state.value = fresh {
                copy(
                    phase = SheetPhase.Editing,
                    mode = QuickAddMode.Edit(tx.id),
                    kind = tx.kind.toUi(),
                    amount = AmountDraft.fromMoney(tx.amount),
                    currency = tx.amount.currency,
                    chargedText = tx.chargedAmount.toEntryText(),
                    chargedCurrency = tx.chargedAmount?.currency,
                    selectedCategoryId = tx.categoryId,
                    accountId = tx.accountId,
                    toAccountId = tx.toAccountId,
                    flagMissingDestination = tx.kind == ModelKind.TRANSFER,
                    allAccounts = ledger,
                    date = tx.occurredAt.toLocalDate(),
                    today = LocalDate.now(clock),
                    note = tx.note,
                    merchant = tx.merchant,
                    receiptId = tx.receiptId,
                    splitCount = tx.splits.size,
                    accounts = _state.value.accounts,
                    refundTarget = target,
                    danglingRefundOf = dangling,
                    linkedRefunds = linked,
                    firstRefundOn = firstRefund,
                )
            }
            refreshCategories()
        }
    }

    /**
     * Reviews an inbox capture: the sheet opens on what one-tap confirm or the notification's Add
     * would book (same account and time rules), and saving books it and accepts the item.
     */
    fun openFromInbox(item: InboxItem) {
        openFromDraft(item.draft, item.id, capturedAt = InboxBookingRules.occurredAt(item, clock.zone))
    }

    fun openFromDraft(draft: TransactionDraft, inboxId: Long? = null, capturedAt: LocalDateTime? = null) {
        editingOriginal = null
        reviewedCapture = if (inboxId != null) capturedAt ?: draft.occurredAt else null
        viewModelScope.launch {
            val base = settings.observeBaseCurrency().first()
            val accountList = accounts.observeAll().first()
            val money = draft.amount
            // A prefilled draft (deep link, notification, AI) needs an account like a new entry,
            // otherwise Save stays disabled: match the hint by name, else a default. A capture
            // takes the inbox's rule ([InboxBookingRules.account]); a transfer capture with no
            // source hint still shows the first account, as a visible suggestion to check.
            val hinted = draft.accountHint?.let { hint ->
                accountList.firstOrNull { it.resolvedName().equals(hint.trim(), ignoreCase = true) }
            }
            val account = hinted
                ?: (if (inboxId != null) InboxBookingRules.account(draft, accountList) else null)
                ?: accountList.firstOrNull()
            // The destination is matched by name too, never guessed: no match leaves it empty and
            // the sheet says the transfer has no destination.
            val toAccount = if (draft.kind == ModelKind.TRANSFER) {
                TransferRules.accountByHint(draft.toAccountHint, accountList)
            } else {
                null
            }
            _state.value = fresh {
                copy(
                    phase = SheetPhase.Editing,
                    mode = if (inboxId != null) QuickAddMode.FromInbox(inboxId) else QuickAddMode.New,
                    kind = draft.kind.toUi(),
                    amount = money?.let { AmountDraft.fromMoney(it) } ?: AmountDraft(),
                    currency = money?.currency ?: account?.currency ?: base,
                    chargedText = draft.chargedAmount
                        ?.takeIf { it.currency == account?.currency }.toEntryText(),
                    chargedCurrency = draft.chargedAmount?.currency?.takeIf { it == account?.currency },
                    accountId = account?.id,
                    toAccountId = toAccount?.id,
                    flagMissingDestination = draft.kind == ModelKind.TRANSFER,
                    accounts = accountList,
                    date = (reviewedCapture ?: draft.occurredAt)?.toLocalDate() ?: LocalDate.now(clock),
                    today = LocalDate.now(clock),
                    note = draft.note,
                    merchant = draft.merchant,
                )
            }
            refreshCategories(hint = draft.categoryHint)
        }
    }

    /**
     * FAB / deep-link scan: open the sheet (with progress), store + read, prefill from the draft.
     * [fillEmptyOnly] is for the in-sheet chip — never overwrite what the user already typed.
     */
    fun applyCapturedReceipt(sourcePath: String, fillEmptyOnly: Boolean) {
        viewModelScope.launch {
            if (!fillEmptyOnly) {
                editingOriginal = null
                val base = settings.observeBaseCurrency().first()
                val accountList = accounts.observeAll().first()
                val day = LocalDate.now(clock)
                _state.value = fresh {
                    copy(
                        phase = SheetPhase.ReadingReceipt,
                        currency = accountList.firstOrNull()?.currency ?: base,
                        accountId = accountList.firstOrNull()?.id,
                        date = day,
                        today = day,
                        accounts = accountList,
                    )
                }
            } else {
                _state.update { it.copy(phase = SheetPhase.ReadingReceipt) }
            }
            val ready = try {
                scanOrchestrator.processCaptured(sourcePath)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The image could not even be stored (disk full, unreadable source): back to the
                // form with a message, never a crash or a spinner that never ends.
                null
            }
            if (ready == null) {
                _state.update { it.copy(phase = SheetPhase.Editing, notice = QuickAddNotice.ReceiptFailed(++nextToken)) }
            } else {
                applyScanReady(ready, fillEmptyOnly)
            }
        }
    }

    /** A picked or shared image could not be read at all. */
    fun reportReceiptFailed() {
        _state.update { it.copy(notice = QuickAddNotice.ReceiptFailed(++nextToken)) }
    }

    fun clearReceipt() {
        _state.update {
            it.copy(receiptPath = null, receiptId = null, receiptEngineLabel = null)
        }
    }

    fun dismiss() {
        editingOriginal = null
        _state.update {
            it.copy(phase = SheetPhase.Hidden, mode = QuickAddMode.New, showNoteEditor = false)
        }
    }

    fun selectKind(kind: TransactionKind) {
        _state.update {
            // Only income refunds an expense: switching away drops the link.
            val income = kind == TransactionKind.INCOME
            it.copy(
                kind = kind,
                chargedText = if (kind == it.kind) it.chargedText else "",
                selectedCategoryId = null,
                refundTarget = it.refundTarget.takeIf { income },
                danglingRefundOf = it.danglingRefundOf.takeIf { income },
            ).withTransferCurrency()
        }
        refreshCategories()
    }

    /**
     * A transfer moves money in its accounts' currency. While no amount is typed the form takes
     * the source account's currency, so a foreign currency left by a receipt or a draft can be
     * replaced by clearing the amount. A typed amount is never relabelled: that would invent a
     * conversion, so the sheet names the mismatch instead.
     */
    private fun QuickAddUiState.withTransferCurrency(): QuickAddUiState {
        if (kind != TransactionKind.TRANSFER || money().minor != 0L) return this
        val from = accounts.firstOrNull { it.id == accountId } ?: return this
        return copy(currency = from.currency)
    }

    fun digit(d: Char) = updateAmount { it.appendDigit(d) }
    fun decimal() = updateAmount { it.appendDecimal() }
    fun backspace() = updateAmount { it.backspace() }

    /** Long-press on backspace: start the amount over. */
    fun clearAmount() = updateAmount { AmountDraft() }

    fun selectCategory(id: Long) {
        _state.update { state ->
            // The marker labels a recommendation, so it cannot outlive the user's own choice: once
            // they pick a different chip, keeping "Suggested" on another one asks them to compare
            // a recommendation they just declined with the choice they made.
            val suggested = if (state.suggestedCategoryId == id) state.suggestedCategoryId else null
            state.copy(selectedCategoryId = id, suggestedCategoryId = suggested)
        }
    }

    /**
     * Picks the account. The amount follows the account's currency only while it was in the old
     * account's currency: a foreign amount from a receipt, a draft or an edit keeps its currency.
     * A transfer with a typed amount never follows: relabelling €50 as $50 would invent a
     * conversion, so the sheet names the mismatch until the amount is cleared or retyped.
     */
    fun setAccount(id: Long) {
        _state.update { s ->
            val previous = s.accounts.firstOrNull { it.id == s.accountId }
            val next = s.accounts.firstOrNull { it.id == id }
            val typedTransfer = s.kind == TransactionKind.TRANSFER && s.money().minor != 0L
            val followAccount = next != null && !typedTransfer &&
                (previous == null || s.currency == previous.currency)
            // The typed charge stays with the currency it was written in (see chargedCurrency):
            // a tap on another account and back must not lose it, and it only applies while the
            // selected account holds that currency.
            s.copy(accountId = id, currency = if (followAccount) next.currency else s.currency)
                .withTransferCurrency()
        }
    }

    fun setToAccount(id: Long) {
        _state.update { it.copy(toAccountId = id) }
    }

    fun setDate(date: LocalDate) {
        _state.update { it.copy(date = date) }
    }

    fun setChargedText(text: String) {
        _state.update { it.copy(chargedText = text, chargedCurrency = it.chargeCurrency) }
    }

    private fun Money?.toEntryText(): String {
        if (this == null) return ""
        val locale = appContext.resources.configuration.locales[0] ?: Locale.getDefault()
        return MoneyFormatter(locale).parts(this).copy(symbol = "").text
    }

    fun setNote(note: String?) {
        _state.update { it.copy(note = note?.ifBlank { null }, showNoteEditor = false) }
    }

    fun toggleNoteEditor(show: Boolean) {
        _state.update { it.copy(showNoteEditor = show) }
    }

    /**
     * Commits the sheet.
     *
     * An edit fixes only what the user touched: the original keeps its time of day (the date chip
     * may still move the day), its provenance, tags and receipt. Two invariants decide the rest:
     * - the sheet cannot edit a split, so a create always writes none; an edit keeps the stored
     *   breakdown only while the total still matches it, because a split must sum to the amount;
     * - a recurring link is anchored to one occurrence, so moving the day detaches the row
     *   (clearing [Transaction.recurringId]) instead of colliding with the unique
     *   `(recurringId, occurredAt)` occurrence.
     *
     * A reviewed capture that looks like a movement already recorded is not booked: the sheet asks
     * ([QuickAddUiState.duplicate]), checked against what the sheet shows now, edits included.
     */
    fun save() = save(checkDuplicates = true)

    /** The movement a save writes, and how it treated the splits it could not show. */
    private data class Built(
        val tx: Transaction,
        val existing: Transaction?,
        val splitsScaled: Boolean,
        val splitsDropped: Boolean,
    )

    private suspend fun build(s: QuickAddUiState, accountId: Long): Built {
        val mode = s.mode
        val editingId = (mode as? QuickAddMode.Edit)?.id
        val existing = editingId?.let { editingOriginal ?: transactions.get(it) }
        val day = s.date ?: LocalDate.now(clock)
        val captured = reviewedCapture.takeIf { mode is QuickAddMode.FromInbox }
        val occurred = if (captured != null) {
            InboxBookingRules.reviewedAt(captured, day)
        } else {
            day.atTime(existing?.occurredAt?.toLocalTime() ?: LocalDateTime.now(clock).toLocalTime())
        }
        val money = s.money()
        val modelKind = s.kind.toModel()
        val dayMoved = existing != null && day != existing.occurredAt.toLocalDate()
        val categoryId = if (modelKind == ModelKind.TRANSFER) null else s.selectedCategoryId
        // Splits have no editor yet. They are never dropped silently: a category change only
        // moves the parent category, and an amount change rescales the stored breakdown in
        // proportion (the sheet says it will). A kind change is the one incompatible edit,
        // because a transfer has no expense breakdown at all; the sheet's split line has
        // already told the user there is one. Never invent splits on create.
        val splitSource = existing?.splits.orEmpty()
        val splitsScaled = existing != null &&
            splitSource.isNotEmpty() &&
            modelKind == ModelKind.EXPENSE &&
            existing.kind == ModelKind.EXPENSE &&
            money != existing.amount
        val splits = if (existing == null || splitSource.isEmpty()) {
            emptyList()
        } else if (modelKind != ModelKind.EXPENSE || existing.kind != ModelKind.EXPENSE) {
            emptyList()
        } else if (money == existing.amount) {
            splitSource
        } else {
            SplitAllocator.scaleTo(splitSource, money)
        }
        val splitsDropped = existing != null && splitSource.isNotEmpty() && splits.isEmpty()
        val tx = Transaction(
            id = editingId ?: 0L,
            kind = modelKind,
            amount = money,
            chargedAmount = s.chargedAmount,
            accountId = accountId,
            toAccountId = if (modelKind == ModelKind.TRANSFER) s.toAccountId else null,
            categoryId = categoryId,
            splits = splits,
            merchant = s.merchant,
            note = s.note,
            tags = existing?.tags ?: emptySet(),
            occurredAt = occurred,
            receiptId = s.receiptId,
            recurringId = existing?.recurringId?.takeIf { !dayMoved },
            refundOf = (s.refundTarget?.expense?.id ?: s.danglingRefundOf).takeIf { modelKind == ModelKind.INCOME },
            source = existing?.source
                ?: if (mode is QuickAddMode.FromInbox) TransactionSource.NOTIFICATION else TransactionSource.MANUAL,
        )
        return Built(tx, existing, splitsScaled, splitsDropped)
    }

    private fun bookingOf(tx: Transaction) =
        PendingBooking(tx.kind, tx.amount, tx.accountId, tx.merchant, tx.occurredAt, tx.toAccountId, tx.chargedAmount)

    private suspend fun findDuplicate(tx: Transaction): Transaction? = try {
        duplicates.find(bookingOf(tx))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // A failed read is no evidence: the save goes ahead as it always did.
        null
    }

    private fun save(checkDuplicates: Boolean) {
        val s = _state.value
        // Only an editable, valid form saves; entering Saving makes a second tap a no-op.
        if (!s.canSave) return
        val accountId = s.accountId ?: return
        _state.update { it.copy(phase = SheetPhase.Saving) }
        val mode = s.mode
        viewModelScope.launch {
            val built = build(s, accountId)
            val tx = built.tx
            if (checkDuplicates && mode is QuickAddMode.FromInbox) {
                val match = findDuplicate(tx)
                if (match != null) {
                    ask(mode.inboxId, tx, match)
                    return@launch
                }
            }
            val written = try {
                if (mode is QuickAddMode.FromInbox) {
                    // Claim, booking and link in one write. The notification's Add (or the
                    // in-app confirm) may have booked this capture while the sheet was open.
                    inboxLedger.accept(mode.inboxId, tx)
                } else {
                    // The refund rule again, inside the write, against what is stored now: the
                    // form validated a snapshot, and another refund may have been linked since.
                    when (val checked = transactions.upsertChecked(tx)) {
                        is CheckedWrite.Written -> InboxAcceptResult.Booked(checked.id)
                        is CheckedWrite.Refused -> throw RefundRuleException(checked.problem)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: RefundRuleException) {
                // Nothing was written: the form reloads what is stored and names the reason.
                refreshRefundSnapshot()
                _state.update { it.copy(phase = SheetPhase.Editing) }
                return@launch
            } catch (_: Exception) {
                // The write failed: give the form back untouched so nothing typed is lost.
                _state.update { it.copy(phase = SheetPhase.Editing) }
                return@launch
            }
            val id = when (written) {
                is InboxAcceptResult.Booked -> written.transactionId
                InboxAcceptResult.AlreadyHandled -> {
                    closeAlreadyHandled()
                    return@launch
                }
            }
            if (!s.merchant.isNullOrBlank() && s.selectedCategoryId != null) {
                categories.rememberMerchantCategory(s.merchant, s.selectedCategoryId)
            }
            editingOriginal = null
            // Every path gets "Saved · Undo"; what Undo means differs: an edit puts the snapshot
            // back, a create deletes the new row, a reviewed capture also goes back to the inbox.
            val action = when {
                built.existing != null -> UndoAction.Restore(built.existing)
                mode is QuickAddMode.FromInbox -> UndoAction.UnbookInbox(mode.inboxId, id)
                else -> UndoAction.DeleteCreated(id)
            }
            closeSaved(
                action,
                when {
                    built.splitsScaled -> SavedVariant.SplitsScaled
                    built.splitsDropped -> SavedVariant.SplitsDropped
                    else -> SavedVariant.Plain
                },
            )
        }
    }

    private fun closeSaved(action: UndoAction, variant: SavedVariant) {
        val token = ++nextToken
        undoable = token to action
        reviewedCapture = null
        _state.update {
            it.copy(phase = SheetPhase.Hidden, mode = QuickAddMode.New, notice = QuickAddNotice.Saved(token, variant))
        }
    }

    /** The capture was handled elsewhere first: nothing was written, and the sheet says so as it closes. */
    private fun closeAlreadyHandled() {
        editingOriginal = null
        reviewedCapture = null
        clearQuestion()
        _state.update {
            it.copy(
                phase = SheetPhase.Hidden,
                mode = QuickAddMode.New,
                notice = QuickAddNotice.AlreadyHandled(++nextToken),
            )
        }
    }

    private fun ask(inboxId: Long, tx: Transaction, match: Transaction) {
        val prompt = DuplicatePrompt.of(inboxId, bookingOf(tx), match, today = LocalDate.now(clock))
        questionBooking = tx
        saveQuestion(inboxId)
        _state.update { it.copy(phase = SheetPhase.Editing, duplicate = prompt) }
    }

    /**
     * «Already recorded» on a reviewed capture: it is dismissed and tied to the movement it
     * repeats, nothing is booked, and the sheet closes. If that movement went away (or was tied
     * to another capture) while the question was open, the answer no longer holds: the capture
     * is booked as the sheet shows it, with Undo.
     */
    fun alreadyRecorded() {
        val prompt = _state.value.duplicate ?: return
        val fallback = questionBooking ?: return
        _state.update { it.copy(duplicate = null, phase = SheetPhase.Saving) }
        viewModelScope.launch {
            val result = try {
                inboxLedger.dismissAsDuplicate(prompt.inboxItemId, prompt.matchId, fallback)
            } catch (e: CancellationException) {
                throw e
            } catch (_: RefundRuleException) {
                // The booking it fell back to breaks the refund rule now: nothing was written,
                // and the form shows why instead of asking again.
                clearQuestion()
                refreshRefundSnapshot()
                _state.update { it.copy(phase = SheetPhase.Editing) }
                return@launch
            } catch (_: Exception) {
                // Nothing was written: the question comes back so the user can answer again.
                _state.update { it.copy(phase = SheetPhase.Editing, duplicate = prompt) }
                return@launch
            }
            clearQuestion()
            when (result) {
                DuplicateAnswerResult.Dismissed -> {
                    editingOriginal = null
                    reviewedCapture = null
                    _state.update { it.copy(phase = SheetPhase.Hidden, mode = QuickAddMode.New) }
                }
                is DuplicateAnswerResult.BookedInstead ->
                    closeSaved(UndoAction.UnbookInbox(prompt.inboxItemId, result.transactionId), SavedVariant.Plain)
                DuplicateAnswerResult.AlreadyHandled -> closeAlreadyHandled()
            }
        }
    }

    /** «Record anyway»: saves the sheet as it stands. */
    fun recordAnyway() {
        if (_state.value.duplicate == null) return
        clearQuestion()
        _state.update { it.copy(duplicate = null) }
        save(checkDuplicates = false)
    }

    /** The question was closed without an answer: the sheet stays open as it was. */
    fun closeDuplicate() {
        clearQuestion()
        _state.update { it.copy(duplicate = null) }
    }

    /**
     * Keeps the question and the inputs it compared, so a process death does not drop it. The
     * form is saved field by field; the comparison itself is rebuilt from storage on return.
     */
    private fun saveQuestion(inboxId: Long) {
        val s = _state.value
        savedState[KEY_INBOX] = inboxId
        savedState[KEY_KIND] = s.kind.name
        savedState[KEY_AMOUNT] = s.money().minor
        savedState[KEY_CURRENCY] = s.currency.value
        savedState[KEY_CHARGED_TEXT] = s.chargedText
        savedState[KEY_CHARGED_CURRENCY] = s.chargedCurrency?.value
        savedState[KEY_ACCOUNT] = s.accountId
        savedState[KEY_TO_ACCOUNT] = s.toAccountId
        savedState[KEY_CATEGORY] = s.selectedCategoryId
        savedState[KEY_MERCHANT] = s.merchant
        savedState[KEY_NOTE] = s.note
        savedState[KEY_DATE] = s.date?.toString()
        savedState[KEY_CAPTURED] = reviewedCapture?.toString()
    }

    private fun clearQuestion() {
        questionBooking = null
        for (key in QUESTION_KEYS) savedState.remove<Any>(key)
    }

    /**
     * After process death: the sheet comes back on the reviewed inputs and the question is asked
     * again against what is stored now. A capture handled meanwhile closes it; a capture that no
     * longer looks like a recorded movement leaves the sheet open, ready to save.
     */
    private fun restoreQuestion() {
        val inboxId = savedState.get<Long>(KEY_INBOX) ?: return
        val kind = savedState.get<String>(KEY_KIND)?.let { name -> TransactionKind.entries.firstOrNull { it.name == name } }
        val currency = savedState.get<String>(KEY_CURRENCY)?.let(::CurrencyCode)
        val minor = savedState.get<Long>(KEY_AMOUNT)
        if (kind == null || currency == null || minor == null) {
            clearQuestion()
            return
        }
        reviewedCapture = savedState.get<String>(KEY_CAPTURED)?.let(LocalDateTime::parse)
        val day = savedState.get<String>(KEY_DATE)?.let(LocalDate::parse)
        _state.value = fresh {
            copy(
                phase = SheetPhase.Saving,
                mode = QuickAddMode.FromInbox(inboxId),
                kind = kind,
                amount = AmountDraft.fromMoney(Money(minor, currency)),
                currency = currency,
                chargedText = savedState.get<String>(KEY_CHARGED_TEXT).orEmpty(),
                chargedCurrency = savedState.get<String>(KEY_CHARGED_CURRENCY)?.let(CurrencyCode::parse),
                accountId = savedState.get<Long>(KEY_ACCOUNT),
                toAccountId = savedState.get<Long>(KEY_TO_ACCOUNT),
                flagMissingDestination = kind == TransactionKind.TRANSFER,
                selectedCategoryId = savedState.get<Long>(KEY_CATEGORY),
                merchant = savedState.get<String>(KEY_MERCHANT),
                note = savedState.get<String>(KEY_NOTE),
                date = day,
                today = LocalDate.now(clock),
            )
        }
        viewModelScope.launch {
            val item = inbox.get(inboxId)
            if (item == null || item.status != InboxStatus.PENDING) {
                closeAlreadyHandled()
                return@launch
            }
            _state.update { it.copy(accounts = accounts.observeAll().first()) }
            val s = _state.value
            val accountId = s.accountId
            if (accountId == null) {
                clearQuestion()
                _state.update { it.copy(phase = SheetPhase.Editing) }
                return@launch
            }
            val tx = build(s, accountId).tx
            val match = findDuplicate(tx)
            if (match == null) {
                clearQuestion()
                _state.update { it.copy(phase = SheetPhase.Editing) }
            } else {
                ask(inboxId, tx, match)
            }
            refreshCategories()
        }
    }

    /** Undo on the snackbar for [token]: reverts exactly the action that snackbar offered. */
    fun undo(token: Long) {
        val (offered, action) = undoable ?: return
        if (offered != token) return
        undoable = null
        viewModelScope.launch {
            when (action) {
                is UndoAction.DeleteCreated -> transactions.delete(action.id)
                is UndoAction.Restore -> transactions.upsert(action.before)
                is UndoAction.Reinsert -> transactions.restore(action.deleted)
                // One write: the row goes and the capture is back in the inbox, untied.
                is UndoAction.UnbookInbox -> inboxLedger.undoAccept(action.inboxId, action.transactionId)
            }
        }
    }

    /**
     * The snackbar for [token] resolved (Undo, timeout, dismissed, or the screen went away). The
     * notice is cleared so it cannot replay, and its Undo expires. A newer notice is untouched.
     */
    fun acknowledgeNotice(token: Long) {
        if (undoable?.first == token) undoable = null
        _state.update { if (it.notice?.token == token) it.copy(notice = null) else it }
    }

    /**
     * «Refund of…»: lists recent expenses in the refund's currency, the same merchant first. Reads
     * only the candidate window ([RefundRules.CANDIDATE_DAYS] up to the refund's day) and the
     * refunds already linked to those expenses, never the whole journal.
     */
    fun openRefundPicker() {
        viewModelScope.launch {
            val s = _state.value
            val day = s.date ?: LocalDate.now(clock)
            // A credit typed in the account's own currency also finds a purchase in another
            // currency that was charged in it (the bank shows the credit as €9,10, the purchase as $10).
            val creditCurrency = s.accountCurrency?.takeIf { it == s.currency }
            val window = transactions.observe(
                TransactionFilter(from = day.minusDays(RefundRules.CANDIDATE_DAYS), to = day),
            ).first().filter {
                it.kind == ModelKind.EXPENSE &&
                    (it.amount.currency == s.currency || (creditCurrency != null && it.chargedAmount?.currency == creditCurrency))
            }
            val linked = transactions.refundsOf(window.map { it.id })
            val categoryList = categories.observeAll().first()
            val candidates = RefundRules.candidates(
                transactions = window + linked,
                currency = s.currency,
                merchant = s.merchant,
                on = day,
                refundId = s.editingId,
                keepId = s.refundTarget?.expense?.id,
                creditCurrency = creditCurrency,
            ).map { c ->
                RefundCandidateUi(
                    id = c.expense.id,
                    title = titleOf(c.expense, categoryList),
                    date = c.expense.occurredAt.toLocalDate(),
                    amount = c.expense.amount,
                    refundable = c.refundable,
                    charged = c.charged,
                )
            }
            _state.update { it.copy(refundCandidates = candidates) }
        }
    }

    fun closeRefundPicker() {
        _state.update { it.copy(refundCandidates = null) }
    }

    /**
     * Links the income to [expenseId]. An empty amount takes what is still refundable and an
     * empty merchant the expense's, so a full refund is two taps. A dangling link is replaced.
     */
    fun selectRefundTarget(expenseId: Long) {
        viewModelScope.launch {
            val expense = transactions.get(expenseId)?.takeIf { it.kind == ModelKind.EXPENSE } ?: return@launch
            val target = refundTarget(expense, refundId = _state.value.editingId)
            _state.update { s ->
                val refundable = RefundRules.refundable(expense, target.othersLinked)
                val creditCurrency = s.accountCurrency?.takeIf { it == s.currency }
                val viaCharge = expense.amount.currency != s.currency && creditCurrency != null &&
                    expense.chargedAmount?.currency == creditCurrency
                if (viaCharge) {
                    // The credit is what the bank shows, in the account's currency. The refund
                    // becomes the purchase's own pair: its original amount (prefilled in proportion
                    // to the charge, the user states the real one) with the credit as its charge.
                    val credit = s.money()
                    val original = RefundRules.originalOf(credit, expense, refundable) ?: refundable
                    s.copy(
                        refundTarget = target,
                        danglingRefundOf = null,
                        refundCandidates = null,
                        currency = expense.amount.currency,
                        amount = AmountDraft.fromMoney(original),
                        chargedText = if (credit.minor > 0L) credit.toEntryText() else "",
                        chargedCurrency = credit.currency.takeIf { credit.minor > 0L },
                        merchant = s.merchant ?: expense.merchant,
                    )
                } else {
                    val fill = s.money().minor == 0L && expense.amount.currency == s.currency
                    s.copy(
                        refundTarget = target,
                        danglingRefundOf = null,
                        refundCandidates = null,
                        amount = if (fill) AmountDraft.fromMoney(refundable) else s.amount,
                        merchant = s.merchant ?: expense.merchant,
                    )
                }
            }
        }
    }

    /** «Not a refund»: the income stays, unlinked (a dangling link is dropped too). */
    fun clearRefundTarget() {
        _state.update { it.copy(refundTarget = null, danglingRefundOf = null, refundCandidates = null) }
    }

    private suspend fun refundTarget(expense: Transaction, refundId: Long?): RefundTarget {
        val categoryList = categories.observeAll().first()
        return RefundTarget(
            expense = expense,
            title = titleOf(expense, categoryList),
            othersLinked = RefundLedger.linkedTotal(expense, transactions.refundsOf(listOf(expense.id)), excludingRefundId = refundId),
        )
    }

    /**
     * A save was refused by the refund rule on what is stored now: reload what the form checks
     * against (the target and its other refunds, or this expense's refunds), so the sheet names
     * the reason the write saw. A target deleted meanwhile is marked gone.
     */
    private suspend fun refreshRefundSnapshot() {
        val s = _state.value
        val target = s.refundTarget
        val refreshed = target?.let { current ->
            val stored = transactions.get(current.expense.id)?.takeIf { it.kind == ModelKind.EXPENSE }
            if (stored == null) current.copy(gone = true) else refundTarget(stored, refundId = s.editingId)
        }
        val editingId = s.editingId
        val own = if (editingId != null) transactions.refundsOf(listOf(editingId)) else emptyList()
        val currency = editingOriginal?.amount?.currency ?: s.currency
        val linked = Money(own.filter { it.amount.currency == currency }.sumOf { it.amount.minor }, currency)
        _state.update {
            it.copy(
                refundTarget = refreshed,
                linkedRefunds = linked.takeIf { m -> m.minor > 0L },
                firstRefundOn = own.minOfOrNull { r -> r.occurredAt.toLocalDate() },
            )
        }
    }

    private fun titleOf(tx: Transaction, categoryList: List<dev.antomanc.tameki.core.model.entity.Category>): String =
        TransactionTitle.of(
            merchant = tx.merchant,
            category = tx.categoryId?.let { id -> categoryList.firstOrNull { it.id == id } },
            account = null,
            note = tx.note,
            occurredAt = tx.occurredAt,
        )

    private fun applyScanReady(ready: ReceiptScanReady, fillEmptyOnly: Boolean) {
        val draft = ready.draft
        _state.update { current ->
            val resolvedAmount = draft.amount?.takeIf { !fillEmptyOnly || current.money().minor <= 0L }
            current.copy(
                phase = SheetPhase.Editing,
                amount = resolvedAmount?.let(AmountDraft::fromMoney) ?: current.amount,
                currency = resolvedAmount?.currency ?: current.currency,
                chargedText = current.chargedText.takeIf { resolvedAmount == null }.orEmpty(),
                merchant = if (fillEmptyOnly) current.merchant ?: draft.merchant else draft.merchant ?: current.merchant,
                note = if (fillEmptyOnly) {
                    current.note ?: draft.note ?: noteFromItems(draft)
                } else {
                    draft.note ?: noteFromItems(draft) ?: current.note
                },
                date = if (fillEmptyOnly) {
                    current.date ?: draft.occurredAt?.toLocalDate()
                } else {
                    draft.occurredAt?.toLocalDate() ?: current.date
                },
                receiptPath = ready.receiptPath,
                receiptId = ready.receiptId,
                receiptEngineLabel = ready.engine?.let { engineLabel(it) },
                notice = if (ready.readFailed) QuickAddNotice.ReceiptFailed(++nextToken) else current.notice,
            )
        }
        refreshCategories(hint = draft.categoryHint)
    }

    private fun noteFromItems(draft: TransactionDraft): String? {
        if (draft.items.isEmpty()) return null
        return draft.items.joinToString(separator = ", ") { it.name }.takeIf { it.isNotBlank() }
    }

    private fun updateAmount(block: (AmountDraft) -> AmountDraft) {
        _state.update { current ->
            if (current.phase == SheetPhase.Saving) {
                current
            } else {
                current.copy(amount = block(current.amount)).withTransferCurrency()
            }
        }
    }

    private fun refreshCategories(hint: String? = null) {
        viewModelScope.launch {
            val categoryList = categories.observeAll().first()
            val memory = categories.observeMerchantCategoryMemory().first()
            val recent = transactions.observe(TransactionFilter()).first().take(80)
            val s = _state.value
            val ranking = CategoryRanker.rankWithSuggestion(
                categories = categoryList,
                kind = categoryKind(s.kind),
                merchant = s.merchant,
                hint = hint,
                merchantMemory = memory,
                recent = recent,
                now = LocalDateTime.now(clock),
            )
            // Never guess a category from layout alone: only a real merchant / hint / memory
            // match may preselect a chip, so a cold start keeps its amount + Save clear. An edit
            // keeps the transaction's own category, and a transfer has none.
            val preselected = if (s.kind == TransactionKind.TRANSFER) null else ranking.suggestedId
            _state.update {
                it.copy(
                    categories = ranking.categories,
                    selectedCategoryId = it.selectedCategoryId ?: preselected,
                    suggestedCategoryId = ranking.suggestedId,
                )
            }
        }
    }

    /**
     * Deleting from the edit sheet: the sheet is the only place where a transaction is looked at
     * in full, so it is also where "this one is wrong" belongs. Kept for Undo, since DESIGN's
     * deletes are immediate but reversible.
     */
    fun deleteCurrent() {
        val id = _state.value.editingId ?: return
        if (_state.value.phase == SheetPhase.Saving) return
        _state.update { it.copy(phase = SheetPhase.Saving) }
        viewModelScope.launch {
            // The inbox ties go with the row and come back with it on Undo.
            val deleted = transactions.deleteForUndo(id)
            if (deleted == null) {
                _state.update { it.copy(phase = SheetPhase.Hidden, mode = QuickAddMode.New) }
                return@launch
            }
            editingOriginal = null
            // A delete supersedes the "Saved · Undo" that may still be on screen: its snapshot
            // would resurrect a row the user has just removed, so the new token replaces it.
            val token = ++nextToken
            undoable = token to UndoAction.Reinsert(deleted)
            _state.update {
                it.copy(
                    phase = SheetPhase.Hidden,
                    mode = QuickAddMode.New,
                    showNoteEditor = false,
                    notice = QuickAddNotice.Deleted(token),
                )
            }
        }
    }

    private fun copyReceipt(sourcePath: String): File {
        val dir = File(appContext.filesDir, "receipts").apply { mkdirs() }
        val dest = File(dir, "${UUID.randomUUID()}.jpg")
        File(sourcePath).inputStream().use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        return dest
    }

    private fun categoryKind(kind: TransactionKind): CategoryKind = when (kind) {
        TransactionKind.INCOME -> CategoryKind.INCOME
        else -> CategoryKind.EXPENSE
    }

    private fun engineLabel(engine: ReceiptEngine): String = when (engine) {
        ReceiptEngine.GEMINI_NANO -> "Gemini Nano"
        ReceiptEngine.ML_KIT_OCR -> "ML Kit"
        ReceiptEngine.HEURISTIC -> appContext.getString(R.string.activity_receipt_engine_heuristic)
    }

    private companion object {
        const val KEY_INBOX = "quickAdd.question.inboxId"
        const val KEY_KIND = "quickAdd.question.kind"
        const val KEY_AMOUNT = "quickAdd.question.amountMinor"
        const val KEY_CHARGED_TEXT = "quickAdd.question.chargedText"
        const val KEY_CHARGED_CURRENCY = "quickAdd.question.chargedCurrency"
        const val KEY_CURRENCY = "quickAdd.question.currency"
        const val KEY_ACCOUNT = "quickAdd.question.accountId"
        const val KEY_TO_ACCOUNT = "quickAdd.question.toAccountId"
        const val KEY_CATEGORY = "quickAdd.question.categoryId"
        const val KEY_MERCHANT = "quickAdd.question.merchant"
        const val KEY_NOTE = "quickAdd.question.note"
        const val KEY_DATE = "quickAdd.question.date"
        const val KEY_CAPTURED = "quickAdd.question.capturedAt"
        val QUESTION_KEYS = listOf(
            KEY_INBOX, KEY_KIND, KEY_AMOUNT, KEY_CURRENCY, KEY_CHARGED_TEXT, KEY_CHARGED_CURRENCY, KEY_ACCOUNT, KEY_TO_ACCOUNT,
            KEY_CATEGORY, KEY_MERCHANT, KEY_NOTE, KEY_DATE, KEY_CAPTURED,
        )
    }

    private fun ModelKind.toUi(): TransactionKind = when (this) {
        ModelKind.EXPENSE -> TransactionKind.EXPENSE
        ModelKind.INCOME -> TransactionKind.INCOME
        ModelKind.TRANSFER -> TransactionKind.TRANSFER
    }

    private fun TransactionKind.toModel(): ModelKind = when (this) {
        TransactionKind.EXPENSE -> ModelKind.EXPENSE
        TransactionKind.INCOME -> ModelKind.INCOME
        TransactionKind.TRANSFER -> ModelKind.TRANSFER
    }
}
