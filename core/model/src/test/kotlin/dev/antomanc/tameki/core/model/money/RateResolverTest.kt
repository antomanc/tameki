package dev.antomanc.tameki.core.model.money

import com.google.common.truth.Truth.assertThat
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RateResolverTest {
    private val nov10 = LocalDate.of(2026, 11, 10)
    private val nov18 = LocalDate.of(2026, 11, 18)

    private fun store(vararg quotes: Pair<Pair<String, String>, RateQuote>): suspend (String, String) -> RateQuote? {
        val map = quotes.toMap()
        return { base, quote -> map[base to quote] }
    }

    private fun ecb(rate: String, date: LocalDate = nov18) = RateQuote(BigDecimal(rate), date, manual = false)
    private fun manual(rate: String, date: LocalDate) = RateQuote(BigDecimal(rate), date, manual = true)

    @Test
    fun usesDirectQuote() = runTest {
        val q = RateResolver.resolve("EUR", "USD", store(("EUR" to "USD") to ecb("1.25")))
        assertThat(q!!.rate).isEqualToIgnoringScale("1.25")
    }

    @Test
    fun usesReciprocalOfStoredEcbRate() = runTest {
        // The bug behind "$10 not converted": only EUR→USD was cached.
        val q = RateResolver.resolve("USD", "EUR", store(("EUR" to "USD") to ecb("1.25")))
        assertThat(q!!.rate).isEqualToIgnoringScale("0.8")
        assertThat(q.date).isEqualTo(nov18)
    }

    @Test
    fun crossesThroughEuroWhenNeitherSideIsEuro() = runTest {
        val q = RateResolver.resolve(
            "USD",
            "GBP",
            store(("EUR" to "USD") to ecb("1.25"), ("EUR" to "GBP") to ecb("0.85")),
        )
        assertThat(q!!.rate).isEqualToIgnoringScale("0.68")
    }

    @Test
    fun crossIsAsOldAsItsOlderLeg() = runTest {
        val q = RateResolver.resolve(
            "USD",
            "GBP",
            store(("EUR" to "USD") to ecb("1.25", nov10), ("EUR" to "GBP") to ecb("0.85", nov18)),
        )
        assertThat(q!!.date).isEqualTo(nov10)
    }

    @Test
    fun newerEcbBeatsOlderManualStoredTheOtherWay() = runTest {
        val q = RateResolver.resolve(
            "USD",
            "EUR",
            store(("USD" to "EUR") to manual("0.5", nov10), ("EUR" to "USD") to ecb("1.25", nov18)),
        )
        assertThat(q!!.rate).isEqualToIgnoringScale("0.8")
    }

    @Test
    fun sameDayManualBeatsEcb() = runTest {
        val q = RateResolver.resolve(
            "USD",
            "EUR",
            store(("USD" to "EUR") to manual("0.5", nov18), ("EUR" to "USD") to ecb("1.25", nov18)),
        )
        assertThat(q!!.rate).isEqualToIgnoringScale("0.5")
        assertThat(q.manual).isTrue()
    }

    @Test
    fun newerManualDirectBeatsOlderCross() = runTest {
        val q = RateResolver.resolve(
            "USD",
            "GBP",
            store(
                ("USD" to "GBP") to manual("0.7", nov18),
                ("EUR" to "USD") to ecb("1.25", nov10),
                ("EUR" to "GBP") to ecb("0.85", nov10),
            ),
        )
        assertThat(q!!.rate).isEqualToIgnoringScale("0.7")
    }

    @Test
    fun missingLegMeansNoRate() = runTest {
        val q = RateResolver.resolve("USD", "GBP", store(("EUR" to "USD") to ecb("1.25")))
        assertThat(q).isNull()
    }

    @Test
    fun ignoresNonPositiveQuotes() = runTest {
        val q = RateResolver.resolve("USD", "EUR", store(("EUR" to "USD") to ecb("0")))
        assertThat(q).isNull()
    }
}
