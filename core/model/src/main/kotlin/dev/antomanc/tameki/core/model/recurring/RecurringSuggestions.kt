package dev.antomanc.tameki.core.model.recurring

import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.repository.RecurringSuggestionRepository
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The result of the last detection: when it ran, the journal it saw ([journalMarker], the newest
 * movement id) and what it found. The Recurring tab reads this, so opening it costs no scan.
 */
data class SuggestionScan(
    val scannedOn: LocalDate,
    val journalMarker: Long,
    val candidates: List<RecurringCandidate>,
)

/** When a scan is worth running (pure). */
object SuggestionScanPolicy {
    /** Days between two scans that nothing forced. */
    const val INTERVAL_DAYS: Long = 7

    /**
     * True for the first scan ever, and afterwards at most once every [INTERVAL_DAYS] and only when
     * the journal has new movements. A clock moved back counts as time passed: nothing waits on a
     * date in the future.
     */
    fun isDue(last: SuggestionScan?, journalMarker: Long, today: LocalDate): Boolean {
        if (last == null) return true
        if (journalMarker == last.journalMarker) return false
        return today.isBefore(last.scannedOn) || !today.isBefore(last.scannedOn.plusDays(INTERVAL_DAYS))
    }
}

/** What may start a detection; implemented by [RecurringSuggestionScanner], faked in screen tests. */
interface RecurringSuggestionScans {
    /** The user opened Recurring: scan if [SuggestionScanPolicy] says it is due. */
    fun onRecurringOpened()

    /** A CSV or AI import wrote movements: scan now. */
    fun onJournalImported()
}

/**
 * Runs [RecurringDetector] on the device, never over the network. Work starts in [scope] (the
 * app's, so leaving a screen does not cancel it) and the matching runs on [dispatcher], off the
 * main thread. One scan at a time; the journal read is limited to the lookback window's expenses.
 */
class RecurringSuggestionScanner(
    private val transactions: TransactionRepository,
    private val recurrings: RecurringRepository,
    private val suggestions: RecurringSuggestionRepository,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val rules: DetectionRules = DetectionRules(),
) : RecurringSuggestionScans {
    private val mutex = Mutex()

    override fun onRecurringOpened() {
        scope.launch { scan(force = false) }
    }

    override fun onJournalImported() {
        scope.launch { scan(force = true) }
    }

    /** Scans when due (or [force]d) and stores the result; true when a scan ran and was stored. */
    suspend fun scan(force: Boolean): Boolean = mutex.withLock {
        runCatchingCancellable {
            val today = LocalDate.now(clock)
            val generation = suggestions.scanGeneration()
            val marker = transactions.latestId()
            val last = suggestions.observeScan().first()
            if (!force && !SuggestionScanPolicy.isDue(last, marker, today)) return@runCatchingCancellable false
            val expenses = transactions.merchantExpensesSince(RecurringDetector.lookbackStart(today, rules), today)
            val plans = recurrings.observeAll().first()
            val found = withContext(dispatcher) { RecurringDetector.detect(expenses, plans, today, rules) }
            suggestions.saveScan(SuggestionScan(today, marker, found), generation)
        }.getOrDefault(false)
    }
}
