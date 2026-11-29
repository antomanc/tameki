package dev.antomanc.tameki.core.model.entity

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import java.time.LocalDateTime
import org.junit.Test

class TransferRulesTest {
    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")
    private val card = Account(id = 1, name = "Card", currency = eur, type = AccountType.CARD)
    private val bank = Account(id = 2, name = "Bank", currency = eur, type = AccountType.BANK, customName = "Conto")
    private val dollars = Account(id = 3, name = "Dollars", currency = usd, type = AccountType.BANK)
    private val old = Account(id = 4, name = "Old", currency = eur, type = AccountType.SAVINGS, archived = true)
    private val accounts = listOf(card, bank, dollars, old)
    private val at = LocalDateTime.of(2026, 11, 20, 10, 0)

    @Test
    fun validBetweenTwoAccountsInTheAmountsCurrency() {
        assertThat(TransferRules.check(1, 2, eur, accounts)).isNull()
    }

    @Test
    fun archivedDestinationIsFlagged() {
        // Balances count active accounts only: crediting an archived one would credit nothing.
        assertThat(TransferRules.check(1, 4, eur, accounts)).isEqualTo(TransferProblem.ArchivedDestination)
    }

    @Test
    fun archivedSourceIsStillASource() {
        assertThat(TransferRules.check(4, 1, eur, accounts)).isNull()
    }

    @Test
    fun missingDestination() {
        assertThat(TransferRules.check(1, null, eur, accounts)).isEqualTo(TransferProblem.NoDestination)
    }

    @Test
    fun unknownDestinationCountsAsMissing() {
        assertThat(TransferRules.check(1, 99, eur, accounts)).isEqualTo(TransferProblem.NoDestination)
    }

    @Test
    fun sameAccount() {
        assertThat(TransferRules.check(1, 1, eur, accounts)).isEqualTo(TransferProblem.SameAccount)
    }

    @Test
    fun accountsInDifferentCurrencies() {
        assertThat(TransferRules.check(1, 3, eur, accounts))
            .isEqualTo(TransferProblem.AccountCurrenciesDiffer(from = eur, to = usd))
    }

    @Test
    fun amountInAnotherCurrencyThanBothAccounts() {
        assertThat(TransferRules.check(1, 2, usd, accounts))
            .isEqualTo(TransferProblem.AmountCurrencyDiffers(amount = usd, accounts = eur))
    }

    @Test
    fun amountCurrencyUnknownIsNotChecked() {
        assertThat(TransferRules.check(1, 2, null, accounts)).isNull()
    }

    @Test
    fun unknownOrMissingSourceIsFlagged() {
        assertThat(TransferRules.check(42, 2, eur, accounts)).isEqualTo(TransferProblem.NoSource)
        assertThat(TransferRules.check(null, 2, eur, accounts)).isEqualTo(TransferProblem.NoSource)
        // The destination is named first: it is the side the sheet asks for.
        assertThat(TransferRules.check(42, null, usd, accounts)).isEqualTo(TransferProblem.NoDestination)
    }

    @Test
    fun problemOfIgnoresExpensesAndIncome() {
        val expense = Transaction(kind = TransactionKind.EXPENSE, amount = Money(500, eur), accountId = 1, occurredAt = at)
        val income = expense.copy(kind = TransactionKind.INCOME, toAccountId = 1)
        assertThat(TransferRules.problemOf(expense, accounts)).isNull()
        assertThat(TransferRules.problemOf(income, accounts)).isNull()
    }

    @Test
    fun needingFixKeepsOnlyBrokenTransfersInOrder() {
        val ok = Transaction(id = 1, kind = TransactionKind.TRANSFER, amount = Money(500, eur), accountId = 1, toAccountId = 2, occurredAt = at)
        val oneSided = ok.copy(id = 2, toAccountId = null)
        val loop = ok.copy(id = 3, toAccountId = 1)
        val crossCurrency = ok.copy(id = 4, toAccountId = 3)
        val expense = ok.copy(id = 5, kind = TransactionKind.EXPENSE, toAccountId = null)
        val toArchived = ok.copy(id = 6, toAccountId = 4)
        val ghostSource = ok.copy(id = 7, accountId = 42)
        val result = TransferRules.needingFix(
            listOf(ok, oneSided, loop, crossCurrency, expense, toArchived, ghostSource),
            accounts,
        )
        assertThat(result.map { it.id }).containsExactly(2L, 3L, 4L, 6L, 7L).inOrder()
    }

    @Test
    fun accountByHintMatchesNameOrCustomNameIgnoringCase() {
        assertThat(TransferRules.accountByHint(" card ", accounts)).isEqualTo(card)
        assertThat(TransferRules.accountByHint("conto", accounts)).isEqualTo(bank)
        assertThat(TransferRules.accountByHint("BANK", accounts)).isEqualTo(bank)
    }

    @Test
    fun accountByHintSkipsArchivedAccounts() {
        val oldCash = Account(id = 10, name = "Cash", currency = eur, type = AccountType.CASH, archived = true)
        val cash = Account(id = 11, name = "Cash", currency = eur, type = AccountType.CASH, sortOrder = 5)
        assertThat(TransferRules.accountByHint("cash", listOf(oldCash, cash))).isEqualTo(cash)
        assertThat(TransferRules.accountByHint("Old", accounts)).isNull()
    }

    @Test
    fun accountByHintNeverGuesses() {
        assertThat(TransferRules.accountByHint("Wallet", accounts)).isNull()
        assertThat(TransferRules.accountByHint("  ", accounts)).isNull()
        assertThat(TransferRules.accountByHint(null, accounts)).isNull()
    }
}
