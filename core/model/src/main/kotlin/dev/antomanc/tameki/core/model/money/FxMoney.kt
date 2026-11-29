package dev.antomanc.tameki.core.model.money

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Converts [money] to [base] when needed. Returns the converted amount, or null when the rate is
 * missing (caller must surface it as unconverted — never treat as zero).
 */
suspend fun ExchangeRates.toBaseOrNull(
    money: Money,
    base: CurrencyCode,
    on: LocalDate,
): Money? {
    if (money.currency == base) return money
    return convert(money, base, on)
}

/** Copy helper: replace amount with a converted one when a rate exists. */
suspend fun ExchangeRates.convertOrKeep(
    money: Money,
    base: CurrencyCode,
    on: LocalDate,
): Pair<Money, Money?> {
    if (money.currency == base) return money to null
    val converted = convert(money, base, on)
    return if (converted != null) converted to null else money to money
}

/**
 * The base currency, re-emitted whenever stored rates change. Feed a total from this instead of the
 * bare base flow and it recomputes as soon as a missing rate arrives.
 */
fun ExchangeRates.baseWithRateUpdates(base: Flow<CurrencyCode>): Flow<CurrencyCode> =
    combine(base, updates) { currency, _ -> currency }

/**
 * [credits] in [base], each converted on the day its refund arrived. A credit with no rate is left
 * out, like a movement the totals cannot convert; the refund row itself is already listed as
 * unconverted beside the total.
 */
suspend fun ExchangeRates.creditsToBase(
    credits: List<dev.antomanc.tameki.core.model.refund.RefundCredit>,
    base: CurrencyCode,
): List<dev.antomanc.tameki.core.model.refund.RefundCredit> = credits.mapNotNull { credit ->
    toBaseOrNull(credit.amount, base, credit.on)?.let { credit.withAmount(it) }
}
