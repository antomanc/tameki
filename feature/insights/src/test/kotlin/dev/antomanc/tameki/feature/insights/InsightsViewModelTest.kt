package dev.antomanc.tameki.feature.insights

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.exchange.FakeExchangeRates
import dev.antomanc.tameki.core.model.budget.PaceStatus
import dev.antomanc.tameki.core.model.entity.Budget
import dev.antomanc.tameki.core.model.entity.BudgetPeriod
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.Goal
import dev.antomanc.tameki.core.model.entity.PricePoint
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.Worth
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class InsightsViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()
    private val today = LocalDate.of(2026, 11, 18)
    private val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)

    private fun viewModel(
        transactions: FakeTransactionRepository = FakeTransactionRepository(),
        recurrings: FakeRecurringRepository = FakeRecurringRepository(),
        budgets: FakeBudgetRepository = FakeBudgetRepository(),
        goals: FakeGoalRepository = FakeGoalRepository(),
        categories: FakeCategoryRepository = FakeCategoryRepository(),
        snoozes: FakeSnoozeRepository = FakeSnoozeRepository(),
        exchangeRates: FakeExchangeRates = FakeExchangeRates(),
    ) = InsightsViewModel(
        transactions = transactions,
        recurrings = recurrings,
        budgets = budgets,
        goals = goals,
        categories = categories,
        settings = FakeSettingsRepository(),
        snoozes = snoozes,
        exchangeRates = exchangeRates,
        clock = clock,
    )

    private suspend fun ReceiveTurbine<InsightsUiState>.loaded(): InsightsUiState {
        while (true) {
            val state = awaitItem()
            if (!state.loading) return state
        }
    }

    @Test
    fun `the hero counts a subscription once even when two insights point at it`() = runTest {
        val recurring = Recurring(
            id = 1,
            type = RecurringType.SUBSCRIPTION,
            name = "Spotify",
            amount = money(1099),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = today.minusMonths(12),
            nextDate = today.plusDays(3),
            worth = Worth.UNUSED,
            annualAlternative = money(9990),
        )
        val vm = viewModel(recurrings = FakeRecurringRepository(listOf(recurring)))

        vm.uiState.test {
            val state = loaded()
            assertThat(state.insights.map { it.id }).containsAtLeast("unused-1", "annual-1")
            assertThat(state.totalYearlySaving.minor).isEqualTo(13188)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the hero total is the breakdown's counted lines and names what it left out`() = runTest {
        val recurring = Recurring(
            id = 1,
            type = RecurringType.SUBSCRIPTION,
            name = "Spotify",
            amount = money(1099),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = today.minusMonths(12),
            nextDate = today.plusDays(3),
            worth = Worth.UNUSED,
            annualAlternative = money(9990),
        )
        val vm = viewModel(recurrings = FakeRecurringRepository(listOf(recurring)))

        vm.uiState.test {
            val state = loaded()
            val savings = state.savings
            assertThat(state.totalYearlySaving).isEqualTo(savings.total)
            assertThat(savings.total.minor).isEqualTo(savings.counted.sumOf { it.saving?.minor ?: 0L })
            assertThat(savings.counted.map { it.action }).containsExactly(SavingsActionUi.Cancel("Spotify"))
            val annual = savings.notCounted.single()
            assertThat(annual.action).isEqualTo(SavingsActionUi.SwitchAnnual("Spotify"))
            assertThat(annual.status).isEqualTo(
                SavingsLineStatusUi.Overlapped(countedBy = SavingsActionUi.Cancel("Spotify"), sameAmount = false),
            )
            assertThat(annual.calculation?.result).isEqualTo(money(3198))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a price rise shows as a warning and stays out of the hero`() = runTest {
        val recurring = Recurring(
            id = 1,
            type = RecurringType.SUBSCRIPTION,
            name = "Netflix",
            amount = money(1299),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = today.minusMonths(12),
            nextDate = today.plusDays(3),
            priceHistory = listOf(
                PricePoint(money(1099), today.minusMonths(12)),
                PricePoint(money(1299), today.minusDays(5)),
            ),
        )
        val vm = viewModel(recurrings = FakeRecurringRepository(listOf(recurring)))

        vm.uiState.test {
            val state = loaded()
            val card = state.insights.single { it.id == "price-1" }
            assertThat(card.saving).isNull()
            assertThat(card.yearlyIncrease).isEqualTo(money(2400))
            assertThat(state.totalYearlySaving.isZero).isTrue()
            assertThat(state.savings.notCounted.single().status).isEqualTo(SavingsLineStatusUi.WarningOnly)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a plan in another currency counts once its rate is known, and is listed apart until then`() = runTest {
        val usd = dev.antomanc.tameki.core.model.CurrencyCode("USD")
        val recurring = Recurring(
            id = 1,
            type = RecurringType.SUBSCRIPTION,
            name = "ChatGPT",
            amount = money(2000, usd),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = today.minusMonths(12),
            nextDate = today.plusDays(3),
            worth = Worth.UNUSED,
            annualAlternative = money(20000, usd),
        )
        val rates = FakeExchangeRates()
        val vm = viewModel(recurrings = FakeRecurringRepository(listOf(recurring)), exchangeRates = rates)

        vm.uiState.test {
            val missing = loaded()
            assertThat(missing.totalYearlySaving.isZero).isTrue()
            // Cancelling (US$240) wins over switching (US$40): the notice lists the plan once.
            assertThat(missing.savings.unconverted).containsExactly(money(24000, usd))
            assertThat(missing.savings.lines.first().status).isEqualTo(SavingsLineStatusUi.NoRate)

            rates.setManualRate(usd, eur, "0.5", today.minusDays(1))
            var converted = awaitItem()
            while (converted.savings.unconverted.isNotEmpty()) converted = awaitItem()
            assertThat(converted.totalYearlySaving).isEqualTo(money(12000))
            assertThat(converted.savings.counted.single().action).isEqualTo(SavingsActionUi.Cancel("ChatGPT"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a yearly plan without a rate does not keep a convertible price out of the total`() = runTest {
        val usd = dev.antomanc.tameki.core.model.CurrencyCode("USD")
        val gbp = dev.antomanc.tameki.core.model.CurrencyCode("GBP")
        val recurring = Recurring(
            id = 1,
            type = RecurringType.SUBSCRIPTION,
            name = "ChatGPT",
            amount = money(2000, usd),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = today.minusMonths(12),
            nextDate = today.plusDays(3),
            worth = Worth.UNUSED,
            annualAlternative = money(15000, gbp),
        )
        val rates = FakeExchangeRates()
        rates.setManualRate(usd, eur, "0.5", today.minusDays(1))
        val vm = viewModel(recurrings = FakeRecurringRepository(listOf(recurring)), exchangeRates = rates)

        vm.uiState.test {
            val state = loaded()
            // US$20 a month at 0,5 is €120 a year; the pound yearly plan is left out, not the plan.
            assertThat(state.totalYearlySaving).isEqualTo(money(12000))
            assertThat(state.savings.unconverted).isEmpty()
            assertThat(state.savings.lines.map { it.id }).containsExactly("unused-1")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `snoozing the counted action lets the other one on that plan count`() = runTest {
        val recurring = Recurring(
            id = 1,
            type = RecurringType.SUBSCRIPTION,
            name = "Spotify",
            amount = money(1099),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = today.minusMonths(12),
            nextDate = today.plusDays(3),
            worth = Worth.UNUSED,
            annualAlternative = money(9990),
        )
        val vm = viewModel(recurrings = FakeRecurringRepository(listOf(recurring)))

        vm.uiState.test {
            assertThat(loaded().totalYearlySaving.minor).isEqualTo(13188)
            vm.snooze("unused-1")
            var state = awaitItem()
            while (state.totalYearlySaving.minor == 13188L) state = awaitItem()
            assertThat(state.totalYearlySaving.minor).isEqualTo(3198)
            assertThat(state.savings.counted.single().action).isEqualTo(SavingsActionUi.SwitchAnnual("Spotify"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `snoozing a card hides it and lowers the hero saving`() = runTest {
        val recurring = Recurring(
            id = 1,
            type = RecurringType.SUBSCRIPTION,
            name = "Spotify",
            amount = money(1099),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = today.minusMonths(12),
            nextDate = today.plusDays(3),
            worth = Worth.RARELY,
        )
        val snoozes = FakeSnoozeRepository()
        val vm = viewModel(recurrings = FakeRecurringRepository(listOf(recurring)), snoozes = snoozes)

        vm.uiState.test {
            val visible = loaded()
            assertThat(visible.insights.map { it.id }).contains("unused-1")
            assertThat(visible.totalYearlySaving.minor).isEqualTo(13188)

            vm.snooze("unused-1")
            val hidden = loaded()
            assertThat(hidden.insights.map { it.id }).doesNotContain("unused-1")
            assertThat(hidden.totalYearlySaving.isZero).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(snoozes.snoozed.value.keys).containsExactly("unused-1")
    }

    @Test
    fun `a snoozed insight returns after its date passes`() = runTest {
        val recurring = Recurring(
            id = 1,
            type = RecurringType.SUBSCRIPTION,
            name = "Spotify",
            amount = money(1099),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = today.minusMonths(12),
            nextDate = today.plusDays(3),
            worth = Worth.RARELY,
        )
        val snoozes = FakeSnoozeRepository()
        snoozes.snooze("unused-1", today.minusDays(1))
        val vm = viewModel(recurrings = FakeRecurringRepository(listOf(recurring)), snoozes = snoozes)

        vm.uiState.test {
            assertThat(loaded().insights.map { it.id }).contains("unused-1")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a refund frees budget margin in the month it arrives and keeps the limit`() = runTest {
        val budget = Budget(id = 1, name = "Mese", limit = money(30000), period = BudgetPeriod.MONTH)
        // Bought in April, before the six-month window: the refund still finds its expense.
        val coat = expense(1, 8000, LocalDate.of(2026, 4, 20), categoryId = 1)
        val refund = Transaction(
            id = 2,
            kind = TransactionKind.INCOME,
            amount = money(8000),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 11, 2, 9, 0),
            refundOf = 1,
        )
        val vm = viewModel(
            transactions = FakeTransactionRepository(listOf(coat, refund, expense(3, 33000, LocalDate.of(2026, 11, 5), categoryId = 1))),
            budgets = FakeBudgetRepository(listOf(budget)),
            categories = FakeCategoryRepository(listOf(category(1, "Abiti", "clothing"))),
        )

        vm.uiState.test {
            val row = loaded().budgets.single()
            assertThat(row.limit).isEqualTo(money(30000))
            assertThat(row.refunds).isEqualTo(money(8000))
            assertThat(row.available).isEqualTo(money(38000))
            // 330 spent of 380: not over, though past the €300 limit alone.
            assertThat(row.status).isNotEqualTo(PaceStatus.OVER)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a foreign split purchase refunded in full frees no margin from nothing`() = runTest {
        val usd = dev.antomanc.tameki.core.model.CurrencyCode("USD")
        val global = Budget(id = 1, name = "Mese", limit = money(30000), period = BudgetPeriod.MONTH)
        val clothes = Budget(id = 2, name = "Abiti", categoryIds = setOf(1), limit = money(10000), period = BudgetPeriod.MONTH)
        val purchase = expense(1, 8000, LocalDate.of(2026, 11, 3), currency = usd).copy(
            splits = listOf(
                dev.antomanc.tameki.core.model.entity.Split(1, money(5000, usd)),
                dev.antomanc.tameki.core.model.entity.Split(2, money(3000, usd)),
            ),
        )
        val refund = Transaction(
            id = 2,
            kind = TransactionKind.INCOME,
            amount = money(8000, usd),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 11, 10, 9, 0),
            refundOf = 1,
        )
        val rates = FakeExchangeRates().apply { setManualRate(usd, dev.antomanc.tameki.core.model.CurrencyCode("EUR"), "0.9", LocalDate.of(2026, 11, 1)) }
        val vm = viewModel(
            transactions = FakeTransactionRepository(listOf(purchase, refund)),
            budgets = FakeBudgetRepository(listOf(global, clothes)),
            categories = FakeCategoryRepository(listOf(category(1, "Abiti", "clothing"), category(2, "Casa", "home"))),
            exchangeRates = rates,
        )

        vm.uiState.test {
            val rows = loaded().budgets.associateBy { it.id }
            val month = checkNotNull(rows[1])
            // $80 at 0,90 spent and given back: €300 left, like Today, not €372.
            assertThat(month.spent).isEqualTo(money(7200))
            assertThat(month.refunds).isEqualTo(money(7200))
            assertThat(month.available.minor - month.spent.minor).isEqualTo(30000)
            val category = checkNotNull(rows[2])
            assertThat(category.spent).isEqualTo(money(4500))
            assertThat(category.refunds).isEqualTo(money(4500))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a refund dated after today frees nothing yet`() = runTest {
        val budget = Budget(id = 1, name = "Mese", limit = money(30000), period = BudgetPeriod.MONTH)
        val coat = expense(1, 8000, LocalDate.of(2026, 11, 3))
        val refund = Transaction(
            id = 2,
            kind = TransactionKind.INCOME,
            amount = money(8000),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 11, 25, 9, 0),
            refundOf = 1,
        )
        val vm = viewModel(
            transactions = FakeTransactionRepository(listOf(coat, refund)),
            budgets = FakeBudgetRepository(listOf(budget)),
        )

        vm.uiState.test {
            assertThat(loaded().budgets.single().refunds).isEqualTo(money(0))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `budgets carry spent, expected and pace status`() = runTest {
        val budget = Budget(
            id = 1,
            name = "Alimentari",
            categoryIds = setOf(1),
            limit = money(35000),
            period = BudgetPeriod.MONTH,
        )
        val transactions = FakeTransactionRepository(
            listOf(
                expense(1, 31240, LocalDate.of(2026, 11, 5), categoryId = 1),
                expense(2, 9999, LocalDate.of(2026, 11, 6), categoryId = 2),
            ),
        )
        val vm = viewModel(
            transactions = transactions,
            budgets = FakeBudgetRepository(listOf(budget)),
            categories = FakeCategoryRepository(listOf(category(1, "Alimentari", "groceries"), category(2, "Casa", "home"))),
        )

        vm.uiState.test {
            val row = loaded().budgets.single()
            assertThat(row.spent.minor).isEqualTo(31240)
            assertThat(row.expected.minor).isEqualTo(21000)
            assertThat(row.status).isEqualTo(PaceStatus.AT_RISK)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saving a budget writes the chosen fields`() = runTest {
        val budgets = FakeBudgetRepository()
        val vm = viewModel(budgets = budgets)

        vm.uiState.test {
            loaded()
            vm.saveBudget(null, "Svago", setOf(14), money(12000), BudgetPeriod.WEEK, rollover = true)
            awaitBudget()
            cancelAndIgnoreRemainingEvents()
        }
        val saved = budgets.items.value.single()
        assertThat(saved.name).isEqualTo("Svago")
        assertThat(saved.limit.minor).isEqualTo(12000)
        assertThat(saved.period).isEqualTo(BudgetPeriod.WEEK)
        assertThat(saved.rollover).isTrue()
    }

    @Test
    fun `deleting a budget offers Undo that puts it back`() = runTest {
        val budget = Budget(
            id = 1,
            name = "Alimentari",
            categoryIds = setOf(1),
            limit = money(35000),
            period = BudgetPeriod.MONTH,
        )
        val budgets = FakeBudgetRepository(listOf(budget))
        val vm = viewModel(budgets = budgets)

        vm.uiState.test {
            loaded()
            vm.deleteBudget(1)
            val afterDelete = awaitDelete(1)
            assertThat(afterDelete.budgets).isEmpty()
            assertThat(budgets.items.value).isEmpty()

            vm.undoDelete(1)
            val restored = awaitBudget()
            assertThat(restored.name).isEqualTo("Alimentari")
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(budgets.items.value.single().limit.minor).isEqualTo(35000)
    }

    @Test
    fun `deleting a goal hides it and Undo restores the same row`() = runTest {
        val goals = FakeGoalRepository(
            listOf(Goal(1, "Sicilia", target = money(120000), saved = money(68000), icon = "travel")),
        )
        val vm = viewModel(goals = goals)

        vm.uiState.test {
            loaded()
            vm.deleteGoal(1)
            var afterDelete = awaitDelete(1)
            // The generation and the archived goal travel on separate flows; wait for both.
            while (afterDelete.goals.isNotEmpty()) afterDelete = awaitItem()
            assertThat(goals.items.value.single().archived).isTrue()

            vm.undoDelete(1)
            val restored = awaitGoalTarget(120000)
            assertThat(restored.saved.minor).isEqualTo(68000)
            assertThat(goals.items.value.single().archived).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `acknowledging a budget delete drops its Undo snapshot`() = runTest {
        val budget = Budget(
            id = 1,
            name = "Svago",
            categoryIds = emptySet(),
            limit = money(12000),
            period = BudgetPeriod.MONTH,
        )
        val budgets = FakeBudgetRepository(listOf(budget))
        val vm = viewModel(budgets = budgets)

        vm.uiState.test {
            loaded()
            vm.deleteBudget(1)
            awaitDelete(1)
            // The snackbar resolved without Undo: zero the event so a tab return cannot replay it.
            vm.acknowledgeDelete(1)
            awaitAcknowledged()
            // The snapshot is gone too: a delayed Undo must not resurrect the budget.
            vm.undoDelete(1)
            assertThat(budgets.items.value).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `adding money to a goal keeps its target and accumulates`() = runTest {
        val goals = FakeGoalRepository(
            listOf(Goal(1, "Sicilia", target = money(120000), saved = money(68000), icon = "travel")),
        )
        val vm = viewModel(goals = goals)

        vm.uiState.test {
            loaded()
            vm.addToGoal(1, money(5000))
            val after = awaitGoalSaved(73000)
            assertThat(after.saved.minor).isEqualTo(73000)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(goals.items.value.single().target.minor).isEqualTo(120000)
    }

    @Test
    fun `editing a goal keeps the money already saved`() = runTest {
        val goals = FakeGoalRepository(
            listOf(Goal(1, "Sicilia", target = money(120000), saved = money(68000), icon = "travel")),
        )
        val vm = viewModel(goals = goals)

        vm.uiState.test {
            loaded()
            vm.saveGoal(1, "Sicilia 2027", money(150000), today.plusMonths(10))
            val after = awaitGoalTarget(150000)
            assertThat(after.saved.minor).isEqualTo(68000)
            assertThat(after.deadline).isEqualTo(today.plusMonths(10))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `trends expose six months and this month's categories`() = runTest {
        val transactions = FakeTransactionRepository(
            listOf(
                expense(1, 10000, LocalDate.of(2026, 6, 10), categoryId = 1),
                expense(2, 20000, LocalDate.of(2026, 11, 3), categoryId = 1),
                expense(3, 5000, LocalDate.of(2026, 11, 4), categoryId = 2),
            ),
        )
        val vm = viewModel(
            transactions = transactions,
            categories = FakeCategoryRepository(listOf(category(1, "Alimentari", "groceries"), category(2, "Casa", "home"))),
        )

        vm.uiState.test {
            val state = loaded()
            assertThat(state.months).hasSize(6)
            assertThat(state.months.first().amount.minor).isEqualTo(10000)
            assertThat(state.months.last().amount.minor).isEqualTo(25000)
            assertThat(state.categories.map { it.label }).containsExactly("Alimentari", "Casa").inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `transactions in another currency stay out of every total`() = runTest {
        val transactions = FakeTransactionRepository(
            listOf(
                expense(1, 10000, LocalDate.of(2026, 11, 3), categoryId = 1),
                expense(2, 99999, LocalDate.of(2026, 11, 3), categoryId = 1, currency = dev.antomanc.tameki.core.model.CurrencyCode("USD")),
            ),
        )
        val vm = viewModel(
            transactions = transactions,
            categories = FakeCategoryRepository(listOf(category(1, "Alimentari", "groceries"))),
        )

        vm.uiState.test {
            val state = loaded()
            assertThat(state.months.last().amount.minor).isEqualTo(10000)
            assertThat(state.categories.single().amount.minor).isEqualTo(10000)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun ReceiveTurbine<InsightsUiState>.awaitBudget(): BudgetUi {
        while (true) {
            val state = awaitItem()
            state.budgets.firstOrNull()?.let { return it }
        }
    }

    private suspend fun ReceiveTurbine<InsightsUiState>.awaitDelete(generation: Long): InsightsUiState {
        while (true) {
            val state = awaitItem()
            if (state.undoToken == generation) return state
        }
    }

    private suspend fun ReceiveTurbine<InsightsUiState>.awaitAcknowledged() {
        while (true) {
            if (awaitItem().undoToken == null) return
        }
    }

    private suspend fun ReceiveTurbine<InsightsUiState>.awaitGoalSaved(minor: Long): GoalUi {
        while (true) {
            val state = awaitItem()
            state.goals.firstOrNull { it.saved.minor == minor }?.let { return it }
        }
    }

    private suspend fun ReceiveTurbine<InsightsUiState>.awaitGoalTarget(minor: Long): GoalUi {
        while (true) {
            val state = awaitItem()
            state.goals.firstOrNull { it.target.minor == minor }?.let { return it }
        }
    }
}
