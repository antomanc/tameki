package dev.antomanc.tameki.core.data.exchange

import dev.antomanc.tameki.core.data.db.dao.ExchangeRateDao
import dev.antomanc.tameki.core.data.db.entity.ExchangeRateEntity
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.money.Currencies
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.money.RateCoverage
import dev.antomanc.tameki.core.model.money.RateQuote
import dev.antomanc.tameki.core.model.money.RateResolver
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.serialization.kotlinx.json.json
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Manual user rates plus ECB reference rates from api.frankfurter.dev (v2, `providers=ECB`).
 *
 * ECB quotes are stored as EUR→X exactly as published; [RateResolver] derives reciprocals and
 * crosses, so one EUR download serves every pair. Rates for an older date are fetched a month at a
 * time (plus a week of lead-in) whenever a conversion falls on a stretch the cache does not cover
 * ([RateCoverage]). Cache lives in Room; [convert] answers from it at
 * once, network failures leave the last good cache, and nothing here throws to UI callers.
 */
class FrankfurterExchangeRates(
    private val dao: ExchangeRateDao,
    private val httpClient: HttpClient = defaultClient(),
    private val baseUrl: String = "https://api.frankfurter.dev",
    private val clock: Clock = Clock.systemDefaultZone(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ExchangeRates {
    private val networkMutex = Mutex()
    private var lastLatestAttempt: Instant? = null
    private var lastLatestSuccess: Instant? = null
    /** Months downloaded in this process: never asked for again. */
    private val storedMonths = mutableSetOf<YearMonth>()
    /** Months whose download failed, with when: retried after [RETRY_AFTER] or by «Aggiorna cambio». */
    private val failedMonths = mutableMapOf<YearMonth, Instant>()
    private val revision = MutableStateFlow(0L)

    override val updates: Flow<Long> = revision.asStateFlow()

    /** Never waits on the network: a missing or stale rate is fetched in [scope] and announced on [updates]. */
    override suspend fun convert(money: Money, to: CurrencyCode, on: LocalDate): Money? {
        if (money.currency == to) return money
        refreshInBackgroundIfStale()
        // Independent of whether an older quote resolves: 3 December must not settle for
        // 18 November just because November happens to be cached.
        fetchHistoryInBackgroundIfMissing(on)
        val rate = resolve(money.currency, to, on)?.rate ?: return null
        val fromDigits = Currencies.fractionDigits(money.currency)
        val toDigits = Currencies.fractionDigits(to)
        val major = BigDecimal.valueOf(money.minor, fromDigits)
        val converted = major.multiply(rate).setScale(toDigits, RoundingMode.HALF_EVEN)
        val minor = converted.movePointRight(toDigits).longValueExact()
        return Money(minor, to)
    }

    override suspend fun setManualRate(from: CurrencyCode, to: CurrencyCode, rate: String, since: LocalDate) {
        val normalized = BigDecimal(rate.trim()).stripTrailingZeros()
        require(normalized > BigDecimal.ZERO) { "rate must be positive" }
        // One direction is enough: RateResolver reads it both ways.
        dao.upsert(
            ExchangeRateEntity(
                baseCurrency = from.value,
                quoteCurrency = to.value,
                rateDate = since,
                rate = normalized.toPlainString(),
                source = ExchangeRateEntity.SOURCE_MANUAL,
            ),
        )
        revision.update { it + 1 }
    }

    /**
     * «Aggiorna cambio»: the latest rates plus every past month a conversion asked for and could
     * not get. ECB publishes EUR-based quotes only; every other base is derived, so [base] needs no
     * request of its own.
     */
    override suspend fun refreshRemoteRates(base: CurrencyCode): Boolean = networkMutex.withLock {
        val latest = downloadLatest()
        failedMonths.keys.toList().forEach { month -> downloadMonth(month) }
        latest
    }

    private suspend fun resolve(from: CurrencyCode, to: CurrencyCode, on: LocalDate): RateQuote? =
        RateResolver.resolve(from.value, to.value) { base, quote ->
            dao.findRate(base, quote, on)?.let { entity ->
                entity.rate.toBigDecimalOrNull()?.let {
                    RateQuote(it, entity.rateDate, entity.source == ExchangeRateEntity.SOURCE_MANUAL)
                }
            }
        }

    private suspend fun refreshInBackgroundIfStale() {
        val now = Instant.now(clock)
        // A successful download is fresh until the next publication, even when the quote it
        // returned is old (a long ECB closure): no refetch every few minutes over Easter.
        lastLatestSuccess?.let { if (Duration.between(it, now) < FRESH_AFTER_SUCCESS) return }
        val today = LocalDate.now(clock)
        val newest = dao.latestBySource(ExchangeRateEntity.SOURCE_ECB)?.rateDate
        if (!RateCoverage.latestIsStale(newest, today)) return
        scope.launch {
            networkMutex.withLock {
                val last = lastLatestAttempt
                // Offline: one attempt per window, not one per converted amount.
                if (last != null && Duration.between(last, Instant.now(clock)) < RETRY_AFTER) return@withLock
                downloadLatest()
            }
        }
    }

    /**
     * Downloads the month around [on] when the cache has no quote close enough to it. A month is
     * stored once per process; a failed one waits [RETRY_AFTER] (or «Aggiorna cambio»), so a
     * currency ECB does not publish cannot cause a request loop.
     */
    private suspend fun fetchHistoryInBackgroundIfMissing(on: LocalDate) {
        val today = LocalDate.now(clock)
        val newest = dao.newestDateOnOrBefore(ExchangeRateEntity.SOURCE_ECB, on)
        if (!RateCoverage.needsHistory(on, today, newest)) return
        val month = YearMonth.from(on)
        if (!monthDue(month)) return
        scope.launch {
            networkMutex.withLock {
                // Checked again under the lock: launches queued behind one download share its result.
                if (monthDue(month)) downloadMonth(month)
            }
        }
    }

    private fun monthDue(month: YearMonth): Boolean {
        if (month in storedMonths) return false
        val failedAt = failedMonths[month] ?: return true
        return Duration.between(failedAt, Instant.now(clock)) >= RETRY_AFTER
    }

    /** Caller holds [networkMutex]. */
    private suspend fun downloadLatest(): Boolean {
        val now = Instant.now(clock)
        lastLatestAttempt = now
        val ok = download(from = null, to = null)
        if (ok) lastLatestSuccess = now
        return ok
    }

    /** Caller holds [networkMutex]. A week of lead-in covers a month that opens on a weekend or holiday. */
    private suspend fun downloadMonth(month: YearMonth): Boolean {
        val today = LocalDate.now(clock)
        val ok = download(
            from = month.atDay(1).minusDays(HISTORY_LEAD_IN_DAYS),
            to = minOf(month.atEndOfMonth(), today),
        )
        if (ok) {
            storedMonths += month
            failedMonths -= month
        } else {
            failedMonths[month] = Instant.now(clock)
        }
        return ok
    }

    private suspend fun download(from: LocalDate?, to: LocalDate?): Boolean = withContext(Dispatchers.IO) {
        try {
            val rows: List<FrankfurterRate> = httpClient.get("$baseUrl/v2/rates") {
                url {
                    parameters.append("base", RateResolver.PIVOT)
                    parameters.append("providers", "ECB")
                    if (from != null) parameters.append("from", from.toString())
                    if (to != null) parameters.append("to", to.toString())
                }
            }.body()
            val entities = rows.mapNotNull { row ->
                val rate = row.rate.contentOrNull?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
                    ?: return@mapNotNull null
                ExchangeRateEntity(
                    baseCurrency = row.base,
                    quoteCurrency = row.quote,
                    rateDate = LocalDate.parse(row.date),
                    rate = rate.toPlainString(),
                    source = ExchangeRateEntity.SOURCE_ECB,
                )
            }
            if (entities.isEmpty()) return@withContext false
            dao.upsertAll(entities)
            revision.update { it + 1 }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val HISTORY_LEAD_IN_DAYS = 7L
        private val RETRY_AFTER: Duration = Duration.ofMinutes(10)
        private val FRESH_AFTER_SUCCESS: Duration = Duration.ofHours(12)

        fun defaultClient(): HttpClient = HttpClient {
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
            }
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }
    }
}

/** One row of `GET /v2/rates`. The rate stays a JSON literal so no binary float touches it. */
@Serializable
internal data class FrankfurterRate(
    val date: String,
    val base: String,
    val quote: String,
    val rate: JsonPrimitive,
)

/** Deterministic rates for unit tests: no network, same resolution rules as the real cache. */
class FakeExchangeRates(
    private val rates: MutableMap<Triple<String, String, LocalDate>, String> = mutableMapOf(),
) : ExchangeRates {
    override suspend fun convert(money: Money, to: CurrencyCode, on: LocalDate): Money? {
        if (money.currency == to) return money
        val rate = RateResolver.resolve(money.currency.value, to.value) { base, quote ->
            rates.entries
                .filter { it.key.first == base && it.key.second == quote && !it.key.third.isAfter(on) }
                .maxByOrNull { it.key.third }
                ?.let { RateQuote(BigDecimal(it.value), it.key.third, manual = true) }
        }?.rate ?: return null
        val fromDigits = Currencies.fractionDigits(money.currency)
        val toDigits = Currencies.fractionDigits(to)
        val major = BigDecimal.valueOf(money.minor, fromDigits)
        val converted = major.multiply(rate).setScale(toDigits, RoundingMode.HALF_EVEN)
        return Money(converted.movePointRight(toDigits).longValueExact(), to)
    }

    private val revision = MutableStateFlow(0L)

    override val updates: Flow<Long> = revision.asStateFlow()

    override suspend fun setManualRate(from: CurrencyCode, to: CurrencyCode, rate: String, since: LocalDate) {
        rates[Triple(from.value, to.value, since)] = rate
        revision.update { it + 1 }
    }

    override suspend fun refreshRemoteRates(base: CurrencyCode): Boolean = true
}
