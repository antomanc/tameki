package dev.antomanc.tameki.capture

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.CategoryKind
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.TransferProblem
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.DayTotal
import dev.antomanc.tameki.core.model.repository.InboxRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Test

class InboxAcceptTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-18T12:00:00Z"), ZoneOffset.UTC)
    private val eur = CurrencyCode("EUR")

    @Test
    fun acceptCreatesTransactionSuggestsCategoryAndRemembersMerchant() = runTest {
        val inbox = FakeInbox()
        val txs = FakeTransactions()
        val cats = FakeCategories(
            listOf(
                Category(1L, "Groceries", CategoryKind.EXPENSE, "groceries", 0L, null, false),
            ),
        )
        val accounts = FakeAccounts(
            listOf(Account(10L, "Card", eur, AccountType.CARD, false, 0)),
        )
        val itemId = inbox.upsert(
            InboxItem(
                draft = TransactionDraft(
                    kind = TransactionKind.EXPENSE,
                    amount = Money(450, eur),
                    merchant = "Esselunga",
                    categoryHint = "spesa",
                    occurredAt = LocalDateTime.of(2026, 11, 18, 11, 0),
                ),
                origin = TransactionSource.NOTIFICATION,
                rawText = "€4.50 at Esselunga",
                receivedAt = Instant.parse("2026-11-18T11:00:00Z"),
            ),
        )
        val accept = InboxAccept(inbox, txs, cats, accounts, clock)
        assertThat(accept.accept(itemId)).isTrue()
        assertThat(txs.stored).hasSize(1)
        assertThat(txs.stored.single().categoryId).isEqualTo(1L)
        assertThat(txs.stored.single().accountId).isEqualTo(10L)
        assertThat(cats.memory["Esselunga"]).isEqualTo(1L)
        assertThat(inbox.get(itemId)?.status).isEqualTo(InboxStatus.ACCEPTED)
    }

    @Test
    fun acceptUsesTheCaptureTimeWhenTheDraftHasNone() = runTest {
        val inbox = FakeInbox()
        val txs = FakeTransactions()
        val cats = FakeCategories(emptyList())
        val accounts = FakeAccounts(
            listOf(Account(10L, "Card", eur, AccountType.CARD, false, 0)),
        )
        val itemId = inbox.upsert(
            InboxItem(
                draft = TransactionDraft(
                    kind = TransactionKind.EXPENSE,
                    amount = Money(450, eur),
                    merchant = "Esselunga",
                ),
                origin = TransactionSource.NOTIFICATION,
                rawText = "€4.50 at Esselunga",
                // Captured at 11:00, accepted at 12:00: the movement belongs to the capture.
                receivedAt = Instant.parse("2026-11-18T11:00:00Z"),
            ),
        )
        val accept = InboxAccept(inbox, txs, cats, accounts, clock)
        assertThat(accept.accept(itemId)).isTrue()

        assertThat(txs.stored.single().occurredAt).isEqualTo(LocalDateTime.of(2026, 11, 18, 11, 0))
    }

    private fun transferItem(to: String?) = InboxItem(
        draft = TransactionDraft(
            kind = TransactionKind.TRANSFER,
            amount = Money(5_000, eur),
            accountHint = "Card",
            toAccountHint = to,
        ),
        origin = TransactionSource.NOTIFICATION,
        rawText = "Giroconto 50,00 EUR",
        receivedAt = Instant.parse("2026-11-18T11:00:00Z"),
    )

    @Test
    fun transferWithoutValidDestinationStaysPendingAndBooksNothing() = runTest {
        val inbox = FakeInbox()
        val txs = FakeTransactions()
        val accounts = FakeAccounts(
            listOf(
                Account(10L, "Card", eur, AccountType.CARD, false, 0),
                Account(11L, "Dollars", CurrencyCode("USD"), AccountType.BANK, false, 1),
            ),
        )
        val accept = InboxAccept(inbox, txs, FakeCategories(emptyList()), accounts, clock)
        for (to in listOf(null, "Ghost", "Card", "Dollars")) {
            val itemId = inbox.upsert(transferItem(to))
            assertThat(accept.accept(itemId)).isFalse()
            assertThat(inbox.get(itemId)?.status).isEqualTo(InboxStatus.PENDING)
        }
        assertThat(txs.stored).isEmpty()
    }

    @Test
    fun validTransferBooksBothSides() = runTest {
        val inbox = FakeInbox()
        val txs = FakeTransactions()
        val accounts = FakeAccounts(
            listOf(
                Account(10L, "Card", eur, AccountType.CARD, false, 0),
                Account(12L, "Bank", eur, AccountType.BANK, false, 1),
            ),
        )
        val accept = InboxAccept(inbox, txs, FakeCategories(emptyList()), accounts, clock)
        val itemId = inbox.upsert(transferItem("bank"))
        assertThat(accept.accept(itemId)).isTrue()
        assertThat(txs.stored.single().accountId).isEqualTo(10L)
        assertThat(txs.stored.single().toAccountId).isEqualTo(12L)
    }

    @Test
    fun invalidTransferSaysWhyAndBooksNothing() = runTest {
        val inbox = FakeInbox()
        val txs = FakeTransactions()
        val accounts = FakeAccounts(
            listOf(
                Account(10L, "Card", eur, AccountType.CARD, false, 0),
                Account(11L, "Savings", eur, AccountType.SAVINGS, true, 1),
                Account(12L, "Bank", eur, AccountType.BANK, false, 2),
            ),
        )
        val accept = InboxAccept(inbox, txs, FakeCategories(emptyList()), accounts, clock)
        // An archived destination resolves to nothing: hints only match active accounts.
        val archived = inbox.upsert(transferItem("Savings"))
        assertThat(accept.acceptWithOutcome(archived))
            .isEqualTo(InboxAcceptOutcome.InvalidTransfer(TransferProblem.NoDestination))
        // No source hint: the preferred card is never borrowed as the source of a transfer.
        val noSource = inbox.upsert(transferItem("Bank").let { it.copy(draft = it.draft.copy(accountHint = null)) })
        assertThat(accept.acceptWithOutcome(noSource))
            .isEqualTo(InboxAcceptOutcome.InvalidTransfer(TransferProblem.NoSource))
        assertThat(inbox.get(noSource)?.status).isEqualTo(InboxStatus.PENDING)
        assertThat(txs.stored).isEmpty()
    }

    private val card = Account(10L, "Card", eur, AccountType.CARD, false, 0)

    private suspend fun FakeInbox.capture(merchant: String? = "ESSELUNGA SPA", minor: Long = 1250): Long = upsert(
        InboxItem(
            draft = TransactionDraft(
                kind = TransactionKind.EXPENSE,
                amount = Money(minor, eur),
                merchant = merchant,
                occurredAt = LocalDateTime.of(2026, 11, 18, 11, 0),
            ),
            origin = TransactionSource.NOTIFICATION,
            rawText = "Pagamento di 12,50 EUR presso ESSELUNGA SPA",
            receivedAt = Instant.parse("2026-11-18T11:00:00Z"),
        ),
    )

    private fun recordedByHand(txs: FakeTransactions, minor: Long = 1250): Long {
        txs.stored += Transaction(
            id = txs.stored.size + 1L,
            kind = TransactionKind.EXPENSE,
            amount = Money(minor, eur),
            accountId = card.id,
            merchant = "Esselunga",
            occurredAt = LocalDateTime.of(2026, 11, 17, 19, 30),
        )
        return txs.stored.last().id
    }

    @Test
    fun aLikelyDuplicateIsNotBookedAndStaysPending() = runTest {
        val inbox = FakeInbox()
        val txs = FakeTransactions()
        val manual = recordedByHand(txs)
        val itemId = inbox.capture()
        val accept = InboxAccept(inbox, txs, FakeCategories(emptyList()), FakeAccounts(listOf(card)), clock)

        assertThat(accept.acceptWithOutcome(itemId)).isEqualTo(InboxAcceptOutcome.LikelyDuplicate(manual))
        assertThat(txs.stored).hasSize(1)
        assertThat(inbox.get(itemId)?.status).isEqualTo(InboxStatus.PENDING)
    }

    @Test
    fun weakEvidenceBooksAsUsual() = runTest {
        val inbox = FakeInbox()
        val txs = FakeTransactions()
        recordedByHand(txs, minor = 1290)
        val accept = InboxAccept(inbox, txs, FakeCategories(emptyList()), FakeAccounts(listOf(card)), clock)

        assertThat(accept.acceptWithOutcome(inbox.capture())).isEqualTo(InboxAcceptOutcome.Accepted)
        assertThat(accept.acceptWithOutcome(inbox.capture(merchant = null, minor = 1290)))
            .isEqualTo(InboxAcceptOutcome.Accepted)
        assertThat(txs.stored).hasSize(3)
    }

    @Test
    fun aBookedCaptureIsTiedToItsMovementAndNeverOfferedAgain() = runTest {
        val inbox = FakeInbox()
        val txs = FakeTransactions()
        val accept = InboxAccept(inbox, txs, FakeCategories(emptyList()), FakeAccounts(listOf(card)), clock)
        val first = inbox.capture()
        assertThat(accept.acceptWithOutcome(first)).isEqualTo(InboxAcceptOutcome.Accepted)
        assertThat(inbox.get(first)?.transactionId).isEqualTo(txs.stored.single().id)

        // The movement booked from the first capture is tied to it: a second capture of the same
        // payment is not compared with it.
        assertThat(accept.acceptWithOutcome(inbox.capture())).isEqualTo(InboxAcceptOutcome.Accepted)
    }

    @Test
    fun aMovementConfirmedAsADuplicateIsNotOfferedTwice() = runTest {
        val inbox = FakeInbox()
        val txs = FakeTransactions()
        val manual = recordedByHand(txs)
        val accept = InboxAccept(inbox, txs, FakeCategories(emptyList()), FakeAccounts(listOf(card)), clock)
        val first = inbox.capture()
        inbox.setStatus(first, InboxStatus.DISMISSED)
        inbox.link(first, manual)

        assertThat(accept.acceptWithOutcome(inbox.capture())).isEqualTo(InboxAcceptOutcome.Accepted)
    }

    @Test
    fun preferredAccountPrefersCard() {
        val cash = Account(1L, "Cash", eur, AccountType.CASH, false, 0)
        val card = Account(2L, "Card", eur, AccountType.CARD, false, 1)
        assertThat(InboxAccept.preferredAccount(listOf(cash, card))?.id).isEqualTo(2L)
    }

    private class FakeInbox : InboxRepository {
        private val items = mutableListOf<InboxItem>()
        private var next = 1L
        override fun observe(status: InboxStatus?): Flow<List<InboxItem>> =
            MutableStateFlow(items.toList()).map { list ->
                status?.let { s -> list.filter { it.status == s } } ?: list
            }
        override suspend fun get(id: Long) = items.firstOrNull { it.id == id }
        override suspend fun upsert(item: InboxItem): Long {
            val id = if (item.id == 0L) next++ else item.id
            items.removeAll { it.id == id }
            items += item.copy(id = id)
            return id
        }
        override suspend fun setStatus(id: Long, status: InboxStatus) {
            val i = items.indexOfFirst { it.id == id }
            if (i >= 0) items[i] = items[i].copy(status = status)
        }
    }

    private class FakeTransactions : TransactionRepository {
        val stored = mutableListOf<Transaction>()
        override fun observe(filter: TransactionFilter) = flowOf(stored.toList())
        override fun observeDayTotals(filter: TransactionFilter): Flow<List<DayTotal>> = flowOf(emptyList())
        override suspend fun get(id: Long) = stored.firstOrNull { it.id == id }
        override suspend fun upsert(transaction: Transaction): Long {
            stored += transaction.copy(id = stored.size + 1L)
            return stored.last().id
        }
        override suspend fun delete(id: Long) { stored.removeAll { it.id == id } }
    }

    private class FakeCategories(private val all: List<Category>) : CategoryRepository {
        val memory = mutableMapOf<String, Long>()
        override fun observeAll(includeArchived: Boolean) = flowOf(all)
        override suspend fun get(id: Long) = all.firstOrNull { it.id == id }
        override suspend fun upsert(category: Category) = category.id
        override suspend fun archive(id: Long, archived: Boolean) = Unit
        override fun observeMerchantCategoryMemory() = flowOf(memory.toMap())
        override suspend fun rememberMerchantCategory(merchant: String, categoryId: Long) {
            memory[merchant] = categoryId
        }
    }

    private class FakeAccounts(private val all: List<Account>) : AccountRepository {
        override fun observeAll(includeArchived: Boolean) = flowOf(all)
        override suspend fun get(id: Long) = all.firstOrNull { it.id == id }
        override suspend fun upsert(account: Account) = account.id
        override suspend fun archive(id: Long, archived: Boolean) = Unit
    }
}
