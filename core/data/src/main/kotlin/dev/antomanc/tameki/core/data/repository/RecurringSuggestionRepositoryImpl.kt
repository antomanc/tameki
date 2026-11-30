package dev.antomanc.tameki.core.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.antomanc.tameki.core.data.db.dao.SuggestionDismissalDao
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
    private val dao: SuggestionDismissalDao,
    private val dataStore: DataStore<Preferences>,
) : RecurringSuggestionRepository {
    constructor(context: Context, dao: SuggestionDismissalDao) :
        this(dao, context.applicationContext.suggestionScanStore)

    private val json = Json { ignoreUnknownKeys = true }

    override fun observeScan(): Flow<SuggestionScan?> =
        dataStore.data.map { prefs ->
            prefs[SCAN]?.let { raw ->
                runCatchingCancellable { json.decodeFromString<ScanDto>(raw).toDomain() }.getOrNull()
            }
        }.distinctUntilChanged()

    override suspend fun saveScan(scan: SuggestionScan) {
        val raw = json.encodeToString(ScanDto.serializer(), ScanDto.from(scan))
        dataStore.edit { it[SCAN] = raw }
    }

    override suspend fun clearScan() {
        dataStore.edit { it.remove(SCAN) }
    }

    override fun observeDismissed(): Flow<Set<String>> = dao.observeKeys().map { it.toSet() }

    override suspend fun dismiss(key: String, on: LocalDate) = dao.upsert(SuggestionDismissalEntity(key, on))

    override suspend fun undismiss(key: String) = dao.delete(key)

    private companion object {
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
