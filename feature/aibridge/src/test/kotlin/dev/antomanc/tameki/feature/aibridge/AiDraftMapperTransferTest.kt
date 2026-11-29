package dev.antomanc.tameki.feature.aibridge

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.ai.ProblemCode
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Test

class AiDraftMapperTransferTest {
    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val accounts = listOf(
        Account(id = 1, name = "Card", currency = eur, type = AccountType.CARD),
        Account(id = 2, name = "Bank", currency = eur, type = AccountType.BANK),
        Account(id = 3, name = "Dollars", currency = usd, type = AccountType.BANK),
    )

    private fun transfer(to: String?, from: String = "Card", currency: CurrencyCode = eur) = TransactionDraft(
        kind = TransactionKind.TRANSFER,
        amount = Money(5000, currency),
        accountHint = from,
        toAccountHint = to,
        occurredAt = LocalDateTime.of(2026, 11, 18, 12, 0),
    )

    private fun resolve(draft: TransactionDraft) =
        AiDraftMapper.resolveTransaction(draft, emptyList(), accounts, path = "transactions[0]")

    @Test
    fun validTransferBooksBothSides() {
        val resolved = resolve(transfer(to = "bank"))
        assertThat(resolved.problems).isEmpty()
        val tx = AiDraftMapper.toTransaction(resolved, clock)
        assertThat(tx?.accountId).isEqualTo(1L)
        assertThat(tx?.toAccountId).isEqualTo(2L)
        assertThat(tx?.categoryId).isNull()
    }

    @Test
    fun transferWithoutDestinationIsSkippedNotBookedOneSided() {
        val resolved = resolve(transfer(to = null))
        assertThat(resolved.problems.map { it.code }).containsExactly(ProblemCode.TRANSFER_NO_DESTINATION)
        assertThat(AiDraftMapper.toTransaction(resolved, clock)).isNull()
    }

    @Test
    fun unknownDestinationNamesTheHint() {
        val problem = resolve(transfer(to = "Wallet")).problems.single()
        assertThat(problem.code).isEqualTo(ProblemCode.TRANSFER_NO_DESTINATION)
        assertThat(problem.arg).isEqualTo("Wallet")
    }

    @Test
    fun sameAccountIsRejected() {
        val resolved = resolve(transfer(to = "Card"))
        assertThat(resolved.problems.map { it.code }).containsExactly(ProblemCode.TRANSFER_SAME_ACCOUNT)
        assertThat(AiDraftMapper.toTransaction(resolved, clock)).isNull()
    }

    @Test
    fun crossCurrencyAccountsAreRejected() {
        val resolved = resolve(transfer(to = "Dollars"))
        assertThat(resolved.problems.single().code).isEqualTo(ProblemCode.TRANSFER_CURRENCY_MISMATCH)
        assertThat(resolved.problems.single().arg).isEqualTo("EUR → USD")
        assertThat(AiDraftMapper.toTransaction(resolved, clock)).isNull()
    }

    @Test
    fun amountInAnotherCurrencyIsRejected() {
        val resolved = resolve(transfer(to = "Bank", currency = usd))
        assertThat(resolved.problems.single().code).isEqualTo(ProblemCode.TRANSFER_CURRENCY_MISMATCH)
    }

    @Test
    fun expensesIgnoreTheDestinationHint() {
        val resolved = resolve(transfer(to = "Bank").copy(kind = TransactionKind.EXPENSE))
        assertThat(resolved.problems).isEmpty()
        assertThat(AiDraftMapper.toTransaction(resolved, clock)?.toAccountId).isNull()
    }

    @Test
    fun transferWithoutASourceIsFlaggedAndSkipped() {
        val resolved = resolve(transfer(to = "Bank").copy(accountHint = null))
        assertThat(resolved.accountId).isNull()
        assertThat(resolved.problems.map { it.code }).containsExactly(ProblemCode.NO_ACCOUNT)
        assertThat(AiDraftMapper.toTransaction(resolved, clock)).isNull()
    }

    @Test
    fun expenseWithoutASourceStillUsesTheFirstAccount() {
        val resolved = resolve(transfer(to = null).copy(kind = TransactionKind.EXPENSE, accountHint = null))
        assertThat(resolved.accountId).isEqualTo(1L)
        assertThat(resolved.problems).isEmpty()
    }

    @Test
    fun archivedDestinationIsNeverMatched() {
        val withArchived = accounts + Account(id = 4, name = "Old", currency = eur, type = AccountType.SAVINGS, archived = true)
        val resolved = AiDraftMapper.resolveTransaction(transfer(to = "Old"), emptyList(), withArchived, path = "transactions[0]")
        assertThat(resolved.toAccountId).isNull()
        assertThat(resolved.problems.single().code).isEqualTo(ProblemCode.TRANSFER_NO_DESTINATION)
    }
}
