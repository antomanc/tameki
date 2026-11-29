package dev.antomanc.tameki.core.model.money

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate

/** One stored quote: 1 unit of the base currency buys [rate] units of the quote currency. */
data class RateQuote(val rate: BigDecimal, val date: LocalDate, val manual: Boolean)

/**
 * Finds the rate from one currency to another out of stored quotes, without caring which way they
 * were saved. ECB rates are stored as EUR→X only, so USD→EUR needs the reciprocal and USD→GBP needs
 * a cross through EUR.
 *
 * Among the usable routes the newest quote wins; on the same date a manual quote beats ECB, and a
 * direct quote beats a computed one. A cross route is as old as its older leg.
 */
object RateResolver {
    const val PIVOT = "EUR"

    private val precision = MathContext(16, RoundingMode.HALF_EVEN)

    /** [lookup] returns the newest stored quote for exactly base→quote on or before the wanted date. */
    suspend fun resolve(
        from: String,
        to: String,
        lookup: suspend (base: String, quote: String) -> RateQuote?,
    ): RateQuote? {
        if (from == to) return null
        val direct = pair(from, to, lookup)
        if (from == PIVOT || to == PIVOT) return direct
        val toPivot = pair(from, PIVOT, lookup)
        val fromPivot = pair(PIVOT, to, lookup)
        val cross = if (toPivot != null && fromPivot != null) {
            RateQuote(
                rate = toPivot.rate.multiply(fromPivot.rate, precision),
                date = minOf(toPivot.date, fromPivot.date),
                manual = toPivot.manual && fromPivot.manual,
            )
        } else {
            null
        }
        return newest(direct, cross)
    }

    private suspend fun pair(
        from: String,
        to: String,
        lookup: suspend (String, String) -> RateQuote?,
    ): RateQuote? {
        val direct = lookup(from, to)?.takeIf { it.rate.signum() > 0 }
        val inverse = lookup(to, from)?.takeIf { it.rate.signum() > 0 }
            ?.let { it.copy(rate = BigDecimal.ONE.divide(it.rate, precision)) }
        return newest(direct, inverse)
    }

    /** Newer date wins; same date prefers manual, then the first (more direct) candidate. */
    private fun newest(first: RateQuote?, second: RateQuote?): RateQuote? = when {
        first == null -> second
        second == null -> first
        second.date.isAfter(first.date) -> second
        first.date.isAfter(second.date) -> first
        second.manual && !first.manual -> second
        else -> first
    }
}
