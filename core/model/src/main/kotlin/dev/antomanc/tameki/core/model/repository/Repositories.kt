package dev.antomanc.tameki.core.model.repository

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.Budget
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.Goal
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Receipt
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.insight.InsightRules
import dev.antomanc.tameki.core.model.recurring.RecurringCandidate
import dev.antomanc.tameki.core.model.recurring.SuggestionScan
import dev.antomanc.tameki.core.model.refund.RefundProblem
import dev.antomanc.tameki.core.model.refund.RefundRules
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Persistence boundary for accounts; Room implements this in core:data. */
interface AccountRepository {
    fun observeAll(includeArchived: Boolean = false): Flow<List<Account>>
    suspend fun get(id: Long): Account?
    suspend fun upsert(account: Account): Long
    suspend fun archive(id: Long, archived: Boolean)
}

interface CategoryRepository {
    fun observeAll(includeArchived: Boolean = false): Flow<List<Category>>
    suspend fun get(id: Long): Category?
    suspend fun upsert(category: Category): Long
    suspend fun archive(id: Long, archived: Boolean)

    /** Merchant → categoryId memory for [dev.antomanc.tameki.core.model.entity.CategoryMatcher]. */
    fun observeMerchantCategoryMemory(): Flow<Map<String, Long>>
    suspend fun rememberMerchantCategory(merchant: String, categoryId: Long)
}

data class TransactionFilter(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    /** Either side of a transfer, or the posting account for other movements. */
    val accountId: Long? = null,
    val categoryId: Long? = null,
    val text: String? = null,
    val tag: String? = null,
    val source: TransactionSource? = null,
    /**
     * Only stored transfers that break [dev.antomanc.tameki.core.model.entity.TransferRules]
     * (null, unknown or archived destination, unknown source, same account on both sides, or an
     * amount currency different from either account's). Selected by the database, not in memory.
     */
    val transfersToFix: Boolean = false,
)

/** Expense/income totals for one calendar day in a single currency (caller converts if needed). */
data class DayTotal(
    val date: LocalDate,
    val currency: CurrencyCode,
    val expense: Money,
    val income: Money,
)

interface TransactionRepository {
    fun observe(filter: TransactionFilter = TransactionFilter()): Flow<List<Transaction>>

    /**
     * Expenses from [from] through [through], inclusive, with a merchant and no recurring link.
     * Room selects them without splits or tags.
     */
    suspend fun merchantExpensesSince(from: LocalDate, through: LocalDate): List<Transaction> =
        observe(TransactionFilter(from = from, to = through)).first().filter {
            it.kind == TransactionKind.EXPENSE && it.toAccountId == null && it.recurringId == null && it.merchant != null
        }

    /** The newest movement's id, 0 for an empty journal: how a scan tells new movements arrived. */
    suspend fun latestId(): Long = observe().first().maxOfOrNull { it.id } ?: 0L

    /**
     * How many stored transfers break the transfer rule. Room counts them in SQL; the default
     * serves test doubles, which honour [TransactionFilter.transfersToFix] in [observe].
     */
    fun observeTransfersToFixCount(): Flow<Int> =
        observe(TransactionFilter(transfersToFix = true)).map { it.size }
    fun observeDayTotals(filter: TransactionFilter = TransactionFilter()): Flow<List<DayTotal>>
    suspend fun get(id: Long): Transaction?
    suspend fun upsert(transaction: Transaction): Long

    /**
     * Deletes [id]. An inbox item tied to it keeps its status but loses the tie: no link ever
     * points at a movement that is gone.
     */
    suspend fun delete(id: Long)

    /**
     * Deletes [id] like [delete] and returns what [restore] needs to undo it, the inbox ties
     * included; null when there is no such movement. The default serves test doubles.
     */
    suspend fun deleteForUndo(id: Long): DeletedTransaction? {
        val transaction = get(id) ?: return null
        delete(id)
        return DeletedTransaction(transaction)
    }

    /** Undo of [deleteForUndo]: the movement comes back with its id, and its inbox items are tied to it again. */
    suspend fun restore(deleted: DeletedTransaction): Long = upsert(deleted.transaction)

    /**
     * The stored refunds (INCOME rows with [Transaction.refundOf]) of the expenses [expenseIds].
     * Room reads them through the `refundOf` index; the default serves test doubles.
     */
    suspend fun refundsOf(expenseIds: Collection<Long>): List<Transaction> {
        if (expenseIds.isEmpty()) return emptyList()
        val ids = expenseIds.toSet()
        return observe().first().filter { it.kind == TransactionKind.INCOME && it.refundOf in ids }
    }

    /**
     * Writes [transaction] like [upsert] after [RefundRules.checkWrite] passes against what is
     * stored at that moment: Room runs the check and the write in one transaction, so a refund
     * linked elsewhere since the sheet opened cannot slip past the rule. The default serves test
     * doubles.
     */
    suspend fun upsertChecked(transaction: Transaction): CheckedWrite {
        val problem = refundWriteProblem(transaction)
        return if (problem != null) CheckedWrite.Refused(problem) else CheckedWrite.Written(upsert(transaction))
    }

    /**
     * Writes an import in one go: [rows] in order, then each refund at index `i` of
     * [refundTargets] linked to the row its value names. Room commits all of it or nothing, so an
     * interrupted import never leaves a refund behind as plain income. Returns the new ids, in
     * the order of [rows]. The default serves test doubles.
     */
    suspend fun importLinked(rows: List<Transaction>, refundTargets: Map<Int, Int>): List<Long> {
        val ids = rows.map { upsert(it.copy(refundOf = null)) }
        for ((refund, expense) in refundTargets) {
            val id = ids.getOrNull(refund) ?: continue
            val expenseId = ids.getOrNull(expense) ?: continue
            upsert(rows[refund].copy(id = id, refundOf = expenseId))
        }
        return ids
    }
}

/** What [TransactionRepository.upsertChecked] did. */
sealed interface CheckedWrite {
    data class Written(val id: Long) : CheckedWrite

    /** Nothing was written: what is stored now breaks the refund rule. */
    data class Refused(val problem: RefundProblem) : CheckedWrite
}

/**
 * What [dev.antomanc.tameki.core.model.refund.RefundLedger.credits] needs beside [rows] to read
 * the refunds among them: the expenses they refund (any date) and every stored refund of those
 * expenses (earlier ones count toward the cap). Read by id and through the `refundOf` index, so a
 * screen showing a window of the journal never loads the whole history for its refunds.
 */
suspend fun TransactionRepository.refundContext(rows: List<Transaction>): List<Transaction> {
    val targets = rows.asSequence()
        .filter { it.kind == TransactionKind.INCOME }
        .mapNotNull { it.refundOf }
        .distinct()
        .toList()
    if (targets.isEmpty()) return emptyList()
    val byId = rows.associateBy { it.id }
    val expenses = targets.mapNotNull { byId[it] ?: get(it) }
    return (expenses + refundsOf(targets)).distinctBy { it.id }
}

/** [rows] and their [refundContext], each row once: the journal a ledger over [rows] reads. */
suspend fun TransactionRepository.withRefundContext(rows: List<Transaction>): List<Transaction> {
    val extra = refundContext(rows)
    if (extra.isEmpty()) return rows
    val ids = rows.mapTo(HashSet()) { it.id }
    return rows + extra.filter { it.id !in ids }
}

/** [RefundRules.checkWrite] for [transaction] against what [this] stores now. */
suspend fun TransactionRepository.refundWriteProblem(transaction: Transaction): RefundProblem? {
    val previous = transaction.id.takeIf { it != 0L }?.let { get(it) }
    val link = transaction.refundOf.takeIf { transaction.kind == TransactionKind.INCOME }
    val target = link?.let { get(it) }
    val targetRefunds = link?.let { refundsOf(listOf(it)) }.orEmpty()
    val own = if (transaction.id != 0L) refundsOf(listOf(transaction.id)) else emptyList()
    if (link == null && own.isEmpty()) return null
    return RefundRules.checkWrite(transaction, previous, target, targetRefunds, own)
}

/** A deleted movement and the inbox items that were tied to it, kept for Undo. */
data class DeletedTransaction(
    val transaction: Transaction,
    val inboxItemIds: Set<Long> = emptySet(),
)

interface RecurringRepository {
    fun observeAll(): Flow<List<Recurring>>
    suspend fun get(id: Long): Recurring?
    suspend fun upsert(recurring: Recurring): Long
    suspend fun answerSuggestion(recurring: Recurring, key: String, on: LocalDate): Long =
        throw UnsupportedOperationException("This repository cannot write suggestion answers")
    suspend fun delete(id: Long)
}

/**
 * What recurring detection remembers: the last scan's candidates (a cache, rebuilt by the next
 * scan) and the patterns the user dismissed or turned into a plan (user data, kept in backups).
 */
interface RecurringSuggestionRepository {
    fun observeScan(): Flow<SuggestionScan?>
    suspend fun saveScan(scan: SuggestionScan, generation: Long? = null): Boolean
    suspend fun scanGeneration(): Long

    /** Checks only cited movements and their accounts against the current journal. */
    suspend fun validate(candidates: List<RecurringCandidate>, today: LocalDate): List<RecurringCandidate>

    /** Forgets the cached scan, so the next opening of Recurring scans again (after a restore). */
    suspend fun clearScan()

    /** Keys ([RecurringCandidate.key]) the user dismissed or created a plan from. */
    fun observeDismissed(): Flow<Set<String>>
    suspend fun dismiss(key: String, on: LocalDate)

    /** Undo of [dismiss]. */
    suspend fun undismiss(key: String)
}

/** The candidate [key] from the last scan, or null. */
suspend fun RecurringSuggestionRepository.candidate(key: String): RecurringCandidate? =
    observeScan().first()?.candidates?.firstOrNull { it.key == key }

interface BudgetRepository {
    fun observeAll(): Flow<List<Budget>>
    suspend fun get(id: Long): Budget?
    suspend fun upsert(budget: Budget): Long
    suspend fun delete(id: Long)
}

interface GoalRepository {
    fun observeAll(includeArchived: Boolean = false): Flow<List<Goal>>
    suspend fun get(id: Long): Goal?
    suspend fun upsert(goal: Goal): Long
    suspend fun archive(id: Long, archived: Boolean)
}

interface ReceiptRepository {
    fun observeAll(): Flow<List<Receipt>>
    suspend fun get(id: Long): Receipt?
    suspend fun upsert(receipt: Receipt): Long
    suspend fun delete(id: Long)
}

interface InboxRepository {
    fun observe(status: InboxStatus? = InboxStatus.PENDING): Flow<List<InboxItem>>
    suspend fun get(id: Long): InboxItem?
    suspend fun upsert(item: InboxItem): Long
    suspend fun setStatus(id: Long, status: InboxStatus)

    /**
     * Moves [id] from [from] to [to] only if it is still in [from], atomically. True when this
     * call made the change: two taps (or the notification's Add and the in-app Accept) racing on
     * one capture book it once. The default is for in-memory fakes; storage overrides it.
     */
    suspend fun claim(id: Long, from: InboxStatus, to: InboxStatus): Boolean {
        val item = get(id) ?: return false
        if (item.status != from) return false
        setStatus(id, to)
        return true
    }

    /**
     * Ties [id] to the movement it stands for: the one it was booked as, or the one the user
     * confirmed it repeats. Moving the item back to PENDING clears the tie.
     */
    suspend fun link(id: Long, transactionId: Long) {
        val item = get(id) ?: return
        upsert(item.copy(transactionId = transactionId))
    }

    /** Every movement some inbox item is tied to; none of them is offered as a duplicate again. */
    suspend fun linkedTransactionIds(): Set<Long> =
        observe(null).first().mapNotNullTo(mutableSetOf()) { it.transactionId }
}

/**
 * App-wide preferences. Insight rule knobs live here so the Risparmia screen stays pure.
 */
interface SettingsRepository {
    fun observeBaseCurrency(): Flow<CurrencyCode>
    suspend fun setBaseCurrency(currency: CurrencyCode)

    fun observeTheme(): Flow<String>
    suspend fun setTheme(theme: String)

    fun observeDynamicColor(): Flow<Boolean>
    suspend fun setDynamicColor(enabled: Boolean)

    fun observeLockEnabled(): Flow<Boolean>
    suspend fun setLockEnabled(enabled: Boolean)

    /** Today opens with balances masked until the user reveals them. Off by default. */
    fun observeHideBalancesOnOpen(): Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false)
    suspend fun setHideBalancesOnOpen(enabled: Boolean) = Unit

    fun observeRemindersEnabled(): Flow<Boolean> = kotlinx.coroutines.flow.flowOf(true)
    suspend fun setRemindersEnabled(enabled: Boolean) = Unit

    fun observeDefaultRemindDays(): Flow<Int> = kotlinx.coroutines.flow.flowOf(2)
    suspend fun setDefaultRemindDays(days: Int) = Unit

    fun observeNotificationCaptureEnabled(): Flow<Boolean>
    suspend fun setNotificationCaptureEnabled(enabled: Boolean)

    fun observeNotificationAllowlist(): Flow<Set<String>>
    suspend fun setNotificationAllowlist(packages: Set<String>)

    fun observeRecentNotificationPackages(): Flow<List<String>> = kotlinx.coroutines.flow.flowOf(emptyList())
    suspend fun recordRecentNotificationPackage(packageName: String) = Unit

    fun observeSilentAutomationSaves(): Flow<Boolean>
    suspend fun setSilentAutomationSaves(enabled: Boolean)

    fun observeInsightRules(): Flow<InsightRules>
    suspend fun setInsightRules(rules: InsightRules)

    fun observeOnboardingDone(): Flow<Boolean>
    suspend fun setOnboardingDone(done: Boolean)

    fun observeAutoBackupLastSuccessAt(): Flow<Instant?>
    suspend fun setAutoBackupLastSuccessAt(at: Instant?)

    fun observeAutoBackupLastFailureAt(): Flow<Instant?>
    suspend fun setAutoBackupLastFailureAt(at: Instant?)

    fun observeAutoBackupLastFailureReason(): Flow<String?>
    suspend fun setAutoBackupLastFailureReason(reason: String?)
}
