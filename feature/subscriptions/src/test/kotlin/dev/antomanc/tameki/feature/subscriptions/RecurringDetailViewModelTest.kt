package dev.antomanc.tameki.feature.subscriptions

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.Worth
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class RecurringDetailViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val today = LocalDate.of(2026, 11, 18)
    private val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)

    private fun viewModel(
        repository: FakeRecurringRepository,
        reminders: FakeReminderScheduler = FakeReminderScheduler(),
        autoLogger: FakeAutoLogger = FakeAutoLogger(repository),
        savedState: SavedStateHandle = SavedStateHandle(),
    ) =
        RecurringDetailViewModel(
            recurrings = repository,
            accounts = FakeAccountRepository(),
            categories = FakeCategoryRepository(),
            reminders = reminders,
            autoLogger = autoLogger,
            clock = clock,
            savedState = savedState,
        )

    @Test
    fun `a family plan shows the whole price and the user's share separately`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Famiglia", 1999, today.plusDays(1), sharedWith = 2)),
        )
        val vm = viewModel(repository)
        vm.prepare(1)

        vm.uiState.test {
            val state = skipUntilFound()
            assertThat(state.monthly.minor).isEqualTo(1999)
            assertThat(state.yourMonthly.minor).isEqualTo(1000)
            assertThat(state.yearly.minor).isEqualTo(23988)
            assertThat(state.yourYearly.minor).isEqualTo(12000)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the next three charges follow the cycle`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(
                recurring(
                    1,
                    "Netflix",
                    1399,
                    today.plusDays(1),
                    startDate = today.plusDays(1).minusMonths(12),
                ),
            ),
        )
        val vm = viewModel(repository)
        vm.prepare(1)

        vm.uiState.test {
            val state = skipUntilFound()
            assertThat(state.nextDates).hasSize(3)
            assertThat(state.nextDates[0]).isEqualTo(today.plusDays(1))
            assertThat(state.nextDates[1]).isEqualTo(today.plusMonths(1).plusDays(1))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `confirming the cancellation marks the subscription and drops its reminders`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Netflix", 1399, today.plusDays(1))),
        )
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.startCancel()
            skipUntil { it.cancelSheet != null }
            vm.confirmCancel()
            val cancelled = skipUntil { it.status == RecurringStatus.CANCELLED }
            assertThat(cancelled.isCancelled).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(reminders.cancelled).contains(1L)
        assertThat(reminders.cancelledTrials).contains(1L)
        assertThat(repository.items.value.single().status).isEqualTo(RecurringStatus.CANCELLED)
    }

    @Test
    fun `cancel from the detail offers undo that restores status and reminders`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Netflix", 1399, today.plusDays(1))),
        )
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.startCancel()
            skipUntil { it.cancelSheet != null }
            vm.confirmCancel()
            val cancelled = skipUntil { it.status == RecurringStatus.CANCELLED && it.undoToken != null }
            val token = checkNotNull(cancelled.undoToken)

            vm.undoCancel(token)
            val restored = skipUntil { it.status == RecurringStatus.ACTIVE }
            assertThat(restored.isCancelled).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(repository.items.value.single().status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(reminders.scheduled).contains(1L to today.plusDays(1))
    }

    @Test
    fun `deleting removes the subscription and its reminders`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Netflix", 1399, today.plusDays(1))),
        )
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.delete()
            val deleted = skipUntil { it.deleted }
            assertThat(deleted.found).isFalse()
            assertThat(deleted.deleted).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(repository.items.value).isEmpty()
        assertThat(reminders.cancelled).contains(1L)
        assertThat(reminders.cancelledTrials).contains(1L)
    }

    @Test
    fun `delete hands out the removed row so Undo can restore it`() = runTest {
        val original = recurring(1, "Netflix", 1399, today.plusDays(1))
        val repository = FakeRecurringRepository(listOf(original))
        val vm = viewModel(repository)
        vm.prepare(1)
        var snapshot: dev.antomanc.tameki.core.model.entity.Recurring? = null

        vm.uiState.test {
            skipUntilFound()
            vm.delete { snapshot = it }
            skipUntil { it.deleted }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(snapshot).isEqualTo(original)
    }

    @Test
    fun `pausing keeps the amount and can be resumed`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Netflix", 1399, today.plusDays(1))),
        )
        val vm = viewModel(repository)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.pause()
            val paused = skipUntil { it.status == RecurringStatus.PAUSED }
            assertThat(paused.isPaused).isTrue()
            vm.resume()
            val resumed = skipUntil { it.status == RecurringStatus.ACTIVE }
            assertThat(resumed.isPaused).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `pausing an auto-log plan logs the charge already due, and resuming skips the paused months`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Palestra", 3900, LocalDate.of(2026, 11, 15), autoLog = true, accountId = 1, anchorDay = 15)),
        )
        val autoLogger = FakeAutoLogger(repository)
        val vm = viewModel(repository, autoLogger = autoLogger)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.pause()
            skipUntil { it.status == RecurringStatus.PAUSED }
            cancelAndIgnoreRemainingEvents()
        }
        // 15 Nov was due before the pause: it is logged, not lost on resume.
        assertThat(autoLogger.logged).containsExactly(1L to LocalDate.of(2026, 11, 15))
        val paused = repository.items.value.single()
        assertThat(paused.status).isEqualTo(RecurringStatus.PAUSED)
        assertThat(paused.nextDate).isEqualTo(LocalDate.of(2026, 12, 15))

        // Months later the plan comes back renewing from that day; the paused months are not charged.
        val later = LocalDate.of(2027, 3, 2)
        val laterClock = Clock.fixed(later.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)
        val resumedVm = RecurringDetailViewModel(
            recurrings = repository,
            accounts = FakeAccountRepository(),
            categories = FakeCategoryRepository(),
            reminders = FakeReminderScheduler(),
            autoLogger = autoLogger,
            clock = laterClock,
            savedState = SavedStateHandle(),
        )
        resumedVm.prepare(1)
        resumedVm.uiState.test {
            skipUntilFound()
            resumedVm.resume()
            skipUntil { it.status == RecurringStatus.ACTIVE }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(repository.items.value.single().nextDate).isEqualTo(LocalDate.of(2027, 3, 15))
        assertThat(autoLogger.logged).hasSize(1)
    }

    @Test
    fun `cancelling an auto-log plan logs the charge already due first`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Palestra", 3900, LocalDate.of(2026, 11, 15), autoLog = true, accountId = 1, anchorDay = 15)),
        )
        val autoLogger = FakeAutoLogger(repository)
        val vm = viewModel(repository, autoLogger = autoLogger)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.startCancel()
            skipUntil { it.cancelSheet != null }
            vm.confirmCancel()
            skipUntil { it.status == RecurringStatus.CANCELLED }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(autoLogger.logged).containsExactly(1L to LocalDate.of(2026, 11, 15))
        assertThat(repository.items.value.single().nextDate).isEqualTo(LocalDate.of(2026, 12, 15))
    }

    @Test
    fun `pausing a plan with nothing due does not run the catch-up`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Palestra", 3900, today.plusDays(3), autoLog = true, accountId = 1)),
        )
        val autoLogger = FakeAutoLogger(repository)
        val vm = viewModel(repository, autoLogger = autoLogger)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.pause()
            skipUntil { it.status == RecurringStatus.PAUSED }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(autoLogger.calls).isEqualTo(0)
    }

    @Test
    fun `rating a subscription is stored as a worth value`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Netflix", 1399, today.plusDays(1))),
        )
        val vm = viewModel(repository)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.rate(Worth.RARELY)
            val rated = skipUntil { it.worth == Worth.RARELY }
            assertThat(rated.worth).isEqualTo(Worth.RARELY)
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.worth).isEqualTo(Worth.RARELY)
        assertThat(stored.worthRatedOn).isEqualTo(today)
    }

    @Test
    fun `rating again moves the date to today`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(
                recurring(
                    1,
                    "Netflix",
                    1399,
                    today.plusDays(1),
                    worth = Worth.OK,
                    worthRatedOn = today.minusDays(120),
                ),
            ),
        )
        val vm = viewModel(repository)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.rate(Worth.LOVE)
            skipUntil { it.worth == Worth.LOVE }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(repository.items.value.single().worthRatedOn).isEqualTo(today)
    }

    @Test
    fun `opening the cancel step changes nothing until the user confirms`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Netflix", 1399, today.plusDays(1), cancelUrl = "https://netflix.example/cancel")),
        )
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            // The route opens the provider's page here; the plan must not notice.
            vm.startCancel()
            val asking = skipUntil { it.cancelSheet != null }
            val sheet = checkNotNull(asking.cancelSheet)
            assertThat(sheet.finalChargeDue).isFalse()
            assertThat(sheet.finalChargeOn).isEqualTo(today.plusDays(1))
            assertThat(sheet.finalChargeAmount?.minor).isEqualTo(1399)
            assertThat(asking.status).isEqualTo(RecurringStatus.ACTIVE)
            assertThat(asking.nextDates).isNotEmpty()

            vm.dismissCancel()
            val closed = skipUntil { it.cancelSheet == null }
            assertThat(closed.status).isEqualTo(RecurringStatus.ACTIVE)
            assertThat(closed.undoToken).isNull()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(repository.items.value.single().status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(reminders.cancelled).isEmpty()
        assertThat(reminders.cancelledTrials).isEmpty()
    }

    @Test
    fun `a final charge below its refunds explains the minimum and blocks confirmation`() = runTest {
        val repository = FakeRecurringRepository(listOf(recurring(1, "Netflix", 10000, today)))
        val currency = CurrencyCode("EUR")
        val refunds = Money(8000, currency)
        val logger = FakeAutoLogger(repository).apply { this.refunds[1L to today] = refunds }
        val vm = viewModel(repository, autoLogger = logger)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.startCancel()
            skipUntil { it.cancelSheet != null }
            vm.setFinalChargeDue(true)
            vm.setFinalChargeAmount(Money(7999, currency))
            val invalid = skipUntil { it.cancelSheet?.refundedMinimum == refunds }
            assertThat(invalid.cancelSheet?.canConfirm).isFalse()
            vm.confirmCancel()
            vm.setFinalChargeAmount(refunds)
            val valid = skipUntil { it.cancelSheet?.finalChargeAmount == refunds }
            assertThat(valid.cancelSheet?.canConfirm).isTrue()
            assertThat(valid.cancelSheet?.refundedMinimum).isNull()
            assertThat(repository.upserts).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `confirming with a final charge keeps only that charge, with its reminder`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Netflix", 1399, today.plusDays(1), anchorDay = 19)),
        )
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)
        vm.prepare(1)
        val finalDay = LocalDate.of(2026, 12, 15)

        vm.uiState.test {
            skipUntilFound()
            vm.startCancel()
            skipUntil { it.cancelSheet != null }
            vm.setFinalChargeDue(true)
            vm.setFinalChargeOn(finalDay)
            vm.setFinalChargeAmount(dev.antomanc.tameki.core.model.Money(1599, dev.antomanc.tameki.core.model.CurrencyCode("EUR")))
            vm.confirmCancel()
            val ending = skipUntil { it.isEnding && it.undoToken != null }
            assertThat(ending.cancelSheet).isNull()
            assertThat(ending.nextDates).containsExactly(finalDay)
            assertThat(ending.endsOn).isEqualTo(finalDay)
            assertThat(ending.canCancel).isFalse()
            assertThat(ending.undoToken).isNotNull()
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(stored.nextDate).isEqualTo(finalDay)
        assertThat(stored.endsOn).isEqualTo(finalDay)
        // The final charge keeps its own amount; the plan's price stays 13.99.
        assertThat(stored.amount.minor).isEqualTo(1399)
        assertThat(stored.finalAmount?.minor).isEqualTo(1599)
        assertThat(stored.anchorDay).isEqualTo(19)
        assertThat(reminders.scheduled.last()).isEqualTo(1L to finalDay)
    }

    @Test
    fun `a final charge in the past cannot be confirmed`() = runTest {
        val repository = FakeRecurringRepository(listOf(recurring(1, "Netflix", 1399, today.plusDays(1))))
        val vm = viewModel(repository)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.startCancel()
            skipUntil { it.cancelSheet != null }
            vm.setFinalChargeDue(true)
            vm.setFinalChargeOn(today.minusDays(1))
            val invalid = skipUntil { it.cancelSheet?.finalChargeOn == today.minusDays(1) }
            assertThat(invalid.cancelSheet?.canConfirm).isFalse()
            vm.confirmCancel()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(repository.items.value.single().status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(repository.items.value.single().endsOn).isNull()
    }

    private suspend fun app.cash.turbine.ReceiveTurbine<RecurringDetailUiState>.skipUntilFound(): RecurringDetailUiState =
        skipUntil { it.found }

    private suspend fun app.cash.turbine.ReceiveTurbine<RecurringDetailUiState>.skipUntil(
        predicate: (RecurringDetailUiState) -> Boolean,
    ): RecurringDetailUiState {
        while (true) {
            val state = awaitItem()
            if (predicate(state)) return state
        }
    }

    @Test
    fun `preparing the same plan again keeps a pending Undo`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Netflix", 1399, today.plusDays(1))),
        )
        val vm = viewModel(repository)
        vm.prepare(1)

        vm.uiState.test {
            skipUntilFound()
            vm.startCancel()
            skipUntil { it.cancelSheet != null }
            vm.confirmCancel()
            val cancelled = skipUntil { it.undoToken != null }
            // A rotation or a return from Edit calls prepare again with the same id.
            vm.prepare(1)
            vm.undoCancel(checkNotNull(cancelled.undoToken))
            skipUntil { it.status == RecurringStatus.ACTIVE }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the open sheet and its answers survive the process being killed`() = runTest {
        val repository = FakeRecurringRepository(listOf(recurring(1, "Netflix", 1399, today.plusDays(1))))
        val savedState = SavedStateHandle()
        val first = viewModel(repository, savedState = savedState)
        first.prepare(1)
        val finalDay = LocalDate.of(2026, 12, 15)
        first.uiState.test {
            skipUntilFound()
            first.startCancel()
            skipUntil { it.cancelSheet != null }
            first.setFinalChargeDue(true)
            first.setFinalChargeOn(finalDay)
            first.setFinalChargeAmount(Money(1599, CurrencyCode("EUR")))
            skipUntil { it.cancelSheet?.finalChargeAmount?.minor == 1599L }
            cancelAndIgnoreRemainingEvents()
        }

        // Android killed the process while the provider's page was open: only the saved state is left.
        val restored = viewModel(repository, savedState = SavedStateHandle(savedState.keys().associateWith { savedState.get<Any>(it) }))
        restored.prepare(1)
        restored.uiState.test {
            val sheet = checkNotNull(skipUntil { it.found && it.cancelSheet != null }.cancelSheet)
            assertThat(sheet.finalChargeDue).isTrue()
            assertThat(sheet.finalChargeOn).isEqualTo(finalDay)
            assertThat(sheet.finalChargeAmount).isEqualTo(Money(1599, CurrencyCode("EUR")))
            restored.confirmCancel()
            skipUntil { it.isEnding }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(repository.items.value.single().endsOn).isEqualTo(finalDay)
    }

    @Test
    fun `a closed sheet is not restored`() = runTest {
        val repository = FakeRecurringRepository(listOf(recurring(1, "Netflix", 1399, today.plusDays(1))))
        val savedState = SavedStateHandle()
        val first = viewModel(repository, savedState = savedState)
        first.prepare(1)
        first.uiState.test {
            skipUntilFound()
            first.startCancel()
            skipUntil { it.cancelSheet != null }
            first.dismissCancel()
            skipUntil { it.cancelSheet == null }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(savedState.keys()).isEmpty()
    }

    @Test
    fun `a final charge due today on an auto-log plan is not logged before the confirmation`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(
                recurring(1, "Palestra", 3900, LocalDate.of(2026, 10, 18), autoLog = true, accountId = 1, anchorDay = 18),
            ),
        )
        val autoLogger = FakeAutoLogger(repository)
        val vm = viewModel(repository, autoLogger = autoLogger)
        vm.prepare(1)
        vm.uiState.test {
            skipUntilFound()
            vm.startCancel()
            skipUntil { it.cancelSheet != null }
            vm.setFinalChargeDue(true)
            vm.setFinalChargeOn(today)
            vm.setFinalChargeAmount(Money(4500, CurrencyCode("EUR")))
            vm.confirmCancel()
            skipUntil { it.undoToken != null }
            cancelAndIgnoreRemainingEvents()
        }
        // October's owed charge is logged; today's is left to auto-log, at the confirmed amount.
        assertThat(autoLogger.logged).containsExactly(1L to LocalDate.of(2026, 10, 18))
        val stored = repository.items.value.single()
        assertThat(stored.nextDate).isEqualTo(today)
        assertThat(stored.endsOn).isEqualTo(today)
        assertThat(stored.finalAmount?.minor).isEqualTo(4500)
        assertThat(stored.amount.minor).isEqualTo(3900)
    }

    @Test
    fun `a final charge auto-log already logged today is corrected and the plan closes`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(recurring(1, "Palestra", 3900, today, autoLog = true, accountId = 1, anchorDay = 18)),
        )
        val autoLogger = FakeAutoLogger(repository)
        // The daily worker ran this morning.
        autoLogger.logDueCharges(today)
        val vm = viewModel(repository, autoLogger = autoLogger)
        vm.prepare(1)
        vm.uiState.test {
            skipUntilFound()
            vm.startCancel()
            skipUntil { it.cancelSheet != null }
            vm.setFinalChargeDue(true)
            vm.setFinalChargeOn(today)
            vm.setFinalChargeAmount(Money(4500, CurrencyCode("EUR")))
            vm.confirmCancel()
            skipUntil { it.isCancelled }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(autoLogger.finalCharges).containsExactly(1L to today, Money(4500, CurrencyCode("EUR")))
        val stored = repository.items.value.single()
        assertThat(stored.status).isEqualTo(RecurringStatus.CANCELLED)
        // Not rewound onto today: nothing projects a second charge.
        assertThat(stored.nextDate).isEqualTo(LocalDate.of(2026, 12, 18))
        assertThat(stored.endsOn).isNull()
    }
}
