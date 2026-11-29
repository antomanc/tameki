package dev.antomanc.tameki.feature.subscriptions

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Worth
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class SubscriptionsReviewViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val today = LocalDate.of(2026, 11, 18)
    private val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)

    private fun viewModel(
        repository: FakeRecurringRepository,
        reminders: FakeReminderScheduler = FakeReminderScheduler(),
        autoLogger: FakeAutoLogger = FakeAutoLogger(repository),
        savedState: SavedStateHandle = SavedStateHandle(),
    ) =
        SubscriptionsReviewViewModel(
            recurrings = repository,
            reminders = reminders,
            autoLogger = autoLogger,
            settings = FakeSettingsRepository(),
            exchangeRates = dev.antomanc.tameki.core.data.exchange.FakeExchangeRates(),
            clock = clock,
            savedState = savedState,
        )

    @Test
    fun `the queue is active subscriptions, the most expensive first`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(
                recurring(1, "Netflix", 1399, today.plusDays(1)),
                recurring(2, "Palestra", 3900, today.plusDays(4)),
                recurring(3, "Affitto", 65000, today.plusDays(2), type = RecurringType.BILL),
                recurring(4, "Vecchio", 999, today.plusDays(5), status = RecurringStatus.CANCELLED),
            ),
        )
        val vm = viewModel(repository)
        vm.start()

        vm.uiState.test {
            val state = awaitUntil { !it.loading }
            assertThat(state.items.map { it.name }).containsExactly("Palestra", "Netflix").inOrder()
            assertThat(state.current?.name).isEqualTo("Palestra")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `cancelling an auto-log subscription logs the charge already due first`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Palestra", 3900, LocalDate.of(2026, 11, 15), autoLog = true, accountId = 1, anchorDay = 15)),
        )
        val autoLogger = FakeAutoLogger(repository)
        val vm = viewModel(repository, autoLogger = autoLogger)
        vm.start()

        vm.uiState.test {
            awaitUntil { !it.loading && it.current != null }
            vm.choose(ReviewDecision.CANCEL)
            awaitUntil { it.cancelSheet != null }
            vm.confirmCancel()
            awaitUntil { it.cancelled == 1 }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(autoLogger.logged).containsExactly(1L to LocalDate.of(2026, 11, 15))
        val stored = repository.items.value.single()
        assertThat(stored.status).isEqualTo(RecurringStatus.CANCELLED)
        assertThat(stored.nextDate).isEqualTo(LocalDate.of(2026, 12, 15))
    }

    @Test
    fun `the queue holds only subscriptions whose rating is missing or stale`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(
                recurring(
                    1,
                    "Netflix",
                    1399,
                    today.plusDays(1),
                    worth = Worth.LOVE,
                    worthRatedOn = today.minusDays(120),
                ),
                recurring(
                    2,
                    "Palestra",
                    3900,
                    today.plusDays(4),
                    worth = Worth.LOVE,
                    worthRatedOn = today.minusDays(30),
                ),
                recurring(3, "Spotify", 1099, today.plusDays(3)),
            ),
        )
        val vm = viewModel(repository)
        vm.start()

        vm.uiState.test {
            val state = awaitUntil { !it.loading }
            assertThat(state.items.map { it.name }).containsExactly("Netflix", "Spotify").inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `keep and rarely use store a rating, cancel stops the subscription`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(
                recurring(1, "Netflix", 1399, today.plusDays(1)),
                recurring(2, "Palestra", 3900, today.plusDays(4)),
            ),
        )
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)
        vm.start()

        vm.uiState.test {
            awaitUntil { !it.loading && it.current != null }
            vm.choose(ReviewDecision.CANCEL)
            awaitUntil { it.cancelSheet != null }
            vm.confirmCancel()
            advanceUntilIdle()
            val afterCancel = awaitUntil { it.cancelled == 1 }
            assertThat(afterCancel.current?.name).isEqualTo("Netflix")

            vm.choose(ReviewDecision.KEEP)
            advanceUntilIdle()
            val finished = awaitUntil { it.finished }
            assertThat(finished.kept).isEqualTo(1)
            assertThat(finished.yearlySaving.minor).isEqualTo(46800)
            cancelAndIgnoreRemainingEvents()
        }
        val byName = repository.items.value.associateBy { it.name }
        assertThat(byName.getValue("Palestra").status).isEqualTo(RecurringStatus.CANCELLED)
        assertThat(byName.getValue("Palestra").worth).isEqualTo(Worth.UNUSED)
        assertThat(byName.getValue("Palestra").worthRatedOn).isEqualTo(today)
        assertThat(byName.getValue("Netflix").worth).isEqualTo(Worth.LOVE)
        assertThat(byName.getValue("Netflix").worthRatedOn).isEqualTo(today)
        assertThat(reminders.cancelled).contains(2L)
    }

    @Test
    fun `a cancel can be undone and the item returns to the queue`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Netflix", 1399, today.plusDays(1), worth = Worth.LOVE, worthRatedOn = today.minusDays(120))),
        )
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)
        vm.start()

        vm.uiState.test {
            awaitUntil { !it.loading && it.current != null }
            vm.choose(ReviewDecision.CANCEL)
            awaitUntil { it.cancelSheet != null }
            vm.confirmCancel()
            advanceUntilIdle()
            val cancelled = awaitUntil { it.cancelled == 1 && it.undoToken != null }
            assertThat(cancelled.current).isNull()

            vm.undoCancel(checkNotNull(cancelled.undoToken))
            advanceUntilIdle()
            val restored = awaitUntil { it.cancelled == 0 && it.current?.name == "Netflix" }
            assertThat(restored.finished).isFalse()
            cancelAndIgnoreRemainingEvents()
        }

        val stored = repository.items.value.single()
        assertThat(stored.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(stored.worth).isEqualTo(Worth.LOVE)
        assertThat(stored.worthRatedOn).isEqualTo(today.minusDays(120))
        assertThat(reminders.scheduled).contains(1L to today.plusDays(1))
    }

    @Test
    fun `rarely used keeps the subscription running with a quieter rating`() = runTest {
        val repository = FakeRecurringRepository(listOf(recurring(1, "Netflix", 1399, today.plusDays(1))))
        val vm = viewModel(repository)
        vm.start()

        vm.uiState.test {
            awaitUntil { !it.loading && it.current != null }
            vm.choose(ReviewDecision.RARELY)
            advanceUntilIdle()
            val finished = awaitUntil { it.finished }
            assertThat(finished.rarely).isEqualTo(1)
            assertThat(finished.cancelled).isEqualTo(0)
            assertThat(finished.yearlySaving.isZero).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(stored.worth).isEqualTo(Worth.RARELY)
        assertThat(stored.worthRatedOn).isEqualTo(today)
    }

    @Test
    fun `a review item carries the provider cancel page`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(
                recurring(
                    1,
                    "Netflix",
                    1399,
                    today.plusDays(1),
                    cancelUrl = "https://netflix.example/cancel",
                ),
            ),
        )
        val vm = viewModel(repository)
        vm.start()

        vm.uiState.test {
            val state = awaitUntil { !it.loading }
            assertThat(state.current?.cancelUrl).isEqualTo("https://netflix.example/cancel")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an empty queue finishes immediately without inventing a saving`() = runTest {
        val vm = viewModel(FakeRecurringRepository())
        vm.start()

        vm.uiState.test {
            val state = awaitUntil { !it.loading }
            assertThat(state.items).isEmpty()
            assertThat(state.finished).isFalse()
            assertThat(state.yearlySaving.isZero).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `cancel asks first, and not yet leaves the plan and the item where they were`() = runTest {
        val repository = FakeRecurringRepository(listOf(recurring(1, "Netflix", 1399, today.plusDays(1))))
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)
        vm.start()

        vm.uiState.test {
            awaitUntil { !it.loading && it.current != null }
            vm.choose(ReviewDecision.CANCEL)
            val asking = awaitUntil { it.cancelSheet != null }
            assertThat(asking.cancelled).isEqualTo(0)
            // The buttons under the sheet answer nothing while it asks.
            vm.choose(ReviewDecision.KEEP)
            vm.dismissCancel()
            val back = awaitUntil { it.cancelSheet == null }
            assertThat(back.current?.name).isEqualTo("Netflix")
            assertThat(back.answered).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(stored.worth).isNull()
        assertThat(reminders.cancelled).isEmpty()
    }

    @Test
    fun `confirming with a final charge keeps that charge on the calendar`() = runTest {
        val repository = FakeRecurringRepository(listOf(recurring(1, "Netflix", 1399, today.plusDays(1))))
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)
        vm.start()
        val finalDay = LocalDate.of(2026, 12, 15)

        vm.uiState.test {
            awaitUntil { !it.loading && it.current != null }
            vm.choose(ReviewDecision.CANCEL)
            awaitUntil { it.cancelSheet != null }
            vm.setFinalChargeDue(true)
            vm.setFinalChargeOn(finalDay)
            vm.confirmCancel()
            advanceUntilIdle()
            val finished = awaitUntil { it.finished && it.undoToken != null }
            assertThat(finished.cancelled).isEqualTo(1)
            assertThat(finished.yearlySaving.minor).isEqualTo(16788)
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(stored.endsOn).isEqualTo(finalDay)
        assertThat(stored.nextDate).isEqualTo(finalDay)
        assertThat(stored.amount.minor).isEqualTo(1399)
        assertThat(stored.worth).isEqualTo(Worth.UNUSED)
        assertThat(reminders.scheduled.last()).isEqualTo(1L to finalDay)
    }

    @Test
    fun `the open sheet comes back after the process was killed`() = runTest {
        val repository = FakeRecurringRepository(listOf(recurring(1, "Netflix", 1399, today.plusDays(1))))
        val savedState = SavedStateHandle()
        val first = viewModel(repository, savedState = savedState)
        first.start()
        val finalDay = LocalDate.of(2026, 12, 15)
        first.uiState.test {
            awaitUntil { !it.loading && it.current != null }
            first.choose(ReviewDecision.CANCEL)
            awaitUntil { it.cancelSheet != null }
            first.setFinalChargeDue(true)
            first.setFinalChargeOn(finalDay)
            awaitUntil { it.cancelSheet?.finalChargeOn == finalDay }
            cancelAndIgnoreRemainingEvents()
        }

        val restored = viewModel(
            repository,
            savedState = SavedStateHandle(savedState.keys().associateWith { savedState.get<Any>(it) }),
        )
        restored.start()
        restored.uiState.test {
            val sheet = checkNotNull(awaitUntil { !it.loading && it.cancelSheet != null }.cancelSheet)
            assertThat(sheet.name).isEqualTo("Netflix")
            assertThat(sheet.finalChargeDue).isTrue()
            assertThat(sheet.finalChargeOn).isEqualTo(finalDay)
            restored.confirmCancel()
            awaitUntil { it.finished }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(repository.items.value.single().endsOn).isEqualTo(finalDay)
    }

    private suspend fun app.cash.turbine.ReceiveTurbine<SubscriptionsReviewUiState>.awaitUntil(
        predicate: (SubscriptionsReviewUiState) -> Boolean,
    ): SubscriptionsReviewUiState {
        while (true) {
            val state = awaitItem()
            if (predicate(state)) return state
        }
    }
}
