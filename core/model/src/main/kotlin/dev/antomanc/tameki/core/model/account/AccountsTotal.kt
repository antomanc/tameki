package dev.antomanc.tameki.core.model.account

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.money.ExchangeRates
import java.math.BigInteger
import java.time.LocalDate

/**
 * The sum of the accounts that count in the total, in the base currency.
 *
 * [amount] is null when [tooLarge] (a balance or the sum exceeds Money’s range) or when no
 * included account could be converted. An account with no rate on [on] is left out and its
 * balance listed in [missingRate]; it never adds a figure in its own currency.
 */
data class AccountsTotal(
    val amount: Money?,
    /** At least one balance was converted from another currency: the figure is an estimate. */
    val estimated: Boolean,
    val missingRate: List<Money>,
    val tooLarge: Boolean,
)

object AccountsTotalCalculator {
    /**
     * Null when Today shows no total: fewer than two active accounts, or none counts in it.
     * [balances] are the active accounts’ balances from [AccountBalanceCalculator.compute].
     */
    suspend fun compute(
        balances: List<AccountBalance>,
        base: CurrencyCode,
        on: LocalDate,
        rates: ExchangeRates,
    ): AccountsTotal? {
        val active = balances.filterNot { it.account.archived }
        if (active.size < 2) return null
        val included = active.filter { it.account.includeInTotal }
        if (included.isEmpty()) return null
        if (included.any { it.balance == null }) {
            return AccountsTotal(amount = null, estimated = false, missingRate = emptyList(), tooLarge = true)
        }

        var sum = BigInteger.ZERO
        var converted = 0
        val missing = mutableListOf<Money>()
        for (item in included) {
            val balance = item.balance ?: continue
            val inBase = if (balance.currency == base) {
                balance
            } else {
                rates.convert(balance, base, on)?.takeIf { it.currency == base }
            }
            if (inBase == null) {
                missing += balance
                continue
            }
            if (balance.currency != base) converted += 1
            sum += BigInteger.valueOf(inBase.minor)
        }
        if (sum.bitLength() > 63) {
            return AccountsTotal(amount = null, estimated = converted > 0, missingRate = missing, tooLarge = true)
        }
        val nothingConverted = missing.size == included.size
        return AccountsTotal(
            amount = if (nothingConverted) null else Money(sum.toLong(), base),
            estimated = converted > 0,
            missingRate = missing,
            tooLarge = false,
        )
    }
}
