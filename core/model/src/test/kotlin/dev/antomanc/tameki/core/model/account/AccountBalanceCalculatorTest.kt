package dev.antomanc.tameki.core.model.account

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.Split
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import java.time.LocalDate
import java.time.LocalTime
import java.time.LocalDateTime
import org.junit.Test

class AccountBalanceCalculatorTest {
    private val eur = CurrencyCode("EUR")
    private val now = LocalDateTime.of(2026, 11, 19, 9, 30)

    @Test
    fun computesBalancesAcrossOpeningIncomeExpenseAndTransfers() {
        val cash = Account(id = 1, name = "Cash", currency = eur, type = AccountType.CASH, sortOrder = 0)
        val bank = Account(id = 2, name = "Bank", currency = eur, type = AccountType.BANK, sortOrder = 1)
        val archived = Account(id = 3, name = "Old", currency = eur, type = AccountType.CARD, archived = true, sortOrder = 2)

        val txs = listOf(
            Transaction(
                id = 1,
                kind = TransactionKind.INCOME,
                amount = Money(100_00, eur),
                accountId = 1,
                occurredAt = now,
                source = TransactionSource.OPENING_BALANCE,
            ),
            Transaction(
                id = 2,
                kind = TransactionKind.INCOME,
                amount = Money(500_00, eur),
                accountId = 2,
                occurredAt = now,
            ),
            Transaction(
                id = 3,
                kind = TransactionKind.EXPENSE,
                amount = Money(25_50, eur),
                accountId = 1,
                occurredAt = now,
            ),
            Transaction(
                id = 4,
                kind = TransactionKind.TRANSFER,
                amount = Money(150_00, eur),
                accountId = 2,
                toAccountId = 1,
                occurredAt = now,
            ),
        )

        val balances = AccountBalanceCalculator.compute(listOf(bank, archived, cash), txs)
        assertThat(balances.map { it.account.id }).containsExactly(1L, 2L).inOrder()
        // Cash: 100 - 25.50 + 150 = 224.50
        assertThat(balances[0].balance).isEqualTo(Money(224_50, eur))
        assertThat(balances[0].movementCount).isEqualTo(3)
        // Bank: 500 - 150 = 350.00
        assertThat(balances[1].balance).isEqualTo(Money(350_00, eur))
        assertThat(balances[1].movementCount).isEqualTo(2)
    }

    @Test
    fun calculatesTheClosingBalanceUsingNativeCurrencyPostings() {
        val card = Account(id = 1, name = "Card", currency = eur, type = AccountType.CARD)
        val date = now.toLocalDate()
        val opening = Transaction(
            kind = TransactionKind.INCOME,
            amount = Money(10_000, eur),
            accountId = card.id,
            occurredAt = date.minusDays(1).atStartOfDay(),
            source = TransactionSource.OPENING_BALANCE,
        )
        val expense = opening.copy(
            id = 2,
            kind = TransactionKind.EXPENSE,
            amount = Money(3_000, eur),
            splits = listOf(Split(1, Money(2_000, eur)), Split(2, Money(1_000, eur))),
            occurredAt = now,
            source = TransactionSource.MANUAL,
        )
        val refund = opening.copy(
            amount = Money(500, eur), refundOf = expense.id, occurredAt = now, source = TransactionSource.MANUAL,
        )
        val incoming = refund.copy(
            kind = TransactionKind.TRANSFER, amount = Money(800, eur),
            accountId = 2, toAccountId = card.id, refundOf = null,
        )
        val outgoing = incoming.copy(amount = Money(1_300, eur), accountId = card.id, toAccountId = 2)
        val charge = expense.copy(
            amount = Money(12_000, eur),
            splits = emptyList(),
            source = TransactionSource.RECURRING,
            recurringId = 1,
            occurredAt = date.atTime(LocalTime.MAX),
        )
        val foreign = expense.copy(amount = Money(1_000, CurrencyCode("USD")), splits = emptyList())
        val future = expense.copy(occurredAt = date.plusDays(1).atStartOfDay())
        val result = AccountBalanceCalculator.atDate(
            card,
            listOf(opening, expense, refund, incoming, outgoing, charge, foreign, future, expense.copy(accountId = 3)),
            date,
        )
        assertThat(result.balance).isEqualTo(Money(-5_000, eur))
        assertThat(result.excludesOtherCurrencies).isTrue()
        assertThat(result.difference(Money(-5_500, eur))).isEqualTo(Money(-500, eur))
        assertThat(result.difference(Money(-5_000, eur))).isEqualTo(Money.zero(eur))
        assertThat(result.difference(Money(Long.MAX_VALUE, eur))).isNull()
    }

    @Test
    fun noMovementsOnOrBeforeTheDateGiveZeroAndNoCurrencyNotice() {
        val cash = Account(id = 1, name = "Cash", currency = eur, type = AccountType.CASH)
        val foreign = Transaction(
            kind = TransactionKind.EXPENSE,
            amount = Money(1_000, CurrencyCode("USD")),
            accountId = cash.id,
            occurredAt = now,
        )
        val before = now.toLocalDate().minusDays(1)
        val result = AccountBalanceCalculator.atDate(cash, listOf(foreign, foreign.copy(accountId = 2)), before)
        assertThat(result).isEqualTo(BalanceAtDate(Money.zero(eur), false))
    }

    @Test
    fun ledgerReportsOverflowAndKeepsRepresentableTotalsAfterOffsettingMovements() {
        val cash = Account(id = 1, name = "Cash", currency = eur, type = AccountType.CASH, archived = true)
        val income = Transaction(
            kind = TransactionKind.INCOME,
            amount = Money(Long.MAX_VALUE, eur),
            accountId = cash.id,
            occurredAt = now,
        )
        val extra = income.copy(amount = Money(1L, eur))
        val date = now.toLocalDate()
        val result = AccountBalanceCalculator.atDate(cash, listOf(income, extra), date)
        assertThat(result.balance).isNull()
        assertThat(result.difference(extra.amount)).isNull()

        val expense = extra.copy(kind = TransactionKind.EXPENSE)
        assertThat(AccountBalanceCalculator.atDate(cash, listOf(income, extra, expense), date).balance)
            .isEqualTo(income.amount)
        val largeExpense = income.copy(kind = TransactionKind.EXPENSE)
        assertThat(AccountBalanceCalculator.atDate(cash, listOf(largeExpense, expense), date).balance)
            .isEqualTo(Money(Long.MIN_VALUE, eur))
        assertThat(AccountBalanceCalculator.atDate(cash, listOf(largeExpense, expense, expense), date).balance)
            .isNull()
    }

    @Test
    fun reviewStarts29DaysBeforeTheSelectedDayAcrossYears() {
        assertThat(AccountBalanceCalculator.reviewStart(LocalDate.of(2026, 1, 10)))
            .isEqualTo(LocalDate.of(2025, 12, 12))
    }
}
