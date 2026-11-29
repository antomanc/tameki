package dev.antomanc.tameki.core.data

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.refund.RefundLedger
import dev.antomanc.tameki.core.model.refund.RefundProblem
import dev.antomanc.tameki.core.model.repository.CheckedWrite
import java.time.LocalDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Refund links in Room: by index, re-checked inside the write, imported atomically, kept across delete. */
class RefundRepositoryTest : DbTestRule() {
    private val eur = CurrencyCode("EUR")

    private suspend fun card() = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))

    private fun expense(cardId: Long, minor: Long = 8_000L) = Transaction(
        kind = TransactionKind.EXPENSE,
        amount = Money(minor, eur),
        accountId = cardId,
        merchant = "Zalando",
        occurredAt = LocalDateTime.of(2026, 11, 2, 12, 0),
    )

    private fun refund(cardId: Long, of: Long?, minor: Long, day: Int = 10) = Transaction(
        kind = TransactionKind.INCOME,
        amount = Money(minor, eur),
        accountId = cardId,
        merchant = "Zalando",
        occurredAt = LocalDateTime.of(2026, 11, day, 9, 0),
        refundOf = of,
    )

    @Test
    fun refundsAreReadByTheirExpense() = runTest {
        val cardId = card()
        val a = transactions.upsert(expense(cardId))
        val b = transactions.upsert(expense(cardId))
        transactions.upsert(refund(cardId, of = a, minor = 1_000))
        transactions.upsert(refund(cardId, of = b, minor = 2_000))
        transactions.upsert(refund(cardId, of = null, minor = 3_000))

        assertThat(transactions.refundsOf(listOf(a)).map { it.amount.minor }).containsExactly(1_000L)
        assertThat(transactions.refundsOf(listOf(a, b)).map { it.amount.minor }).containsExactly(1_000L, 2_000L)
    }

    @Test
    fun aCheckedWriteSeesARefundLinkedSinceTheFormWasFilled() = runTest {
        val cardId = card()
        val expenseId = transactions.upsert(expense(cardId))
        // Validated against an empty snapshot; meanwhile €60 was linked elsewhere.
        transactions.upsert(refund(cardId, of = expenseId, minor = 6_000))

        val result = transactions.upsertChecked(refund(cardId, of = expenseId, minor = 5_000))

        assertThat(result).isEqualTo(CheckedWrite.Refused(RefundProblem.ExceedsExpense(Money(2_000, eur))))
        assertThat(transactions.observe().first()).hasSize(2)
    }

    @Test
    fun aCheckedWriteRefusesShrinkingAnExpenseBelowItsRefunds() = runTest {
        val cardId = card()
        val expenseId = transactions.upsert(expense(cardId))
        transactions.upsert(refund(cardId, of = expenseId, minor = 8_000))
        val stored = checkNotNull(transactions.get(expenseId))

        val result = transactions.upsertChecked(stored.copy(amount = Money(5_000, eur)))

        assertThat(result).isInstanceOf(CheckedWrite.Refused::class.java)
        assertThat(checkNotNull(transactions.get(expenseId)).amount).isEqualTo(Money(8_000, eur))
    }

    @Test
    fun anImportIsWrittenWithItsLinksInOneGo() = runTest {
        val cardId = card()
        val ids = transactions.importLinked(
            rows = listOf(refund(cardId, of = null, minor = 3_000), expense(cardId)),
            refundTargets = mapOf(0 to 1),
        )
        assertThat(checkNotNull(transactions.get(ids[0])).refundOf).isEqualTo(ids[1])
    }

    @Test
    fun deletingTheExpenseKeepsTheLinkAndUndoRestoresTheCredit() = runTest {
        val cardId = card()
        val expenseId = transactions.upsert(expense(cardId))
        val refundId = transactions.upsert(refund(cardId, of = expenseId, minor = 3_000))

        val deleted = checkNotNull(transactions.deleteForUndo(expenseId))
        assertThat(checkNotNull(transactions.get(refundId)).refundOf).isEqualTo(expenseId)
        assertThat(RefundLedger.credits(transactions.observe().first())).isEmpty()

        transactions.restore(deleted)
        assertThat(RefundLedger.credits(transactions.observe().first()).single().amount).isEqualTo(Money(3_000, eur))
    }

    @Test
    fun deletingTheRefundAndUndoBringsItsLinkBack() = runTest {
        val cardId = card()
        val expenseId = transactions.upsert(expense(cardId))
        val refundId = transactions.upsert(refund(cardId, of = expenseId, minor = 3_000))

        val deleted = checkNotNull(transactions.deleteForUndo(refundId))
        assertThat(transactions.refundsOf(listOf(expenseId))).isEmpty()

        transactions.restore(deleted)
        assertThat(transactions.refundsOf(listOf(expenseId)).single().id).isEqualTo(refundId)
    }
}
