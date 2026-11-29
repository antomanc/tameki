package dev.antomanc.tameki.feature.activity

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.capture.InboxAcceptResult
import dev.antomanc.tameki.core.model.capture.SequentialInboxLedger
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
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The review sheet books an inbox capture once, undoes it whole, and keeps its question. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickAddInboxTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val eur = CurrencyCode("EUR")
    private val today = LocalDate.of(2026, 11, 18)
    private val clock = Clock.fixed(today.atTime(18, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    private fun viewModel(
        transactions: FakeTransactionRepository,
        inbox: FakeInboxRepository,
        savedState: SavedStateHandle = SavedStateHandle(),
    ) = QuickAddViewModel(
        transactions = transactions,
        accounts = FakeAccountRepository(
            listOf(Account(1, "Cash", eur, AccountType.CASH), Account(2, "Card", eur, AccountType.CARD)),
        ),
        categories = FakeCategoryRepository(listOf(Category(1, "Groceries", CategoryKind.EXPENSE, "groceries", 0))),
        receipts = FakeReceiptRepository(),
        inbox = inbox,
        settings = FakeSettingsRepository(eur),
        receiptReader = FakeReceiptReader,
        clock = clock,
        appContext = ApplicationProvider.getApplicationContext<Application>(),
        io = kotlinx.coroutines.Dispatchers.Main,
        savedState = savedState,
    )

    /** No account hint and no time of its own: the inbox rules pick both. */
    private val capture = InboxItem(
        id = 9,
        draft = TransactionDraft(amount = Money(1_250, eur), merchant = "ESSELUNGA SPA"),
        origin = TransactionSource.NOTIFICATION,
        rawText = "Pagamento di 12,50 EUR presso ESSELUNGA SPA",
        receivedAt = Instant.parse("2026-11-18T09:15:00Z"),
    )

    private val typedByHand = Transaction(
        id = 4,
        kind = TransactionKind.EXPENSE,
        amount = Money(1_250, eur),
        accountId = 2,
        merchant = "Esselunga",
        occurredAt = today.atTime(8, 40),
    )

    @Test
    fun theNotificationWinsTheClaimBeforeTheSheetSaves() = runTest {
        val transactions = FakeTransactionRepository()
        val inbox = FakeInboxRepository(listOf(capture))
        val vm = viewModel(transactions, inbox)
        advanceUntilIdle()
        vm.openFromInbox(capture)
        advanceUntilIdle()

        // The notification's Add books the capture while the sheet is open on it.
        val fromNotification = SequentialInboxLedger(inbox, transactions).accept(
            capture.id,
            Transaction(kind = TransactionKind.EXPENSE, amount = Money(1_250, eur), accountId = 2, occurredAt = today.atTime(9, 15)),
        )
        val bookedId = (fromNotification as InboxAcceptResult.Booked).transactionId

        vm.save()
        advanceUntilIdle()

        assertThat(vm.uiState.value.notice).isInstanceOf(QuickAddNotice.AlreadyHandled::class.java)
        assertThat(vm.uiState.value.notice?.undoable).isFalse()
        assertThat(vm.uiState.value.visible).isFalse()
        assertThat(transactions.contains(bookedId + 1)).isFalse()
        assertThat(inbox.get(capture.id)?.transactionId).isEqualTo(bookedId)
        assertThat(inbox.get(capture.id)?.status).isEqualTo(InboxStatus.ACCEPTED)
    }

    @Test
    fun undoAfterAReviewedSaveReturnsTheCaptureToTheInbox() = runTest {
        val transactions = FakeTransactionRepository()
        val inbox = FakeInboxRepository(listOf(capture))
        val vm = viewModel(transactions, inbox)
        advanceUntilIdle()
        vm.openFromInbox(capture)
        advanceUntilIdle()
        vm.save()
        advanceUntilIdle()
        assertThat(inbox.get(capture.id)?.transactionId).isEqualTo(1L)

        vm.undo(checkNotNull(vm.uiState.value.notice).token)
        advanceUntilIdle()

        assertThat(transactions.contains(1L)).isFalse()
        assertThat(inbox.get(capture.id)?.status).isEqualTo(InboxStatus.PENDING)
        assertThat(inbox.get(capture.id)?.transactionId).isNull()
    }

    @Test
    fun aCaptureOpensOnTheSameAccountAndTimeAsTheOtherPaths() = runTest {
        val transactions = FakeTransactionRepository()
        val inbox = FakeInboxRepository(listOf(capture))
        val vm = viewModel(transactions, inbox)
        advanceUntilIdle()
        vm.openFromInbox(capture)
        advanceUntilIdle()
        // No hint: the card, as the notification's Add would choose, not the first account.
        assertThat(vm.uiState.value.accountId).isEqualTo(2L)

        vm.save()
        advanceUntilIdle()

        // The notification arrived at 09:15; the save happened at 18:00.
        assertThat(transactions.get(1)?.occurredAt).isEqualTo(today.atTime(9, 15))
    }

    @Test
    fun movingTheDayKeepsTheCapturedClockTime() = runTest {
        val transactions = FakeTransactionRepository()
        val vm = viewModel(transactions, FakeInboxRepository(listOf(capture)))
        advanceUntilIdle()
        vm.openFromInbox(capture)
        advanceUntilIdle()
        vm.setDate(today.minusDays(2))
        vm.save()
        advanceUntilIdle()

        assertThat(transactions.get(1)?.occurredAt).isEqualTo(today.minusDays(2).atTime(9, 15))
    }

    @Test
    fun anOpenQuestionSurvivesProcessDeath() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(4L to typedByHand))
        val inbox = FakeInboxRepository(listOf(capture))
        val saved = SavedStateHandle()
        val before = viewModel(transactions, inbox, saved)
        advanceUntilIdle()
        before.openFromInbox(capture)
        advanceUntilIdle()
        before.setNote("pranzo")
        before.save()
        advanceUntilIdle()
        assertThat(before.uiState.value.duplicate?.matchId).isEqualTo(4L)

        // The process dies; the saved state is all that is left of the open question.
        val restored = SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) })
        val after = viewModel(transactions, inbox, restored)
        advanceUntilIdle()

        val state = after.uiState.value
        assertThat(state.visible).isTrue()
        assertThat(state.mode).isEqualTo(QuickAddMode.FromInbox(capture.id))
        assertThat(state.note).isEqualTo("pranzo")
        assertThat(state.duplicate?.matchId).isEqualTo(4L)

        after.recordAnyway()
        advanceUntilIdle()
        val booked = checkNotNull(transactions.get(5))
        assertThat(booked.note).isEqualTo("pranzo")
        assertThat(booked.occurredAt).isEqualTo(today.atTime(9, 15))
        assertThat(inbox.get(capture.id)?.transactionId).isEqualTo(5L)
    }

    @Test
    fun aRestoredQuestionOnAHandledCaptureClosesAndSaysSo() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(4L to typedByHand))
        val inbox = FakeInboxRepository(listOf(capture))
        val saved = SavedStateHandle()
        val before = viewModel(transactions, inbox, saved)
        advanceUntilIdle()
        before.openFromInbox(capture)
        advanceUntilIdle()
        before.save()
        advanceUntilIdle()
        inbox.setStatus(capture.id, InboxStatus.DISMISSED)

        val after = viewModel(transactions, inbox, SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
        advanceUntilIdle()

        assertThat(after.uiState.value.visible).isFalse()
        assertThat(after.uiState.value.duplicate).isNull()
        assertThat(after.uiState.value.notice).isInstanceOf(QuickAddNotice.AlreadyHandled::class.java)
    }

    @Test
    fun alreadyRecordedBooksInsteadWhenTheComparedMovementIsGone() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(4L to typedByHand))
        val inbox = FakeInboxRepository(listOf(capture))
        val vm = viewModel(transactions, inbox)
        advanceUntilIdle()
        vm.openFromInbox(capture)
        advanceUntilIdle()
        vm.save()
        advanceUntilIdle()
        // Deleted from the journal while the question was open.
        transactions.delete(4)

        vm.alreadyRecorded()
        advanceUntilIdle()

        val bookedId = checkNotNull(inbox.get(capture.id)?.transactionId)
        assertThat(transactions.get(bookedId)?.merchant).isEqualTo("ESSELUNGA SPA")
        assertThat(inbox.get(capture.id)?.status).isEqualTo(InboxStatus.ACCEPTED)
        // Booked, so it can be undone like any save.
        assertThat(vm.uiState.value.notice?.undoable).isTrue()
    }
}
