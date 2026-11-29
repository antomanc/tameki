package dev.antomanc.tameki.core.model.money

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.entity.Recurring
import java.time.LocalDate

/**
 * [recurring] in [base] for the insight pass, the one conversion every screen uses so the same
 * plan shows the same figures everywhere.
 *
 * - Without a rate for its price the plan is returned unchanged, in its own currency: its savings
 *   are then listed as left out, never dropped.
 * - With one, the price is converted on its own. A yearly plan without a rate is dropped, and so
 *   is the whole price history when any point of it has none: half a history in another currency
 *   could invent or hide a price rise. Neither keeps the converted price out of the total.
 * - [Recurring.finalAmount] is left as stored: the insight pass ignores ending plans.
 */
suspend fun ExchangeRates.recurringToBase(recurring: Recurring, base: CurrencyCode, on: LocalDate): Recurring {
    val amount = toBaseOrNull(recurring.amount, base, on) ?: return recurring
    val annual = recurring.annualAlternative?.let { toBaseOrNull(it, base, on) }
    val history = recurring.priceHistory
        .map { point -> toBaseOrNull(point.amount, base, on)?.let { point.copy(amount = it) } }
        .takeIf { points -> points.none { it == null } }
        ?.filterNotNull()
        .orEmpty()
    val converted = recurring.copy(amount = amount, annualAlternative = annual, priceHistory = history)
    return if (converted == recurring) recurring else converted
}
