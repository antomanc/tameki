package dev.antomanc.tameki.core.data.exchange

import dev.antomanc.tameki.core.data.db.dao.ExchangeRateDao
import dev.antomanc.tameki.core.data.db.entity.ExchangeRateEntity
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.money.Currencies
import dev.antomanc.tameki.core.model.money.ExchangeRates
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
 * time the first time a conversion needs them. Cache lives in Room; [convert] answers from it at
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
    private val attemptedMonths = mutableSetOf<YearMonth>()
    private val revision = MutableStateFlow(0L)

    override val updates: Flow<Long> = revision.asStateFlow()

    /** Never waits on the network: a missing or stale rate is fetched in [scope] and announced on [updates]. */
    override suspend fun convert(money: Money, to: CurrencyCode, on: LocalDate): Money? {
        if (money.currency == to) return money
        refreshInBackgroundIfStale()
        val quote = resolve(money.currency, to, on)
        if (quote == null) fetchHistoryInBackground(on)
        val rate = quote?.rate ?: return null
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

    /** ECB publishes EUR-based quotes only; every other base is derived, so [base] needs no request of its own. */
    override suspend fun refreshRemoteRates(base: CurrencyCode): Boolean = networkMutex.withLock {
        lastLatestAttempt = Instant.now(clock)
        download(from = null, to = null)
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
        val latest = dao.latestBySource(ExchangeRateEntity.SOURCE_ECB)
        val today = LocalDate.now(clock)
        if (latest != null && !latest.rateDate.isBefore(today.minusDays(ECB_MAX_AGE_DAYS))) return
        scope.launch {
            networkMutex.withLock {
                val now = Instant.now(clock)
                val last = lastLatestAttempt
                // Offline: one attempt per window, not one per converted amount.
                if (last != null && Duration.between(last, now) < RETRY_AFTER) return@withLock
                lastLatestAttempt = now
                download(from = null, to = null)
            }
        }
    }

    /**
     * Downloads the month around [on] when it predates everything cached. A month is tried at most
     * once per process, so a currency ECB does not publish cannot cause a request loop.
     */
    private suspend fun fetchHistoryInBackground(on: LocalDate) {
        val today = LocalDate.now(clock)
        if (on.isAfter(today)) return
        val oldest = dao.oldestBySource(ExchangeRateEntity.SOURCE_ECB)
        if (oldest != null && !on.isBefore(oldest.rateDate)) return
        val month = YearMonth.from(on)
        scope.launch {
            networkMutex.withLock {
                if (!attemptedMonths.add(month)) return@withLock
                // A week of lead-in covers a month that opens on a weekend or holiday.
                val from = month.atDay(1).minusDays(HISTORY_LEAD_IN_DAYS)
                val to = minOf(month.atEndOfMonth(), today)
                download(from, to)
            }
        }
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
        /** ECB skips weekends and holidays, so a few days old is still the latest published rate. */
        const val ECB_MAX_AGE_DAYS = 3L
        private const val HISTORY_LEAD_IN_DAYS = 7L
        private val RETRY_AFTER: Duration = Duration.ofMinutes(10)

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
