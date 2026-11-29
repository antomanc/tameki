package dev.antomanc.tameki.core.data

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.db.entity.ExchangeRateEntity
import dev.antomanc.tameki.core.data.exchange.FakeExchangeRates
import dev.antomanc.tameki.core.data.exchange.FrankfurterExchangeRates
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

class ExchangeRatesTest : DbTestRule() {
    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")
    private val nov18 = Clock.fixed(Instant.parse("2026-11-18T12:00:00Z"), ZoneOffset.UTC)
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun io.ktor.client.HttpClientConfig<*>.installJson() {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }

    @Test
    fun fakeConvertsWithManualRate() = runTest {
        val rates = FakeExchangeRates()
        rates.setManualRate(eur, usd, "1.10", LocalDate.of(2026, 1, 1))
        val converted = rates.convert(Money(1_000L, eur), usd, LocalDate.of(2026, 11, 18))
        assertThat(converted).isNotNull()
        assertThat(converted!!.minor).isEqualTo(1_100L)
        assertThat(converted.currency).isEqualTo(usd)
    }

    @Test
    fun roomCacheUsedByFrankfurterImpl() = runTest {
        db.exchangeRateDao().upsert(
            ExchangeRateEntity(
                baseCurrency = "EUR",
                quoteCurrency = "USD",
                rateDate = LocalDate.of(2026, 11, 17),
                rate = "1.05",
                source = ExchangeRateEntity.SOURCE_ECB,
            ),
        )
        val engine = MockEngine {
            respond(
                content = """[{"date":"2026-11-18","base":"EUR","quote":"USD","rate":1.08}]""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val clock = Clock.fixed(Instant.parse("2026-11-18T12:00:00Z"), ZoneOffset.UTC)
        val rates = FrankfurterExchangeRates(db.exchangeRateDao(), client, clock = clock)
        // Offline convert from cache before refresh (cache is fresh within 7 days).
        val cached = rates.convert(Money(1_000L, eur), usd, LocalDate.of(2026, 11, 17))
        assertThat(cached!!.minor).isEqualTo(1_050L)

        assertThat(rates.refreshRemoteRates(eur)).isTrue()
        val refreshed = rates.convert(Money(1_000L, eur), usd, LocalDate.of(2026, 11, 18))
        assertThat(refreshed!!.minor).isEqualTo(1_080L)
    }

    @Test
    fun olderManualRateDoesNotBeatNewerEcb() = runTest {
        db.exchangeRateDao().upsert(
            ExchangeRateEntity("EUR", "USD", LocalDate.of(2026, 11, 18), "1.08", ExchangeRateEntity.SOURCE_ECB),
        )
        val rates = FrankfurterExchangeRates(
            db.exchangeRateDao(),
            HttpClient(MockEngine { respond("{}", HttpStatusCode.OK) }),
            clock = Clock.fixed(Instant.parse("2026-11-18T12:00:00Z"), ZoneOffset.UTC),
        )
        // Manual from 1970-era must not override a newer ECB quote.
        rates.setManualRate(eur, usd, "2.00", LocalDate.of(1970, 1, 1))
        val converted = rates.convert(Money(1_000L, eur), usd, LocalDate.of(2026, 11, 18))
        assertThat(converted!!.minor).isEqualTo(1_080L)
    }

    @Test
    fun newerManualRateWinsOverEcb() = runTest {
        db.exchangeRateDao().upsert(
            ExchangeRateEntity("EUR", "USD", LocalDate.of(2026, 11, 10), "1.08", ExchangeRateEntity.SOURCE_ECB),
        )
        val rates = FrankfurterExchangeRates(
            db.exchangeRateDao(),
            HttpClient(MockEngine { respond("{}", HttpStatusCode.OK) }),
            clock = Clock.fixed(Instant.parse("2026-11-18T12:00:00Z"), ZoneOffset.UTC),
        )
        rates.setManualRate(eur, usd, "2.00", LocalDate.of(2026, 11, 15))
        val converted = rates.convert(Money(1_000L, eur), usd, LocalDate.of(2026, 11, 18))
        assertThat(converted!!.minor).isEqualTo(2_000L)
    }

    @Test
    fun convertsToEuroWithTheReciprocalOfAnEuroBasedRate() = runTest {
        // Regression: with only EUR→USD cached, "$10" used to stay "not converted".
        db.exchangeRateDao().upsert(
            ExchangeRateEntity("EUR", "USD", LocalDate.of(2026, 11, 18), "1.25", ExchangeRateEntity.SOURCE_ECB),
        )
        val rates = FrankfurterExchangeRates(
            db.exchangeRateDao(),
            HttpClient(MockEngine { respond("[]", HttpStatusCode.OK, jsonHeaders) }) { installJson() },
            clock = nov18,
        )
        val converted = rates.convert(Money(1_000L, usd), eur, LocalDate.of(2026, 11, 18))
        assertThat(converted).isEqualTo(Money(800L, eur))
    }

    @Test
    fun crossesBetweenTwoNonEuroCurrencies() = runTest {
        val dao = db.exchangeRateDao()
        dao.upsert(ExchangeRateEntity("EUR", "USD", LocalDate.of(2026, 11, 18), "1.25", ExchangeRateEntity.SOURCE_ECB))
        dao.upsert(ExchangeRateEntity("EUR", "GBP", LocalDate.of(2026, 11, 18), "0.85", ExchangeRateEntity.SOURCE_ECB))
        val rates = FrankfurterExchangeRates(
            dao,
            HttpClient(MockEngine { respond("[]", HttpStatusCode.OK, jsonHeaders) }) { installJson() },
            clock = nov18,
        )
        assertThat(rates.convert(Money(1_000L, usd), CurrencyCode("GBP"), LocalDate.of(2026, 11, 18)))
            .isEqualTo(Money(680L, CurrencyCode("GBP")))
    }

    @Test
    fun fetchesTheMonthOfAnOlderMovementInTheBackgroundOnce() = runTest {
        db.exchangeRateDao().upsert(
            ExchangeRateEntity("EUR", "USD", LocalDate.of(2026, 11, 18), "1.25", ExchangeRateEntity.SOURCE_ECB),
        )
        val requests = mutableListOf<String>()
        val engine = MockEngine { request ->
            requests += request.url.toString()
            respond(
                """[{"date":"2026-10-02","base":"EUR","quote":"USD","rate":1.1225}]""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        }
        val job = SupervisorJob()
        val rates = FrankfurterExchangeRates(
            db.exchangeRateDao(),
            HttpClient(engine) { installJson() },
            clock = nov18,
            scope = CoroutineScope(job + Dispatchers.IO),
        )

        // The first answer comes from the cache alone: the screen must not wait on the network.
        assertThat(rates.convert(Money(11_225L, usd), eur, LocalDate.of(2026, 10, 4))).isNull()
        job.children.toList().joinAll()
        assertThat(rates.updates.first()).isGreaterThan(0L)

        // Sunday 4 October uses Friday's published rate.
        assertThat(rates.convert(Money(11_225L, usd), eur, LocalDate.of(2026, 10, 4)))
            .isEqualTo(Money(10_000L, eur))
        assertThat(requests).hasSize(1)
        assertThat(requests.single()).contains("/v2/rates")
        assertThat(requests.single()).contains("providers=ECB")
        assertThat(requests.single()).contains("from=2026-09-24")
        assertThat(requests.single()).contains("to=2026-10-31")

        // Same month again: served from Room, no second request.
        rates.convert(Money(100L, usd), eur, LocalDate.of(2026, 10, 20))
        job.children.toList().joinAll()
        assertThat(requests).hasSize(1)
    }

    @Test
    fun aCachedOlderMonthDoesNotStandInForAMissingOne() = runTest {
        // Cache: November (fetched back then) and today's latest. 3 December was never fetched.
        val dao = db.exchangeRateDao()
        dao.upsert(ExchangeRateEntity("EUR", "USD", LocalDate.of(2026, 11, 18), "1.10", ExchangeRateEntity.SOURCE_ECB))
        dao.upsert(ExchangeRateEntity("EUR", "USD", LocalDate.of(2026, 12, 10), "1.30", ExchangeRateEntity.SOURCE_ECB))
        val requests = mutableListOf<String>()
        val engine = MockEngine { request ->
            requests += request.url.toString()
            respond("""[{"date":"2026-12-03","base":"EUR","quote":"USD","rate":1.25}]""", HttpStatusCode.OK, jsonHeaders)
        }
        val job = SupervisorJob()
        val rates = FrankfurterExchangeRates(
            dao,
            HttpClient(engine) { installJson() },
            clock = Clock.fixed(Instant.parse("2026-12-10T12:00:00Z"), ZoneOffset.UTC),
            scope = CoroutineScope(job + Dispatchers.IO),
        )

        rates.convert(Money(1_000L, usd), eur, LocalDate.of(2026, 12, 3))
        job.children.toList().joinAll()

        assertThat(requests.single()).contains("from=2026-11-24")
        assertThat(rates.convert(Money(1_000L, usd), eur, LocalDate.of(2026, 12, 3)))
            .isEqualTo(Money(800L, eur))
    }

    @Test
    fun updateRatesRetriesAMonthThatFailedOffline() = runTest {
        db.exchangeRateDao().upsert(
            ExchangeRateEntity("EUR", "USD", LocalDate.of(2026, 11, 18), "1.25", ExchangeRateEntity.SOURCE_ECB),
        )
        var online = false
        val engine = MockEngine { request ->
            if (!online) return@MockEngine respond("offline", HttpStatusCode.ServiceUnavailable)
            val body = if (request.url.parameters["from"] != null) {
                """[{"date":"2026-10-02","base":"EUR","quote":"USD","rate":1.1225}]"""
            } else {
                """[{"date":"2026-11-18","base":"EUR","quote":"USD","rate":1.25}]"""
            }
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }
        val job = SupervisorJob()
        val rates = FrankfurterExchangeRates(
            db.exchangeRateDao(),
            HttpClient(engine) { installJson() },
            clock = nov18,
            scope = CoroutineScope(job + Dispatchers.IO),
        )

        assertThat(rates.convert(Money(11_225L, usd), eur, LocalDate.of(2026, 10, 4))).isNull()
        job.children.toList().joinAll()

        // Back online: the button fetches the month the conversion is still waiting for.
        online = true
        rates.refreshRemoteRates(eur)
        assertThat(rates.convert(Money(11_225L, usd), eur, LocalDate.of(2026, 10, 4)))
            .isEqualTo(Money(10_000L, eur))
    }

    @Test
    fun offlineRefreshIsNotRetriedForEveryAmount() = runTest {
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("oops", HttpStatusCode.ServiceUnavailable)
        }
        val job = SupervisorJob()
        val rates = FrankfurterExchangeRates(
            db.exchangeRateDao(),
            HttpClient(engine) { installJson() },
            clock = nov18,
            scope = CoroutineScope(job + Dispatchers.IO),
        )
        repeat(5) { rates.convert(Money(1_000L, usd), eur, LocalDate.of(2026, 11, 18)) }
        job.children.toList().joinAll()
        // One request for the latest rates and one for this month's history, never one per amount.
        assertThat(calls).isAtMost(2)
    }

    @Test
    fun refreshRethrowsCancellationException() = runTest {
        val engine = MockEngine {
            throw CancellationException("cancelled")
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val rates = FrankfurterExchangeRates(db.exchangeRateDao(), client)
        try {
            rates.refreshRemoteRates(eur)
            throw AssertionError("expected CancellationException")
        } catch (_: CancellationException) {
            // expected — must not be swallowed by runCatching
        }
    }
}
