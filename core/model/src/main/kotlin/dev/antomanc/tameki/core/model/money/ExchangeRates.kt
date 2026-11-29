package dev.antomanc.tameki.core.model.money

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Converts Money across currencies for aggregations and EUR-equivalent insight thresholds.
 * Implementations live in core:data (manual table + optional ECB/Frankfurter cache).
 */
interface ExchangeRates {
    suspend fun convert(money: Money, to: CurrencyCode, on: LocalDate): Money?

    /**
     * User-supplied rate applying from [since] onward: how many units of [to] equal 1 unit of [from]
     * (decimal string, e.g. "1.08"). The newest rate on or before the conversion date wins, in
     * either direction; on the same date a manual rate beats the ECB one (see [RateResolver]).
     */
    suspend fun setManualRate(from: CurrencyCode, to: CurrencyCode, rate: String, since: LocalDate)

    /** Best-effort refresh of ECB/Frankfurter daily rates; never throws to callers that ignore the result. */
    suspend fun refreshRemoteRates(base: CurrencyCode = CurrencyCode("EUR")): Boolean

    /**
     * Emits a new value whenever stored rates change, so totals computed with a missing rate can
     * recompute once it arrives. Combine it with the data a total is built from.
     */
    val updates: Flow<Long> get() = flowOf(0L)
}
