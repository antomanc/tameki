package dev.antomanc.tameki.core.data

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransferRules
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import java.time.LocalDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The SQL that counts and lists broken transfers must agree with [TransferRules] row for row. */
class TransferSqlTest : DbTestRule() {
    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")

    @Test
    fun countAndFilterMatchTheKotlinRule() = runTest {
        val card = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val bank = accounts.upsert(Account(name = "Bank", currency = eur, type = AccountType.BANK, sortOrder = 1))
        val dollars = accounts.upsert(Account(name = "Dollars", currency = usd, type = AccountType.BANK, sortOrder = 2))
        val old = accounts.upsert(
            Account(name = "Old", currency = eur, type = AccountType.SAVINGS, archived = true, sortOrder = 3),
        )
        val ghost = 999L
        var minute = 0
        suspend fun transfer(from: Long, to: Long?, currency: CurrencyCode = eur, kind: TransactionKind = TransactionKind.TRANSFER) =
            transactions.upsert(
                Transaction(
                    kind = kind,
                    amount = Money(1_000, currency),
                    accountId = from,
                    toAccountId = to,
                    occurredAt = LocalDateTime.of(2026, 11, 18, 9, minute++),
                ),
            )
        val valid = transfer(card, bank)
        val fromArchived = transfer(old, card)
        val oneSided = transfer(card, null)
        val loop = transfer(card, card)
        val toGhost = transfer(card, ghost)
        val fromGhost = transfer(ghost, bank)
        val toArchived = transfer(card, old)
        val crossAccounts = transfer(card, dollars)
        val foreignAmount = transfer(card, bank, usd)
        val expense = transfer(card, null, kind = TransactionKind.EXPENSE)

        val all = transactions.observe().first()
        val ledger = accounts.observeAll(includeArchived = true).first()
        val expected = TransferRules.needingFix(all, ledger).map { it.id }.toSet()
        assertThat(expected)
            .containsExactly(oneSided, loop, toGhost, fromGhost, toArchived, crossAccounts, foreignAmount)
        assertThat(expected).containsNoneOf(valid, fromArchived, expense)

        assertThat(transactions.observeTransfersToFixCount().first()).isEqualTo(expected.size)
        val listed = transactions.observe(TransactionFilter(transfersToFix = true)).first().map { it.id }
        assertThat(listed.toSet()).isEqualTo(expected)
    }

    @Test
    fun archivingADestinationRaisesTheCount() = runTest {
        val card = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val bank = accounts.upsert(Account(name = "Bank", currency = eur, type = AccountType.BANK, sortOrder = 1))
        transactions.upsert(
            Transaction(
                kind = TransactionKind.TRANSFER,
                amount = Money(1_000, eur),
                accountId = card,
                toAccountId = bank,
                occurredAt = LocalDateTime.of(2026, 11, 18, 9, 0),
            ),
        )
        assertThat(transactions.observeTransfersToFixCount().first()).isEqualTo(0)
        accounts.archive(bank, true)
        assertThat(transactions.observeTransfersToFixCount().first()).isEqualTo(1)
    }
}
