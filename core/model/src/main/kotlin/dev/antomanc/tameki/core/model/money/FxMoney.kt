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
    toBaseOrNull(credit.accountingAmount, base, credit.on)?.let { credit.withAmount(it) }
}

/**
 * [tx] in [base], converted on its own day, its splits with it ([withConvertedAmount]): a total
 * counted per category must see the same converted money as the total. Null when [tx] is foreign
 * and no rate is known (the caller lists it as unconverted, never as zero).
 */
suspend fun ExchangeRates.transactionToBaseOrNull(
    tx: dev.antomanc.tameki.core.model.entity.Transaction,
    base: CurrencyCode,
): dev.antomanc.tameki.core.model.entity.Transaction? {
    val converted = toBaseOrNull(tx.accountingAmount, base, tx.occurredAt.toLocalDate()) ?: return null
    return tx.withConvertedAmount(converted)
}

/**
 * [tx] as it posts on an account whose currency is [accountCurrency]: its actual charge when it
 * has one, else the estimate converted on its own day ([transactionToBaseOrNull]). Today's account
 * balances and the Balance Check read through this one rule. A transfer, or an account whose
 * currency is unknown, posts as it is; null when [tx] is foreign and no rate is known.
 */
suspend fun ExchangeRates.postedOnAccount(
    tx: dev.antomanc.tameki.core.model.entity.Transaction,
    accountCurrency: CurrencyCode?,
): dev.antomanc.tameki.core.model.entity.Transaction? =
    if (tx.kind == dev.antomanc.tameki.core.model.entity.TransactionKind.TRANSFER || accountCurrency == null) {
        tx
    } else {
        transactionToBaseOrNull(tx, accountCurrency)
    }

/** True when [this] posts on an account in [accountCurrency] by estimate: foreign, with no actual charge. */
fun dev.antomanc.tameki.core.model.entity.Transaction.isEstimatedOn(accountCurrency: CurrencyCode?): Boolean =
    kind != dev.antomanc.tameki.core.model.entity.TransactionKind.TRANSFER &&
        accountCurrency != null && accountingAmount.currency != accountCurrency

/**
 * [this] with [converted] as its amount and its splits rescaled to it in the same proportions
 * ([dev.antomanc.tameki.core.model.entity.SplitAllocator]), so they still add up to the amount.
 */
fun dev.antomanc.tameki.core.model.entity.Transaction.withConvertedAmount(
    converted: Money,
): dev.antomanc.tameki.core.model.entity.Transaction {
    if (chargedAmount == null && converted == amount && splits.all { it.amount.currency == converted.currency }) return this
    val scaled = dev.antomanc.tameki.core.model.entity.SplitAllocator.scaleTo(splits, converted)
    // A breakdown that cannot be rescaled (a zero total) is dropped rather than left in another
    // currency, where every per-category sum would skip it.
    val usable = scaled.takeIf { list -> list.all { it.amount.currency == converted.currency } } ?: emptyList()
    return copy(amount = converted, splits = usable, chargedAmount = null)
}
