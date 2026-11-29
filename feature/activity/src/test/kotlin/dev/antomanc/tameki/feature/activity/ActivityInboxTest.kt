package dev.antomanc.tameki.feature.activity

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.exchange.FakeExchangeRates
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.capture.SequentialInboxLedger
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** One-tap confirm follows the shared inbox rules, books once, and keeps its question. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActivityInboxTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val eur = CurrencyCode("EUR")
    private val today = LocalDate.of(2026, 11, 18)
    private val clock = Clock.fixed(today.atTime(18, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    private fun viewModel(
        transactions: FakeTransactionRepository,
        inbox: FakeInboxRepository,
        savedState: SavedStateHandle = SavedStateHandle(),
    ) = ActivityViewModel(
        transactions = transactions,
        categories = FakeCategoryRepository(emptyList()),
        // The card is not first: without a hint the rule still picks it.
        accounts = FakeAccountRepository(
            listOf(Account(1, "Cash", eur, AccountType.CASH), Account(2, "Card", eur, AccountType.CARD)),
        ),
        inbox = inbox,
        settings = FakeSettingsRepository(eur),
        exchangeRates = FakeExchangeRates(),
        clock = clock,
        savedState = savedState,
    )

    private val capture = InboxItem(
        id = 5,
        draft = TransactionDraft(kind = TransactionKind.EXPENSE, amount = Money(1_250, eur), merchant = "BAR CENTRALE SRL"),
        origin = TransactionSource.NOTIFICATION,
        rawText = "Pagamento 12,50 EUR",
        receivedAt = Instant.parse("2026-11-18T09:15:00Z"),
    )

    private val typedByHand = Transaction(
        id = 1,
        kind = TransactionKind.EXPENSE,
        amount = Money(1_250, eur),
        accountId = 2,
        merchant = "Bar Centrale",
        occurredAt = today.atTime(8, 40),
    )

    @Test
    fun `a capture without hints books on the preferred account at its arrival time`() = runTest {
        val transactions = FakeTransactionRepository()
        val vm = viewModel(transactions, FakeInboxRepository(listOf(capture)))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        assertThat(vm.confirmInbox(capture)).isTrue()
        advanceUntilIdle()

        val booked = checkNotNull(transactions.get(1))
        assertThat(booked.accountId).isEqualTo(2L)
        assertThat(booked.occurredAt).isEqualTo(today.atTime(9, 15))
    }

    @Test
    fun `a confirm that loses the claim books nothing and says the payment was handled`() = runTest {
        val transactions = FakeTransactionRepository()
        val inbox = FakeInboxRepository(listOf(capture))
        val vm = viewModel(transactions, inbox)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()
        // The notification's Add got there first.
        SequentialInboxLedger(inbox, transactions).accept(capture.id, typedByHand.copy(id = 0))

        vm.confirmInbox(capture)
        advanceUntilIdle()

        assertThat(transactions.contains(2)).isFalse()
        assertThat(inbox.get(capture.id)?.transactionId).isEqualTo(1L)
        assertThat(vm.uiState.value.notice).isInstanceOf(ActivityNotice.AlreadyHandled::class.java)
    }

    @Test
    fun `an open question survives process death and is checked again`() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(1L to typedByHand))
        val inbox = FakeInboxRepository(listOf(capture))
        val saved = SavedStateHandle()
        val before = viewModel(transactions, inbox, saved)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { before.uiState.collect {} }
        advanceUntilIdle()
        before.confirmInbox(capture)
        advanceUntilIdle()
        assertThat(before.uiState.value.duplicate?.matchId).isEqualTo(1L)

        val after = viewModel(transactions, inbox, SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { after.uiState.collect {} }
        advanceUntilIdle()

        assertThat(after.uiState.value.duplicate?.matchId).isEqualTo(1L)
        after.alreadyRecorded()
        advanceUntilIdle()
        assertThat(inbox.get(capture.id)?.status).isEqualTo(InboxStatus.DISMISSED)
        assertThat(inbox.get(capture.id)?.transactionId).isEqualTo(1L)
    }

    @Test
    fun `the notification's compare opens the question for that capture`() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(1L to typedByHand))
        val vm = viewModel(transactions, FakeInboxRepository(listOf(capture)))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.openComparison(capture.id)
        advanceUntilIdle()

        val prompt = checkNotNull(vm.uiState.value.duplicate)
        assertThat(prompt.inboxItemId).isEqualTo(5L)
        assertThat(prompt.matchId).isEqualTo(1L)
    }

    @Test
    fun `already recorded books instead when the compared movement is gone`() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(1L to typedByHand))
        val inbox = FakeInboxRepository(listOf(capture))
        val vm = viewModel(transactions, inbox)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()
        vm.confirmInbox(capture)
        advanceUntilIdle()
        transactions.delete(1)

        vm.alreadyRecorded()
        advanceUntilIdle()

        val booked = checkNotNull(inbox.get(capture.id)?.transactionId)
        assertThat(transactions.get(booked)?.merchant).isEqualTo("BAR CENTRALE SRL")
        assertThat(inbox.get(capture.id)?.status).isEqualTo(InboxStatus.ACCEPTED)
        assertThat(vm.uiState.value.notice).isInstanceOf(ActivityNotice.InboxAccepted::class.java)
    }
}
