package dev.antomanc.tameki.core.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.room.withTransaction
import dev.antomanc.tameki.core.data.db.TamekiDatabase
import dev.antomanc.tameki.core.data.db.entity.toDomain
import dev.antomanc.tameki.core.model.recurring.RecurringDetector
import kotlinx.coroutines.flow.first
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.antomanc.tameki.core.data.db.entity.SuggestionDismissalEntity
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.model.recurring.CandidateCharge
import dev.antomanc.tameki.core.model.recurring.RecurringCandidate
import dev.antomanc.tameki.core.model.recurring.SuggestionScan
import dev.antomanc.tameki.core.model.repository.RecurringSuggestionRepository
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.suggestionScanStore: DataStore<Preferences> by preferencesDataStore(name = "tameki_recurring_suggestions")

/**
 * Dismissals are user data, in Room (and in backups). The last scan is a cache the next scan
 * rebuilds, kept as one JSON value in a DataStore of its own; an unreadable value reads as no
 * scan, so the next opening of Recurring simply scans again.
 */
class RecurringSuggestionRepositoryImpl(
    private val db: TamekiDatabase,
    private val dataStore: DataStore<Preferences>,
) : RecurringSuggestionRepository {
    constructor(context: Context, db: TamekiDatabase) :
        this(db, context.applicationContext.suggestionScanStore)

    private val dao get() = db.suggestionDismissalDao()

    override suspend fun validate(candidates: List<RecurringCandidate>, today: LocalDate): List<RecurringCandidate> {
        if (candidates.isEmpty()) return emptyList()
        return db.withTransaction {
            val active = candidates.map { it.accountId }.distinct().filter { id ->
                db.accountDao().get(id)?.archived == false
            }.toSet()
            val ids = candidates.flatMap { it.charges }.map { it.transactionId }.distinct()
            val rows = ids.chunked(900).flatMap { db.transactionDao().suggestionEvidence(it) }
                .associate { it.id to it.toDomain() }
            candidates.filter { it.accountId in active }.mapNotNull { RecurringDetector.revalidate(it, rows, today) }
        }
    }

    private val json = Json { ignoreUnknownKeys = true }

    override fun observeScan(): Flow<SuggestionScan?> =
        dataStore.data.map { prefs ->
            prefs[SCAN]?.let { raw ->
                runCatchingCancellable { json.decodeFromString<ScanDto>(raw).toDomain() }.getOrNull()
            }
        }.distinctUntilChanged()

    override suspend fun scanGeneration(): Long = dataStore.data.first()[GENERATION] ?: 0L

    override suspend fun saveScan(scan: SuggestionScan, generation: Long?): Boolean {
        val raw = json.encodeToString(ScanDto.serializer(), ScanDto.from(scan))
        var published = false
        dataStore.edit {
            if (generation == null || generation == (it[GENERATION] ?: 0L)) {
                it[SCAN] = raw
                published = true
            }
        }
        return published
    }

    override suspend fun clearScan() {
        dataStore.edit {
            it.remove(SCAN)
            it[GENERATION] = (it[GENERATION] ?: 0L) + 1
        }
    }

    override fun observeDismissed(): Flow<Set<String>> = dao.observeKeys().map { it.toSet() }

    override suspend fun dismiss(key: String, on: LocalDate) = dao.upsert(SuggestionDismissalEntity(key, on))

    override suspend fun undismiss(key: String) = dao.delete(key)

    private companion object {
        val GENERATION = longPreferencesKey("journal_generation")
        val SCAN = stringPreferencesKey("last_scan")
    }
}

@Serializable
private data class ScanDto(
    val scannedOn: String,
    val journalMarker: Long,
    val candidates: List<CandidateDto>,
) {
    fun toDomain() = SuggestionScan(LocalDate.parse(scannedOn), journalMarker, candidates.map { it.toDomain() })

    companion object {
        fun from(scan: SuggestionScan) = ScanDto(
            scannedOn = scan.scannedOn.toString(),
            journalMarker = scan.journalMarker,
            candidates = scan.candidates.map { c ->
                CandidateDto(
                    key = c.key,
                    name = c.name,
                    amountMinor = c.amount.minor,
                    currency = c.amount.currency.value,
                    accountId = c.accountId,
                    categoryId = c.categoryId,
                    chargeIds = c.charges.map { it.transactionId },
                    chargeDates = c.charges.map { it.date.toString() },
                    nextDate = c.nextDate.toString(),
                    anchorDay = c.anchorDay,
                )
            },
        )
    }
}

@Serializable
private data class CandidateDto(
    val key: String,
    val name: String,
    val amountMinor: Long,
    val currency: String,
    val accountId: Long,
    val categoryId: Long? = null,
    val chargeIds: List<Long>,
    val chargeDates: List<String>,
    val nextDate: String,
    val anchorDay: Int,
) {
    fun toDomain() = RecurringCandidate(
        key = key,
        name = name,
        amount = Money(amountMinor, CurrencyCode(currency)),
        accountId = accountId,
        categoryId = categoryId,
        charges = chargeIds.zip(chargeDates) { id, date -> CandidateCharge(id, LocalDate.parse(date)) },
        nextDate = LocalDate.parse(nextDate),
        anchorDay = anchorDay,
    )
}
