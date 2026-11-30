package dev.antomanc.tameki.feature.subscriptions

import dev.antomanc.tameki.core.ui.brand.Brand
import dev.antomanc.tameki.core.ui.brand.BrandCatalog
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.PricePoint
import dev.antomanc.tameki.core.model.recurring.RecurrenceCalculator
import dev.antomanc.tameki.core.model.recurring.nextRenewals
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class RecurringEditViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val today = LocalDate.of(2026, 11, 18)
    private val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)
    private val catalog = BrandCatalog(
        listOf(Brand("netflix", "Netflix", "#E50914", "streaming", cancelUrl = "https://netflix.example/cancel")),
    )

    private fun viewModel(
        repository: FakeRecurringRepository,
        reminders: FakeReminderScheduler = FakeReminderScheduler(),
        suggestions: FakeSuggestionRepository = FakeSuggestionRepository(),
        accounts: FakeAccountRepository = FakeAccountRepository(),
        categories: FakeCategoryRepository = FakeCategoryRepository(),
    ) =
        RecurringEditViewModel(
            recurrings = repository.also { it.suggestionAnswers = suggestions },
            accounts = accounts,
            categories = categories,
            settings = FakeSettingsRepository(),
            reminders = reminders,
            catalog = catalog,
            suggestions = suggestions,
            clock = clock,
        )

    @Test
    fun `a new recurring starts today and saves when name and amount are set`() = runTest {
        val repository = FakeRecurringRepository()
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)

        vm.prepare(null)
        vm.uiState.test {
            val loaded = awaitUntil { !it.loading }
            assertThat(loaded.isNew).isTrue()
            assertThat(loaded.startDate).isEqualTo(today)
            assertThat(loaded.nextDate).isEqualTo(today)

            vm.setName("Spotify")
            vm.setAmount(Money(1099, CurrencyCode("EUR")))
            val ready = awaitUntil { it.canSave }
            assertThat(ready.canSave).isTrue()

            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.name).isEqualTo("Spotify")
        assertThat(stored.amount.minor).isEqualTo(1099)
        // The first price is recorded, so the first later change already has a baseline.
        assertThat(stored.priceHistory.map { it.amount.minor }).containsExactly(1099L)
        assertThat(reminders.scheduled).hasSize(1)
    }

    @Test
    fun `changing the amount appends a price point dated today`() = runTest {
        val existing = recurring(
            id = 7,
            name = "Netflix",
            minor = 1399,
            nextDate = today.plusDays(3),
            priceHistory = listOf(PricePoint(Money(1099, CurrencyCode("EUR")), LocalDate.of(2024, 3, 1))),
        )
        val repository = FakeRecurringRepository(listOf(existing))
        val vm = viewModel(repository)

        vm.prepare(7)
        vm.uiState.test {
            awaitUntil { !it.loading && !it.isNew }
            vm.setAmount(Money(1499, CurrencyCode("EUR")))
            awaitUntil { it.amount?.minor == 1499L }
            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.priceHistory.map { it.amount.minor }).containsExactly(1099L, 1499L).inOrder()
        assertThat(stored.priceHistory.last().since).isEqualTo(today)
    }

    @Test
    fun `keeping the same amount does not add a price point`() = runTest {
        val existing = recurring(id = 7, name = "Netflix", minor = 1399, nextDate = today.plusDays(3))
        val repository = FakeRecurringRepository(listOf(existing))
        val vm = viewModel(repository)

        vm.prepare(7)
        vm.uiState.test {
            awaitUntil { !it.loading && !it.isNew }
            vm.setName("Netflix Premium")
            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(repository.items.value.single().priceHistory).isEmpty()
    }

    @Test
    fun `typing a known name suggests the brand and fills category and cancel link`() = runTest {
        val vm = viewModel(FakeRecurringRepository())
        vm.prepare(null)
        vm.uiState.test {
            awaitUntil { !it.loading }
            vm.setName("Netf")
            val suggested = awaitUntil { it.suggestions.isNotEmpty() }
            assertThat(suggested.suggestions.single().key).isEqualTo("netflix")

            vm.selectBrand(suggested.suggestions.single())
            val filled = awaitUntil { it.brandKey == "netflix" }
            assertThat(filled.name).isEqualTo("Netflix")
            assertThat(filled.cancelUrl).isEqualTo("https://netflix.example/cancel")
            assertThat(filled.suggestions).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a saved form can be reopened from the repository unchanged`() = runTest {
        val repository = FakeRecurringRepository(
            listOf(
                recurring(
                    id = 1,
                    name = "Palestra",
                    minor = 3900,
                    nextDate = today.plusDays(10),
                    cycle = Cycle(3, CycleUnit.MONTH),
                ),
            ),
        )
        val vm = viewModel(repository)
        vm.prepare(1)
        vm.uiState.test {
            val state = awaitUntil { !it.loading }
            assertThat(state.cycleEvery).isEqualTo(3)
            assertThat(state.cycleUnit).isEqualTo(CycleUnit.MONTH)
            cancelAndIgnoreRemainingEvents()
        }
        // The fake's get is also part of the contract used by the detail screen.
        assertThat(repository.get(1)?.name).isEqualTo("Palestra")
        assertThat(repository.observeAll().first().size).isEqualTo(1)
    }

    @Test
    fun `moving the next renewal re-anchors the calendar and reschedules the reminder`() = runTest {
        // Today is 18 Nov 2026; the plan renews on the 10th.
        val existing = recurring(
            id = 7,
            name = "Netflix",
            minor = 1399,
            startDate = LocalDate.of(2025, 1, 10),
            nextDate = LocalDate.of(2026, 12, 10),
        )
        val repository = FakeRecurringRepository(listOf(existing))
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)

        vm.prepare(7)
        vm.uiState.test {
            awaitUntil { !it.loading && !it.isNew }
            vm.setNextDate(LocalDate.of(2026, 12, 25))
            awaitUntil { it.nextDate == LocalDate.of(2026, 12, 25) }
            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.nextDate).isEqualTo(LocalDate.of(2026, 12, 25))
        assertThat(stored.anchorDay).isEqualTo(25)
        assertThat(stored.startDate).isEqualTo(LocalDate.of(2025, 1, 10))
        assertThat(RecurrenceCalculator.nextRenewals(stored, today, 3)).containsExactly(
            LocalDate.of(2026, 12, 25),
            LocalDate.of(2027, 1, 25),
            LocalDate.of(2027, 2, 25),
        ).inOrder()
        assertThat(reminders.scheduled).containsExactly(7L to LocalDate.of(2026, 12, 25))
    }

    @Test
    fun `the first charge and the next renewal never contradict each other`() = runTest {
        val existing = recurring(
            id = 7,
            name = "Netflix",
            minor = 1399,
            startDate = LocalDate.of(2025, 1, 10),
            nextDate = LocalDate.of(2026, 12, 10),
        )
        val vm = viewModel(FakeRecurringRepository(listOf(existing)))

        vm.prepare(7)
        vm.uiState.test {
            awaitUntil { !it.loading && !it.isNew }
            // A first charge after the next renewal pulls the renewal along.
            vm.setStartDate(LocalDate.of(2026, 12, 20))
            val later = awaitUntil { it.startDate == LocalDate.of(2026, 12, 20) }
            assertThat(later.nextDate).isEqualTo(LocalDate.of(2026, 12, 20))
            // A next renewal before the first charge moves the first charge back to it.
            vm.setNextDate(LocalDate.of(2026, 12, 5))
            val earlier = awaitUntil { it.nextDate == LocalDate.of(2026, 12, 5) }
            assertThat(earlier.startDate).isEqualTo(LocalDate.of(2026, 12, 5))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a renewal the worker has not advanced yet opens on the current one`() = runTest {
        val existing = recurring(
            id = 7,
            name = "Netflix",
            minor = 1399,
            startDate = LocalDate.of(2025, 1, 31),
            nextDate = LocalDate.of(2026, 10, 31),
        )
        val repository = FakeRecurringRepository(listOf(existing))
        val vm = viewModel(repository)

        vm.prepare(7)
        vm.uiState.test {
            val loaded = awaitUntil { !it.loading && !it.isNew }
            assertThat(loaded.nextDate).isEqualTo(LocalDate.of(2026, 11, 30))
            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        // Saving the clamped November date leaves the plan on the 31st.
        assertThat(repository.items.value.single().anchorDay).isEqualTo(31)
    }

    @Test
    fun `saving an auto-log plan the worker is behind on keeps the charges it still owes`() = runTest {
        val existing = recurring(
            id = 7,
            name = "Affitto",
            minor = 65_000,
            startDate = LocalDate.of(2025, 1, 31),
            nextDate = LocalDate.of(2026, 10, 31),
            autoLog = true,
            accountId = 1,
            anchorDay = 31,
        )
        val repository = FakeRecurringRepository(listOf(existing))
        val reminders = FakeReminderScheduler()
        val vm = viewModel(repository, reminders)

        vm.prepare(7)
        vm.uiState.test {
            val loaded = awaitUntil { !it.loading && !it.isNew }
            assertThat(loaded.nextDate).isEqualTo(LocalDate.of(2026, 11, 30))
            vm.setName("Affitto casa")
            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.name).isEqualTo("Affitto casa")
        // 31 Oct stays stored so the worker logs it; the reminder is still for the current renewal.
        assertThat(stored.nextDate).isEqualTo(LocalDate.of(2026, 10, 31))
        assertThat(stored.anchorDay).isEqualTo(31)
        assertThat(reminders.scheduled.last()).isEqualTo(7L to LocalDate.of(2026, 11, 30))
    }

    @Test
    fun `a worker advance while the form is open is not written back over`() = runTest {
        val existing = recurring(
            id = 7,
            name = "Palestra",
            minor = 3_900,
            startDate = LocalDate.of(2025, 1, 18),
            nextDate = today,
            autoLog = true,
            accountId = 1,
            anchorDay = 18,
        )
        val repository = FakeRecurringRepository(listOf(existing))
        val vm = viewModel(repository)

        vm.prepare(7)
        vm.uiState.test {
            awaitUntil { !it.loading && !it.isNew }
            // The worker logs today's charge and moves the plan on while the form is open.
            FakeAutoLogger(repository).logDueCharges(today)
            vm.setName("Palestra centro")
            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.name).isEqualTo("Palestra centro")
        assertThat(stored.nextDate).isEqualTo(LocalDate.of(2026, 12, 18))
    }

    @Test
    fun `a date the user picked wins over a worker advance`() = runTest {
        val existing = recurring(
            id = 7,
            name = "Palestra",
            minor = 3_900,
            startDate = LocalDate.of(2025, 1, 18),
            nextDate = today,
            autoLog = true,
            accountId = 1,
            anchorDay = 18,
        )
        val repository = FakeRecurringRepository(listOf(existing))
        val vm = viewModel(repository)

        vm.prepare(7)
        vm.uiState.test {
            awaitUntil { !it.loading && !it.isNew }
            FakeAutoLogger(repository).logDueCharges(today)
            vm.setNextDate(LocalDate.of(2026, 12, 5))
            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.nextDate).isEqualTo(LocalDate.of(2026, 12, 5))
        assertThat(stored.anchorDay).isEqualTo(5)
    }

    @Test
    fun `renaming a plan whose final charge was just logged does not bill it once more`() = runTest {
        val existing = recurring(
            id = 7,
            name = "Palestra",
            minor = 3_900,
            startDate = LocalDate.of(2025, 1, 18),
            nextDate = today,
            autoLog = true,
            accountId = 1,
            anchorDay = 18,
        ).copy(endsOn = today, finalAmount = dev.antomanc.tameki.core.model.Money(4_500, dev.antomanc.tameki.core.model.CurrencyCode("EUR")))
        val repository = FakeRecurringRepository(listOf(existing))
        val vm = viewModel(repository)

        vm.prepare(7)
        vm.uiState.test {
            awaitUntil { !it.loading && !it.isNew }
            // Auto-log takes the final charge and moves the date to the next cycle.
            FakeAutoLogger(repository).logDueCharges(today)
            vm.setName("Palestra centro")
            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.name).isEqualTo("Palestra centro")
        assertThat(stored.status).isEqualTo(RecurringStatus.CANCELLED)
        assertThat(stored.endsOn).isNull()
        assertThat(stored.amount.minor).isEqualTo(3_900)
    }

    @Test
    fun `renaming an ending plan keeps its final charge`() = runTest {
        val finalDay = LocalDate.of(2026, 12, 15)
        val existing = recurring(
            id = 7,
            name = "Netflix",
            minor = 1_399,
            startDate = LocalDate.of(2025, 1, 1),
            nextDate = finalDay,
            anchorDay = 1,
        ).copy(endsOn = finalDay, finalAmount = dev.antomanc.tameki.core.model.Money(1_599, dev.antomanc.tameki.core.model.CurrencyCode("EUR")))
        val repository = FakeRecurringRepository(listOf(existing))
        val vm = viewModel(repository)

        vm.prepare(7)
        vm.uiState.test {
            awaitUntil { !it.loading && !it.isNew }
            vm.setName("Netflix 4K")
            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.status).isEqualTo(RecurringStatus.ACTIVE)
        assertThat(stored.endsOn).isEqualTo(finalDay)
        assertThat(stored.nextDate).isEqualTo(finalDay)
        assertThat(stored.finalAmount?.minor).isEqualTo(1_599)
        assertThat(stored.amount.minor).isEqualTo(1_399)
    }

    @Test
    fun `a suggestion prefills a new monthly plan and nothing is saved before Save`() = runTest {
        val repository = FakeRecurringRepository()
        val candidate = gymCandidate(nextDate = LocalDate.of(2026, 12, 5))
        val suggestions = FakeSuggestionRepository(
            dev.antomanc.tameki.core.model.recurring.SuggestionScan(today, 3, listOf(candidate)),
        )
        val vm = viewModel(
            repository,
            suggestions = suggestions,
            accounts = FakeAccountRepository(
                listOf(dev.antomanc.tameki.core.model.entity.Account(1, "Carta", CurrencyCode("EUR"), dev.antomanc.tameki.core.model.entity.AccountType.CARD)),
            ),
            categories = FakeCategoryRepository(
                listOf(dev.antomanc.tameki.core.model.entity.Category(7, "Sport", dev.antomanc.tameki.core.model.entity.CategoryKind.EXPENSE, "sport", 0xFF2E7D4F)),
            ),
        )

        vm.prepare(null, fromSuggestion = candidate.key)
        vm.uiState.test {
            val form = awaitUntil { !it.loading }
            assertThat(form.isNew).isTrue()
            assertThat(form.name).isEqualTo("Palestra FitLab")
            assertThat(form.amount).isEqualTo(Money(3900, CurrencyCode("EUR")))
            assertThat(form.cycleEvery).isEqualTo(1)
            assertThat(form.cycleUnit).isEqualTo(CycleUnit.MONTH)
            assertThat(form.nextDate).isEqualTo(LocalDate.of(2026, 12, 5))
            assertThat(form.startDate).isEqualTo(candidate.charges.first().date)
            assertThat(form.accountId).isEqualTo(1)
            assertThat(form.categoryId).isEqualTo(7)
            assertThat(form.anchorDay).isEqualTo(5)
            assertThat(repository.items.value).isEmpty()
            assertThat(suggestions.dismissed.value).isEmpty()

            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.name).isEqualTo("Palestra FitLab")
        assertThat(stored.anchorDay).isEqualTo(5)
        // Answered: the card does not offer it again, whatever the plan is called later.
        assertThat(suggestions.dismissed.value).containsExactly(candidate.key)
    }

    @Test
    fun `a month-end suggestion keeps its anchor on the 31st`() = runTest {
        val repository = FakeRecurringRepository()
        val candidate = gymCandidate(
            nextDate = LocalDate.of(2027, 2, 28),
            anchorDay = 31,
            charges = listOf(LocalDate.of(2026, 10, 31), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 31)),
        )
        val vm = viewModel(
            repository,
            suggestions = FakeSuggestionRepository(
                dev.antomanc.tameki.core.model.recurring.SuggestionScan(today, 3, listOf(candidate)),
            ),
        )

        vm.prepare(null, fromSuggestion = candidate.key)
        vm.uiState.test {
            awaitUntil { !it.loading }
            vm.save()
            awaitUntil { it.saved }
            cancelAndIgnoreRemainingEvents()
        }
        val stored = repository.items.value.single()
        assertThat(stored.nextDate).isEqualTo(LocalDate.of(2027, 2, 28))
        assertThat(stored.anchorDay).isEqualTo(31)
        // Unknown account and category ids are not carried into the form.
        assertThat(stored.accountId).isNull()
        assertThat(stored.categoryId).isNull()
    }

    @Test
    fun `a suggestion no longer in the scan shows an unavailable state`() = runTest {
        val vm = viewModel(FakeRecurringRepository())

        vm.prepare(null, fromSuggestion = "gone|1|100|EUR")
        vm.uiState.test {
            val form = awaitUntil { !it.loading }
            assertThat(form.suggestionUnavailable).isTrue()
            assertThat(form.canSave).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a refreshed scan cannot silently replace the rendered suggestion`() = runTest {
        val candidate = gymCandidate(nextDate = LocalDate.of(2026, 12, 5))
        val refreshed = candidate.copy(categoryId = 99)
        val suggestions = FakeSuggestionRepository(
            dev.antomanc.tameki.core.model.recurring.SuggestionScan(today, 3, listOf(refreshed)),
        )
        val vm = viewModel(FakeRecurringRepository(), suggestions = suggestions)

        vm.prepare(null, candidate.key, candidate.revision)
        vm.uiState.test {
            val form = awaitUntil { !it.loading }
            assertThat(form.suggestionUnavailable).isTrue()
            assertThat(form.canSave).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun app.cash.turbine.ReceiveTurbine<RecurringEditUiState>.awaitUntil(
        predicate: (RecurringEditUiState) -> Boolean,
    ): RecurringEditUiState {
        while (true) {
            val state = awaitItem()
            if (predicate(state)) return state
        }
    }
}
