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
import dev.antomanc.tameki.core.model.refund.RefundProblem
import dev.antomanc.tameki.core.model.refund.RefundRules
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
    fun balanceCheckReadsTheActualChargeThenTheEstimateThenLeavesOutWhatHasNoRate() = runTest {
        val charged = AccountBalanceCalculator.atDate(card, listOf(expense), day, rates)
        assertThat(charged.balance).isEqualTo(Money(-930, eur))
        assertThat(charged.excludesOtherCurrencies).isFalse()
        assertThat(charged.estimatedMovements).isEqualTo(0)

        // Product decision: with no actual charge the check counts the same dated estimate Today
        // subtracts (€9,25), instead of €0, so the two screens agree. The movement is flagged.
        val estimated = AccountBalanceCalculator.atDate(card, listOf(expense.copy(chargedAmount = null)), day, rates)
        assertThat(estimated.balance).isEqualTo(Money(-925, eur))
        assertThat(estimated.excludesOtherCurrencies).isFalse()
        assertThat(estimated.estimatedMovements).isEqualTo(1)
        assertThat(estimated.recordedMovements).isEqualTo(1)

        // No rate known: still left out, and said so.
        val noRates = object : ExchangeRates {
            override suspend fun convert(money: Money, to: CurrencyCode, on: LocalDate): Money? = null
            override suspend fun setManualRate(from: CurrencyCode, to: CurrencyCode, rate: String, since: LocalDate) = Unit
            override suspend fun refreshRemoteRates(base: CurrencyCode): Boolean = false
        }
        val unconverted = AccountBalanceCalculator.atDate(card, listOf(expense.copy(chargedAmount = null)), day, noRates)
        assertThat(unconverted.balance).isEqualTo(Money.zero(eur))
        assertThat(unconverted.excludesOtherCurrencies).isTrue()
        assertThat(unconverted.estimatedMovements).isEqualTo(0)
    }

    @Test
    fun balanceCheckAndTodayPostAForeignMovementTheSameWay() = runTest {
        val noCharge = expense.copy(chargedAmount = null)
        val posted = requireNotNull(rates.postedOnAccount(noCharge, eur))
        assertThat(posted.amount).isEqualTo(Money(925, eur))
        assertThat(noCharge.isEstimatedOn(eur)).isTrue()
        assertThat(expense.isEstimatedOn(eur)).isFalse()
        assertThat(noCharge.copy(amount = Money(1000, eur)).isEstimatedOn(eur)).isFalse()
        assertThat(noCharge.copy(kind = TransactionKind.TRANSFER).isEstimatedOn(eur)).isFalse()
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
    fun aCreditInTheAccountCurrencyFindsAForeignPurchaseChargedThere() = runTest {
        val credited = day.plusDays(1)
        val plain = expense.copy(id = 7, amount = Money(500, eur), chargedAmount = null, splits = emptyList())
        val journal = listOf(expense, plain)

        // A €9,10 credit typed as EUR on a EUR account: the $10 purchase (charged €9,30) is offered.
        val found = RefundRules.candidates(
            journal, eur, "Bookshop", credited, refundId = null, creditCurrency = eur,
        )
        assertThat(found.map { it.expense.id }).containsExactly(1L, 7L)
        val foreign = found.first { it.expense.id == 1L }
        assertThat(foreign.charged).isEqualTo(Money(930, eur))
        assertThat(foreign.refundable).isEqualTo(Money(1000, usd))
        assertThat(found.first { it.expense.id == 7L }.charged).isNull()

        // Without the account's currency (or in another one) it stays out, as before.
        assertThat(RefundRules.candidates(journal, eur, null, credited, null).map { it.expense.id }).containsExactly(7L)
        assertThat(RefundRules.candidates(journal, gbp, null, credited, null, creditCurrency = gbp)).isEmpty()

        // Other refunds already linked narrow it in the purchase's currency.
        val earlier = expense.copy(
            id = 3, kind = TransactionKind.INCOME, amount = Money(400, usd), chargedAmount = Money(370, eur),
            splits = emptyList(), refundOf = 1, occurredAt = credited.atTime(9, 0),
        )
        val narrowed = RefundRules.candidates(journal + earlier, eur, null, credited, null, creditCurrency = eur)
        assertThat(narrowed.first { it.expense.id == 1L }.refundable).isEqualTo(Money(600, usd))
    }

    @Test
    fun aRefundOfAForeignPurchaseIsLimitedAndCreditedInTheOriginalCurrency() = runTest {
        // The user states $9,78 with the €9,10 credit from the statement.
        val refund = expense.copy(
            id = 2, kind = TransactionKind.INCOME, amount = Money(978, usd), chargedAmount = Money(910, eur),
            splits = emptyList(), refundOf = expense.id, occurredAt = day.plusDays(1).atTime(12, 0),
        )
        assertThat(RefundRules.checkRefund(refund.amount, day.plusDays(1), expense, Money.zero(usd))).isNull()
        // The limit is the purchase's $10, whatever the credit was.
        assertThat(RefundRules.checkRefund(Money(1001, usd), day.plusDays(1), expense, Money.zero(usd)))
            .isEqualTo(RefundProblem.ExceedsExpense(Money(1000, usd)))
        assertThat(RefundRules.checkRefund(Money(910, eur), day.plusDays(1), expense, Money.zero(eur)))
            .isEqualTo(RefundProblem.CurrencyMismatch(usd))
        // The ledger links it and budgets get the €9,10 actually credited.
        val credit = RefundLedger.credits(listOf(expense, refund)).single()
        assertThat(credit.amount).isEqualTo(Money(978, usd))
        assertThat(rates.creditsToBase(listOf(credit), eur).single().amount).isEqualTo(Money(910, eur))
    }

    @Test
    fun theOriginalRefundIsPrefilledFromTheCreditInProportionToTheCharge() {
        val refundable = Money(1000, usd)
        assertThat(RefundRules.originalOf(Money(910, eur), expense, refundable)).isEqualTo(Money(978, usd))
        assertThat(RefundRules.originalOf(Money(930, eur), expense, refundable)).isEqualTo(Money(1000, usd))
        assertThat(RefundRules.originalOf(Money(2000, eur), expense, Money(600, usd))).isEqualTo(Money(600, usd))
        assertThat(RefundRules.originalOf(Money(910, gbp), expense, refundable)).isNull()
        assertThat(RefundRules.originalOf(Money.zero(eur), expense, refundable)).isNull()
        assertThat(RefundRules.originalOf(Money(910, eur), expense.copy(chargedAmount = null), refundable)).isNull()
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
