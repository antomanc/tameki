package dev.antomanc.tameki.core.data

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.repository.RoomInboxLedger
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.capture.DuplicateAnswerResult
import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.model.capture.InboxAcceptResult
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

/** Each inbox write is all or nothing: claim, movement and link commit together. */
class InboxLedgerTest : DbTestRule() {
    private val eur = CurrencyCode("EUR")
    private var accountId = 0L
    private lateinit var ledger: RoomInboxLedger

    @Before
    fun initLedger() {
        ledger = RoomInboxLedger(db, transactions)
        accountId = kotlinx.coroutines.runBlocking {
            accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        }
    }

    private suspend fun pending(): Long = inbox.upsert(
        InboxItem(
            draft = TransactionDraft(amount = Money(1_250, eur), merchant = "ESSELUNGA SPA"),
            origin = TransactionSource.NOTIFICATION,
            rawText = "Pagamento di 12,50 EUR presso ESSELUNGA SPA",
            receivedAt = Instant.parse("2026-11-18T09:00:00Z"),
        ),
    )

    private fun movement(merchant: String = "ESSELUNGA SPA") = Transaction(
        kind = TransactionKind.EXPENSE,
        amount = Money(1_250, eur),
        accountId = accountId,
        merchant = merchant,
        occurredAt = LocalDateTime.of(2026, 11, 18, 10, 0),
        source = TransactionSource.NOTIFICATION,
    )

    @Test
    fun `an accept books, accepts and links in one write`() = runTest {
        val item = pending()
        val result = ledger.accept(item, movement())

        val booked = (result as InboxAcceptResult.Booked).transactionId
        assertThat(transactions.get(booked)?.merchant).isEqualTo("ESSELUNGA SPA")
        assertThat(inbox.get(item)?.status).isEqualTo(InboxStatus.ACCEPTED)
        assertThat(inbox.get(item)?.transactionId).isEqualTo(booked)
    }

    @Test
    fun `the notification wins the claim, so the review sheet books nothing and keeps its link`() = runTest {
        val item = pending()
        // The notification's Add books the capture while the sheet is still open on it.
        val fromNotification = (ledger.accept(item, movement()) as InboxAcceptResult.Booked).transactionId

        // Then the sheet's Save arrives with the user's edits.
        val fromSheet = ledger.accept(item, movement(merchant = "Esselunga"))

        assertThat(fromSheet).isEqualTo(InboxAcceptResult.AlreadyHandled)
        assertThat(transactions.observe().first().map { it.id }).containsExactly(fromNotification)
        assertThat(inbox.get(item)?.transactionId).isEqualTo(fromNotification)
    }

    @Test
    fun `a failure between the writes leaves the item pending with nothing booked`() = runTest {
        val item = pending()
        // The movement is written, then the write fails before the link: the transaction rolls
        // back the movement and the claim with it.
        val failing = object : TransactionRepository by transactions {
            override suspend fun upsert(transaction: Transaction): Long {
                transactions.upsert(transaction)
                throw IOException("disk full")
            }
        }
        val broken = RoomInboxLedger(db, failing)

        val thrown = runCatchingCancellable { broken.accept(item, movement()) }.exceptionOrNull()

        assertThat(thrown).isInstanceOf(IOException::class.java)
        assertThat(transactions.observe().first()).isEmpty()
        assertThat(inbox.get(item)?.status).isEqualTo(InboxStatus.PENDING)
        assertThat(inbox.get(item)?.transactionId).isNull()
        assertThat(inbox.get(item)?.rawText).isNotEmpty()
    }

    @Test
    fun `a failed fallback of already recorded leaves the item pending`() = runTest {
        val item = pending()
        val failing = object : TransactionRepository by transactions {
            override suspend fun upsert(transaction: Transaction): Long {
                transactions.upsert(transaction)
                throw IOException("disk full")
            }
        }
        // The compared movement is gone, so the answer falls back to booking, which fails.
        val thrown = runCatchingCancellable { RoomInboxLedger(db, failing).dismissAsDuplicate(item, matchId = 99, movement()) }
            .exceptionOrNull()

        assertThat(thrown).isInstanceOf(IOException::class.java)
        assertThat(transactions.observe().first()).isEmpty()
        assertThat(inbox.get(item)?.status).isEqualTo(InboxStatus.PENDING)
    }

    @Test
    fun `already recorded dismisses and ties the item to the movement it repeats`() = runTest {
        val typed = transactions.upsert(movement(merchant = "Esselunga"))
        val item = pending()

        assertThat(ledger.dismissAsDuplicate(item, typed, movement())).isEqualTo(DuplicateAnswerResult.Dismissed)

        assertThat(inbox.get(item)?.status).isEqualTo(InboxStatus.DISMISSED)
        assertThat(inbox.get(item)?.transactionId).isEqualTo(typed)
        assertThat(transactions.observe().first().map { it.id }).containsExactly(typed)
    }

    @Test
    fun `already recorded books instead when the compared movement was deleted`() = runTest {
        val typed = transactions.upsert(movement(merchant = "Esselunga"))
        val item = pending()
        transactions.delete(typed)

        val result = ledger.dismissAsDuplicate(item, typed, movement())

        val booked = (result as DuplicateAnswerResult.BookedInstead).transactionId
        assertThat(inbox.get(item)?.status).isEqualTo(InboxStatus.ACCEPTED)
        assertThat(inbox.get(item)?.transactionId).isEqualTo(booked)
    }

    @Test
    fun `already recorded books instead when another capture took the movement`() = runTest {
        val typed = transactions.upsert(movement(merchant = "Esselunga"))
        val first = pending()
        val second = pending()
        assertThat(ledger.dismissAsDuplicate(first, typed, movement())).isEqualTo(DuplicateAnswerResult.Dismissed)

        val result = ledger.dismissAsDuplicate(second, typed, movement())

        assertThat(result).isInstanceOf(DuplicateAnswerResult.BookedInstead::class.java)
        assertThat(inbox.get(first)?.transactionId).isEqualTo(typed)
    }

    @Test
    fun `already recorded on a handled item writes nothing`() = runTest {
        val typed = transactions.upsert(movement(merchant = "Esselunga"))
        val item = pending()
        val booked = (ledger.accept(item, movement()) as InboxAcceptResult.Booked).transactionId

        assertThat(ledger.dismissAsDuplicate(item, typed, movement())).isEqualTo(DuplicateAnswerResult.AlreadyHandled)
        assertThat(inbox.get(item)?.status).isEqualTo(InboxStatus.ACCEPTED)
        assertThat(inbox.get(item)?.transactionId).isEqualTo(booked)
    }

    @Test
    fun `undo of an accept deletes the movement and puts the item back, untied`() = runTest {
        val item = pending()
        val booked = (ledger.accept(item, movement()) as InboxAcceptResult.Booked).transactionId

        ledger.undoAccept(item, booked)

        assertThat(transactions.get(booked)).isNull()
        assertThat(inbox.get(item)?.status).isEqualTo(InboxStatus.PENDING)
        assertThat(inbox.get(item)?.transactionId).isNull()
        assertThat(inbox.linkedTransactionIds()).isEmpty()
    }

    @Test
    fun `deleting a linked movement unties it and the delete's undo ties it again`() = runTest {
        val item = pending()
        val booked = (ledger.accept(item, movement()) as InboxAcceptResult.Booked).transactionId

        val deleted = checkNotNull(transactions.deleteForUndo(booked))
        assertThat(inbox.get(item)?.transactionId).isNull()
        assertThat(inbox.get(item)?.status).isEqualTo(InboxStatus.ACCEPTED)
        assertThat(inbox.linkedTransactionIds()).isEmpty()

        transactions.restore(deleted)
        assertThat(transactions.get(booked)).isNotNull()
        assertThat(inbox.get(item)?.transactionId).isEqualTo(booked)
    }

    @Test
    fun `a plain delete leaves no dangling link`() = runTest {
        val typed = transactions.upsert(movement(merchant = "Esselunga"))
        val item = pending()
        ledger.dismissAsDuplicate(item, typed, movement())

        transactions.delete(typed)

        assertThat(inbox.get(item)?.transactionId).isNull()
        assertThat(inbox.get(item)?.status).isEqualTo(InboxStatus.DISMISSED)
    }
}
