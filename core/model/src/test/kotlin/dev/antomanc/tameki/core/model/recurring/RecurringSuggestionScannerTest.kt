package dev.antomanc.tameki.core.model.recurring

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.repository.DayTotal
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.repository.RecurringSuggestionRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SuggestionScanPolicyTest {
    private val today = LocalDate.of(2026, 11, 20)

    private fun scanOn(date: LocalDate, marker: Long) = SuggestionScan(date, marker, emptyList())

    @Test
    fun theFirstScanIsAlwaysDue() {
        assertThat(SuggestionScanPolicy.isDue(null, journalMarker = 0, today = today)).isTrue()
    }

    @Test
    fun noNewMovementsMeansNoScanEvenAfterAWeek() {
        assertThat(SuggestionScanPolicy.isDue(scanOn(today.minusDays(30), 12), 12, today)).isFalse()
    }

    @Test
    fun newMovementsWaitForTheWeek() {
        assertThat(SuggestionScanPolicy.isDue(scanOn(today.minusDays(6), 12), 13, today)).isFalse()
        assertThat(SuggestionScanPolicy.isDue(scanOn(today.minusDays(7), 12), 13, today)).isTrue()
    }

    @Test
    fun aClockMovedBackDoesNotBlockScans() {
        assertThat(SuggestionScanPolicy.isDue(scanOn(today.plusDays(3), 12), 13, today)).isTrue()
    }
}

class RecurringSuggestionScannerTest {
    private val eur = CurrencyCode("EUR")
    private val today = LocalDate.of(2026, 11, 20)
    private val clock = Clock.fixed(today.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    private fun gym(id: Long, date: LocalDate) = Transaction(
        id = id,
        kind = TransactionKind.EXPENSE,
        amount = Money(3900, eur),
        accountId = 1,
        merchant = "Palestra FitLab",
        occurredAt = date.atTime(8, 0),
    )

    private val journal = MutableStateFlow(
        listOf(
            gym(1, LocalDate.of(2026, 9, 5)),
            gym(2, LocalDate.of(2026, 10, 5)),
            gym(3, LocalDate.of(2026, 11, 5)),
        ),
    )
    private val transactions = object : TransactionRepository {
        var sinceAsked: LocalDate? = null
        override fun observe(filter: TransactionFilter): Flow<List<Transaction>> =
            journal.map { list -> list.filter { filter.from == null || !it.occurredAt.toLocalDate().isBefore(filter.from) } }
        override fun observeDayTotals(filter: TransactionFilter): Flow<List<DayTotal>> = flowOf(emptyList())
        override suspend fun get(id: Long): Transaction? = journal.value.firstOrNull { it.id == id }
        override suspend fun upsert(transaction: Transaction): Long = transaction.id
        override suspend fun delete(id: Long) = Unit
        override suspend fun merchantExpensesSince(from: LocalDate, through: LocalDate): List<Transaction> {
            sinceAsked = from
            return super.merchantExpensesSince(from, through)
        }
    }
    private val recurrings = object : RecurringRepository {
        val plans = MutableStateFlow<List<Recurring>>(emptyList())
        override fun observeAll(): Flow<List<Recurring>> = plans
        override suspend fun get(id: Long): Recurring? = null
        override suspend fun upsert(recurring: Recurring): Long = 1
        override suspend fun delete(id: Long) = Unit
    }
    private val store = object : RecurringSuggestionRepository {
        val scan = MutableStateFlow<SuggestionScan?>(null)
        var saves = 0
        override fun observeScan(): Flow<SuggestionScan?> = scan
        override suspend fun saveScan(scan: SuggestionScan, generation: Long?): Boolean {
            saves++
            this.scan.value = scan
            return true
        }
        override suspend fun scanGeneration(): Long = 0L
        override suspend fun validate(candidates: List<dev.antomanc.tameki.core.model.recurring.RecurringCandidate>, today: LocalDate) = candidates
        override suspend fun clearScan() {
            scan.value = null
        }
        override fun observeDismissed(): Flow<Set<String>> = flowOf(emptySet())
        override suspend fun dismiss(key: String, on: LocalDate) = Unit
        override suspend fun undismiss(key: String) = Unit
    }

    private fun TestScope.scanner() = RecurringSuggestionScanner(
        transactions, recurrings, store, clock, scope = this, dispatcher = StandardTestDispatcher(testScheduler),
    )

    @Test
    fun openingRecurringScansTheFirstTimeAndStoresWhatItFound() = runTest {
        scanner().onRecurringOpened()
        advanceUntilIdle()

        val scan = store.scan.value
        assertThat(scan?.scannedOn).isEqualTo(today)
        assertThat(scan?.journalMarker).isEqualTo(3)
        assertThat(scan?.candidates?.map { it.name }).containsExactly("Palestra FitLab")
        assertThat(transactions.sinceAsked).isEqualTo(LocalDate.of(2025, 10, 20))
    }

    @Test
    fun openingAgainBeforeAWeekDoesNotScan() = runTest {
        val scanner = scanner()
        scanner.onRecurringOpened()
        advanceUntilIdle()
        journal.value = journal.value + gym(4, LocalDate.of(2026, 11, 19))

        scanner.onRecurringOpened()
        advanceUntilIdle()

        assertThat(store.saves).isEqualTo(1)
    }

    @Test
    fun anImportScansAtOnce() = runTest {
        val scanner = scanner()
        scanner.onRecurringOpened()
        advanceUntilIdle()
        journal.value = journal.value + gym(4, LocalDate.of(2026, 11, 19))

        scanner.onJournalImported()
        advanceUntilIdle()

        assertThat(store.saves).isEqualTo(2)
        assertThat(store.scan.value?.journalMarker).isEqualTo(4)
    }
}
