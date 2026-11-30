package dev.antomanc.tameki.core.model.money

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.account.AccountBalanceCalculator
import dev.antomanc.tameki.core.model.ai.AiExchangeExport
import dev.antomanc.tameki.core.model.ai.AiExchangeFormat
import dev.antomanc.tameki.core.model.capture.DuplicateMatcher
import dev.antomanc.tameki.core.model.capture.PendingBooking
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Split
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.validChargeFor
import dev.antomanc.tameki.core.model.refund.RefundLedger
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ChargedAmountTest {
    private val usd = CurrencyCode("USD")
    private val eur = CurrencyCode("EUR")
    private val gbp = CurrencyCode("GBP")
    private val day = LocalDate.of(2026, 11, 18)
    private val card = Account(1, "Card", eur, AccountType.CARD)
    private val expense = Transaction(
        id = 1,
        kind = TransactionKind.EXPENSE,
        amount = Money(1000, usd),
        accountId = card.id,
        occurredAt = day.atTime(12, 0),
        merchant = "Bookshop",
        splits = listOf(Split(1, Money(250, usd)), Split(2, Money(750, usd))),
        chargedAmount = Money(930, eur),
    )

    private val rates = object : ExchangeRates {
        override suspend fun convert(money: Money, to: CurrencyCode, on: LocalDate): Money? =
            when (Triple(money, to, on)) {
                Triple(Money(1000, usd), eur, day) -> Money(925, eur)
                Triple(Money(930, eur), gbp, day) -> Money(810, gbp)
                else -> null
            }

        override suspend fun setManualRate(from: CurrencyCode, to: CurrencyCode, rate: String, since: LocalDate) = Unit
        override suspend fun refreshRemoteRates(base: CurrencyCode): Boolean = false
    }

    @Test
    fun reportingPrefersActualAndScalesOriginalSplits() = runTest {
        val actual = requireNotNull(rates.transactionToBaseOrNull(expense, eur))
        assertThat(actual.amount).isEqualTo(Money(930, eur))
        assertThat(actual.splits.map { it.amount }).containsExactly(Money(233, eur), Money(697, eur)).inOrder()
        assertThat(rates.transactionToBaseOrNull(expense, gbp)?.amount).isEqualTo(Money(810, gbp))
        assertThat(rates.transactionToBaseOrNull(expense.copy(chargedAmount = null), eur)?.amount)
            .isEqualTo(Money(925, eur))
        assertThat(expense.splits.map { it.amount }).containsExactly(Money(250, usd), Money(750, usd)).inOrder()
    }

    @Test
    fun balanceCheckIncludesAChargeInTheAccountCurrency() {
        val checked = AccountBalanceCalculator.atDate(card, listOf(expense), day)
        assertThat(checked.balance).isEqualTo(Money(-930, eur))
        assertThat(checked.excludesOtherCurrencies).isFalse()
        val estimated = AccountBalanceCalculator.atDate(card, listOf(expense.copy(chargedAmount = null)), day)
        assertThat(estimated.balance).isEqualTo(Money.zero(eur))
        assertThat(estimated.excludesOtherCurrencies).isTrue()
    }

    @Test
    fun refundClosureUsesOriginalAndBudgetCreditUsesActual() = runTest {
        val refund = expense.copy(
            id = 2,
            kind = TransactionKind.INCOME,
            chargedAmount = Money(910, eur),
            occurredAt = day.plusDays(1).atTime(12, 0),
            splits = emptyList(),
            refundOf = expense.id,
        )
        val credits = RefundLedger.credits(listOf(expense, refund))
        assertThat(credits.single().closesExpense).isTrue()
        assertThat(credits.single().amount).isEqualTo(expense.amount)
        val credit = rates.creditsToBase(credits, eur).single()
        assertThat(credit.amount).isEqualTo(Money(910, eur))
        assertThat(credit.shares.map { it.second }).containsExactly(Money(228, eur), Money(682, eur)).inOrder()
    }

    @Test
    fun chargeMustUseTheAccountCurrencyOnAForeignMovement() {
        val charge = requireNotNull(expense.chargedAmount)
        assertThat(charge.validChargeFor(expense.kind, usd, eur)).isTrue()
        assertThat(charge.validChargeFor(expense.kind, usd, gbp)).isFalse()
        assertThat(charge.validChargeFor(expense.kind, eur, eur)).isFalse()
        assertThat(charge.validChargeFor(TransactionKind.TRANSFER, usd, eur)).isFalse()
        assertThat(Money.zero(eur).validChargeFor(expense.kind, usd, eur)).isFalse()
    }

    @Test
    fun actualChargeCanMatchACardNotificationButAnOriginalMatchWins() {
        val booking = PendingBooking(expense.kind, Money(930, eur), card.id, expense.merchant, expense.occurredAt)
        val exact = expense.copy(id = 2, amount = booking.amount, chargedAmount = null, splits = emptyList())
        assertThat(DuplicateMatcher.find(booking, listOf(expense), emptySet())).isEqualTo(expense)
        assertThat(DuplicateMatcher.find(booking, listOf(expense, exact), emptySet())).isEqualTo(exact)
        assertThat(DuplicateMatcher.find(booking.copy(amount = Money(925, eur)), listOf(expense), emptySet())).isNull()
    }

    @Test
    fun aiExportRoundTripsBothAmountsAndOldRowsStillParse() {
        val clock = Clock.fixed(day.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
        val old = expense.copy(id = 2, chargedAmount = null)
        val text = AiExchangeExport.transactions(listOf(expense, old), mapOf(card.id to card.name), emptyMap())
        val parsed = AiExchangeFormat.parse(text, clock = clock)
        assertThat(parsed.problems).isEmpty()
        assertThat(parsed.transactions.map { it.amount }).containsExactly(expense.amount, old.amount)
        assertThat(parsed.transactions.first().chargedAmount).isEqualTo(expense.chargedAmount)
        assertThat(parsed.transactions.last().chargedAmount).isNull()
    }
}
