package dev.antomanc.tameki.core.model.account

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.money.ExchangeRates
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AccountsTotalCalculatorTest {
    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")
    private val gbp = CurrencyCode("GBP")
    private val today = LocalDate.of(2026, 12, 6)

    /** USD → EUR at 0.90 on [today] only; every other pair has no rate. */
    private val rates = object : ExchangeRates {
        val asked = mutableListOf<LocalDate>()
        override suspend fun convert(money: Money, to: CurrencyCode, on: LocalDate): Money? {
            asked += on
            if (money.currency == usd && to == eur && on == today) return Money(money.minor * 9 / 10, eur)
            return null
        }

        override suspend fun setManualRate(from: CurrencyCode, to: CurrencyCode, rate: String, since: LocalDate) = Unit
        override suspend fun refreshRemoteRates(base: CurrencyCode): Boolean = true
    }

    private fun balance(id: Long, minor: Long?, currency: CurrencyCode = eur, included: Boolean = true) = AccountBalance(
        account = Account(id = id, name = "A$id", currency = currency, type = AccountType.BANK, includeInTotal = included),
        balance = minor?.let { Money(it, currency) },
        movementCount = 1,
    )

    @Test
    fun sumsSameCurrencyAccountsExactly() = runTest {
        val total = AccountsTotalCalculator.compute(listOf(balance(1, 100_00), balance(2, 250_50)), eur, today, rates)

        assertThat(total).isEqualTo(AccountsTotal(Money(350_50, eur), estimated = false, missingRate = emptyList(), tooLarge = false))
    }

    @Test
    fun negativeCardBalanceLowersTheTotal() = runTest {
        val total = AccountsTotalCalculator.compute(listOf(balance(1, 500_00), balance(2, -120_00)), eur, today, rates)

        assertThat(total?.amount).isEqualTo(Money(380_00, eur))
    }

    @Test
    fun foreignAccountConvertsAtTodaysRateAndMarksTheTotalEstimated() = runTest {
        val total = AccountsTotalCalculator.compute(listOf(balance(1, 100_00), balance(2, 100_00, usd)), eur, today, rates)

        assertThat(total).isEqualTo(AccountsTotal(Money(190_00, eur), estimated = true, missingRate = emptyList(), tooLarge = false))
        assertThat(rates.asked).containsExactly(today)
    }

    @Test
    fun accountWithoutARateIsLeftOutAndCounted() = runTest {
        val total = AccountsTotalCalculator.compute(
            listOf(balance(1, 100_00), balance(2, 50_00, gbp), balance(3, 10_00, usd)),
            eur,
            today,
            rates,
        )

        assertThat(total).isEqualTo(AccountsTotal(Money(109_00, eur), estimated = true, missingRate = listOf(Money(50_00, gbp)), tooLarge = false))
    }

    @Test
    fun noFigureWhenNoIncludedAccountCanBeConverted() = runTest {
        val total = AccountsTotalCalculator.compute(listOf(balance(1, 50_00, gbp), balance(2, 70_00, gbp)), eur, today, rates)

        assertThat(total).isEqualTo(AccountsTotal(amount = null, estimated = false, missingRate = listOf(Money(50_00, gbp), Money(70_00, gbp)), tooLarge = false))
    }

    @Test
    fun excludedAccountsDoNotCount() = runTest {
        val total = AccountsTotalCalculator.compute(
            listOf(balance(1, 100_00), balance(2, 900_00, included = false), balance(3, 5_00, gbp, included = false)),
            eur,
            today,
            rates,
        )

        // Only one account counts: the total still shows, equal to it.
        assertThat(total).isEqualTo(AccountsTotal(Money(100_00, eur), estimated = false, missingRate = emptyList(), tooLarge = false))
    }

    @Test
    fun hiddenWithFewerThanTwoActiveAccounts() = runTest {
        assertThat(AccountsTotalCalculator.compute(emptyList(), eur, today, rates)).isNull()
        assertThat(AccountsTotalCalculator.compute(listOf(balance(1, 100_00)), eur, today, rates)).isNull()
    }

    @Test
    fun archivedAccountsNeitherCountNorEnableTheTotal() = runTest {
        val archived = balance(2, 100_00).let { it.copy(account = it.account.copy(archived = true)) }

        assertThat(AccountsTotalCalculator.compute(listOf(balance(1, 100_00), archived), eur, today, rates)).isNull()
    }

    @Test
    fun hiddenWhenNoAccountCounts() = runTest {
        val total = AccountsTotalCalculator.compute(
            listOf(balance(1, 100_00, included = false), balance(2, 5_00, included = false)),
            eur,
            today,
            rates,
        )

        assertThat(total).isNull()
    }

    @Test
    fun overflowingBalanceGivesNoFigure() = runTest {
        val total = AccountsTotalCalculator.compute(listOf(balance(1, 100_00), balance(2, null)), eur, today, rates)

        assertThat(total).isEqualTo(AccountsTotal(amount = null, estimated = false, missingRate = emptyList(), tooLarge = true))
    }

    @Test
    fun overflowingBalanceOfAnExcludedAccountIsIgnored() = runTest {
        val total = AccountsTotalCalculator.compute(
            listOf(balance(1, 100_00), balance(2, 1_00), balance(3, null, included = false)),
            eur,
            today,
            rates,
        )

        assertThat(total?.amount).isEqualTo(Money(101_00, eur))
    }

    @Test
    fun sumBeyondMoneyRangeGivesNoFigure() = runTest {
        val total = AccountsTotalCalculator.compute(listOf(balance(1, Long.MAX_VALUE), balance(2, 1)), eur, today, rates)

        assertThat(total).isEqualTo(AccountsTotal(amount = null, estimated = false, missingRate = emptyList(), tooLarge = true))
    }

    @Test
    fun negativeSumBeyondMoneyRangeGivesNoFigure() = runTest {
        val total = AccountsTotalCalculator.compute(listOf(balance(1, Long.MIN_VALUE), balance(2, -1)), eur, today, rates)

        assertThat(total?.tooLarge).isTrue()
    }

    @Test
    fun largeBalancesThatCancelOutStayExact() = runTest {
        val total = AccountsTotalCalculator.compute(
            listOf(balance(1, Long.MAX_VALUE), balance(2, 1), balance(3, -10)),
            eur,
            today,
            rates,
        )

        assertThat(total?.amount).isEqualTo(Money(Long.MAX_VALUE - 9, eur))
    }
}
