package dev.antomanc.tameki.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.backup.BackupServiceImpl
import dev.antomanc.tameki.core.data.backup.InMemoryBackupPasswordStore
import dev.antomanc.tameki.core.data.repository.RecurringSuggestionRepositoryImpl
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.recurring.CandidateCharge
import dev.antomanc.tameki.core.model.recurring.RecurringCandidate
import dev.antomanc.tameki.core.model.recurring.SuggestionScan
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import dev.antomanc.tameki.core.model.recurring.RecurringDetector
import dev.antomanc.tameki.core.model.recurring.RecurringSuggestionScanner
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

/** Dismissals are user data in Room and in backups; the scan is a cache a restore drops. */
class RecurringSuggestionRepositoryTest : DbTestRule() {
    private val eur = CurrencyCode("EUR")
    private lateinit var suggestions: RecurringSuggestionRepositoryImpl

    @Before
    fun initSuggestions() {
        val file = File.createTempFile("suggestions", ".preferences_pb").also { it.delete() }
        suggestions = RecurringSuggestionRepositoryImpl(
            db,
            PreferenceDataStoreFactory.create(produceFile = { file }),
        )
    }

    private val candidate = RecurringCandidate(
        key = "palestra fitlab|1|3900|EUR",
        name = "Palestra FitLab",
        amount = Money(3900, eur),
        accountId = 1,
        categoryId = 7,
        charges = listOf(
            CandidateCharge(1, LocalDate.of(2026, 9, 5)),
            CandidateCharge(2, LocalDate.of(2026, 10, 5)),
            CandidateCharge(3, LocalDate.of(2026, 11, 5)),
        ),
        nextDate = LocalDate.of(2026, 12, 5),
        anchorDay = 5,
    )

    @Test
    fun aScanReadsBackAsItWasSavedAndClears() = runTest {
        assertThat(suggestions.observeScan().first()).isNull()
        val scan = SuggestionScan(LocalDate.of(2026, 11, 20), 3, listOf(candidate))

        suggestions.saveScan(scan)
        assertThat(suggestions.observeScan().first()).isEqualTo(scan)

        suggestions.clearScan()
        assertThat(suggestions.observeScan().first()).isNull()
    }

    @Test
    fun dismissAndUndo() = runTest {
        suggestions.dismiss(candidate.key, LocalDate.of(2026, 11, 20))
        suggestions.dismiss(candidate.key, LocalDate.of(2026, 11, 21))
        assertThat(suggestions.observeDismissed().first()).containsExactly(candidate.key)

        suggestions.undismiss(candidate.key)
        assertThat(suggestions.observeDismissed().first()).isEmpty()
    }

    @Test
    fun detectionReadsOnlyMerchantExpensesInTheWindow() = runTest {
        val card = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val bank = accounts.upsert(Account(name = "Bank", currency = eur, type = AccountType.BANK))
        fun row(kind: TransactionKind, day: LocalDateTime, merchant: String? = "Gym", to: Long? = null, plan: Long? = null) =
            Transaction(
                kind = kind, amount = Money(3900, eur), accountId = card, toAccountId = to,
                merchant = merchant, occurredAt = day, recurringId = plan,
            )
        val kept = transactions.upsert(row(TransactionKind.EXPENSE, LocalDateTime.of(2026, 10, 20, 0, 0)))
        transactions.upsert(row(TransactionKind.EXPENSE, LocalDateTime.of(2026, 10, 19, 23, 59)))
        transactions.upsert(row(TransactionKind.EXPENSE, LocalDateTime.of(2026, 11, 1, 9, 0), merchant = null))
        transactions.upsert(row(TransactionKind.EXPENSE, LocalDateTime.of(2026, 11, 2, 9, 0), plan = 4))
        transactions.upsert(row(TransactionKind.INCOME, LocalDateTime.of(2026, 11, 3, 9, 0)))
        transactions.upsert(row(TransactionKind.TRANSFER, LocalDateTime.of(2026, 11, 4, 9, 0), to = bank))
        val last = transactions.upsert(row(TransactionKind.EXPENSE, LocalDateTime.of(2026, 11, 5, 0, 0)))

        val read = transactions.merchantExpensesSince(LocalDate.of(2026, 10, 20), LocalDate.of(2026, 11, 4))

        assertThat(read.map { it.id }).containsExactly(kept)
        assertThat(transactions.latestId()).isEqualTo(last)
    }

    private suspend fun evidence(): List<Transaction> {
        val account = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        return candidate.charges.map { charge ->
            val row = Transaction(
                kind = TransactionKind.EXPENSE, amount = candidate.amount, accountId = account,
                categoryId = null, merchant = candidate.name, occurredAt = charge.date.atTime(12, 0),
            )
            row.copy(id = transactions.upsert(row))
        }
    }

    @Test
    fun cachedEvidenceRejectsADeletedOrEditedChargeAndExpiresWithoutWrites() = runTest {
        val rows = evidence()
        val today = LocalDate.of(2026, 11, 20)
        val cached = RecurringDetector.detect(rows, emptyList(), today).single()
        val last = transactions.latestId()
        assertThat(suggestions.validate(listOf(cached), today)).containsExactly(cached)
        assertThat(suggestions.validate(listOf(cached), LocalDate.of(2026, 12, 16))).hasSize(1)
        assertThat(suggestions.validate(listOf(cached), LocalDate.of(2026, 12, 17))).isEmpty()

        val middle = rows[1]
        transactions.upsert(middle.copy(amount = Money(4000, eur)))
        assertThat(transactions.latestId()).isEqualTo(last)
        assertThat(suggestions.validate(listOf(cached), today)).isEmpty()

        transactions.upsert(middle)
        transactions.delete(middle.id)
        assertThat(transactions.latestId()).isEqualTo(last)
        assertThat(suggestions.validate(listOf(cached), today)).isEmpty()
    }

    @Test
    fun aScanSuspendedOverRestoreCannotPublishOldEvidence() = runTest {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val backup = BackupServiceImpl(
            context, db, testSettings(), InMemoryBackupPasswordStore(), suggestions = suggestions,
        )
        val file = File(context.cacheDir, "scan-interleaving.tameki")
        val password = "correct horse battery".toCharArray()
        backup.export(file, password)
        evidence()
        val hasRead = CompletableDeferred<Unit>()
        val canPublish = CompletableDeferred<Unit>()
        val journal = object : TransactionRepository by transactions {
            override suspend fun merchantExpensesSince(from: LocalDate, through: LocalDate): List<Transaction> {
                val rows = transactions.merchantExpensesSince(from, through)
                hasRead.complete(Unit)
                canPublish.await()
                return rows
            }
        }
        val clock = Clock.fixed(LocalDate.of(2026, 11, 20).atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
        val scanner = RecurringSuggestionScanner(journal, recurring, suggestions, clock, this, Dispatchers.Default)
        val scan = async { scanner.scan(force = true) }
        hasRead.await()
        try {
            backup.import(file, password)
        } finally {
            canPublish.complete(Unit)
        }

        assertThat(scan.await()).isFalse()
        assertThat(suggestions.observeScan().first()).isNull()
    }

    @Test
    fun dismissalsSurviveABackupAndARestoreDropsTheCachedScan() = runTest {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val password = "correct horse battery".toCharArray()
        val backup = BackupServiceImpl(
            context, db, testSettings(), InMemoryBackupPasswordStore(), suggestions = suggestions,
        )
        suggestions.dismiss(candidate.key, LocalDate.of(2026, 11, 20))
        suggestions.saveScan(SuggestionScan(LocalDate.of(2026, 11, 20), 3, listOf(candidate)))
        val file = File(context.cacheDir, "suggestions.tameki")
        backup.export(file, password)
        suggestions.undismiss(candidate.key)

        backup.import(file, password)

        assertThat(db.suggestionDismissalDao().getAll().map { it.key to it.dismissedOn })
            .containsExactly(candidate.key to LocalDate.of(2026, 11, 20))
        assertThat(suggestions.observeScan().first()).isNull()
    }
}
