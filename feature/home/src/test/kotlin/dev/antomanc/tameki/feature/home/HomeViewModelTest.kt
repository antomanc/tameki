package dev.antomanc.tameki.feature.home

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.budget.HeroMode
import dev.antomanc.tameki.core.model.entity.Budget
import dev.antomanc.tameki.core.model.entity.BudgetPeriod
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.CategoryKind
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.Worth
import dev.antomanc.tameki.core.data.exchange.FakeExchangeRates
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.insight.Insight
import dev.antomanc.tameki.core.model.insight.InsightRules
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.BudgetRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.DayTotal
import dev.antomanc.tameki.core.model.repository.InboxRepository
import dev.antomanc.tameki.core.model.repository.InsightSnoozeRepository
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.privacy.BalanceReveal
import dev.antomanc.tameki.core.model.repository.SettingsRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import dev.antomanc.tameki.core.ui.format.TimeOfDay
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Runs under Robolectric: upcoming-day labels come from the platform's ICU data
 * ([dev.antomanc.tameki.core.ui.format.RelativeDates]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val eur = CurrencyCode("EUR")
    private val clock = Clock.fixed(Instant.parse("2026-11-18T10:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun privacyViewModel(
        hideOnOpen: Boolean,
        reveal: BalanceReveal,
        transactions: List<Transaction> = emptyList(),
    ) = HomeViewModel(
        transactions = FakeTransactions(MutableStateFlow(transactions)),
        recurrings = FakeRecurrings(),
        budgets = FakeBudgets(MutableStateFlow(emptyList())),
        categories = FakeCategories(),
        accounts = FakeAccounts(listOf(Account(1, "Carta", eur, AccountType.CARD))),
        inbox = FakeInbox(),
        snoozes = FakeHomeSnoozes(),
        settings = FakeSettings(eur, hideBalances = flowOf(hideOnOpen)),
        exchangeRates = FakeExchangeRates(),
        clock = clock,
        balanceReveal = reveal,
    )

    @Test
    fun `account balances close at the end of the clocks day`() = runTest {
        val day = LocalDate.now(clock)
        val evening = Transaction(
            id = 1,
            kind = TransactionKind.INCOME,
            amount = Money(2_000, eur),
            accountId = 1,
            occurredAt = day.atTime(23, 59, 59),
        )
        val tomorrow = evening.copy(id = 2, occurredAt = day.plusDays(1).atStartOfDay())
        val vm = privacyViewModel(false, BalanceReveal(), listOf(evening, tomorrow))
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            assertThat(expectMostRecentItem().accountBalances.single().balance).isEqualTo(evening.amount)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the accounts total converts at todays rate and leaves out excluded accounts`() = runTest {
        val usd = CurrencyCode("USD")
        val day = LocalDate.now(clock)
        val rates = FakeExchangeRates().apply { setManualRate(usd, eur, "0.9", day) }
        val accounts = listOf(
            Account(1, "Carta", eur, AccountType.CARD),
            Account(2, "Revolut", usd, AccountType.BANK, sortOrder = 1),
            Account(3, "Risparmi", eur, AccountType.SAVINGS, sortOrder = 2, includeInTotal = false),
        )
        fun income(id: Long, account: Long, amount: Money) =
            Transaction(id = id, kind = TransactionKind.INCOME, amount = amount, accountId = account, occurredAt = day.atTime(9, 0))
        val vm = HomeViewModel(
            transactions = FakeTransactions(
                MutableStateFlow(listOf(income(1, 1, Money(100_00, eur)), income(2, 2, Money(50_00, usd)), income(3, 3, Money(9_000_00, eur)))),
            ),
            recurrings = FakeRecurrings(),
            budgets = FakeBudgets(MutableStateFlow(emptyList())),
            categories = FakeCategories(),
            accounts = FakeAccounts(accounts),
            inbox = FakeInbox(),
            snoozes = FakeHomeSnoozes(),
            settings = FakeSettings(eur, hideBalances = flowOf(false)),
            exchangeRates = rates,
            clock = clock,
            balanceReveal = BalanceReveal(),
        )
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val total = expectMostRecentItem().accountsTotal
            assertThat(total?.amount).isEqualTo(Money(145_00, eur))
            assertThat(total?.estimated).isTrue()
            assertThat(total?.missingRate).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `balances stay visible when the option is off`() = runTest {
        val vm = privacyViewModel(hideOnOpen = false, reveal = BalanceReveal())
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val state = expectMostRecentItem()
            assertThat(state.loading).isFalse()
            assertThat(state.hideBalancesOnOpen).isFalse()
            assertThat(state.balancesHidden).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `balances open hidden when the option is on`() = runTest {
        val vm = privacyViewModel(hideOnOpen = true, reveal = BalanceReveal())
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val state = expectMostRecentItem()
            assertThat(state.loading).isFalse()
            assertThat(state.hideBalancesOnOpen).isTrue()
            assertThat(state.balancesHidden).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the eye reveals the balances and masks them again`() = runTest {
        val vm = privacyViewModel(hideOnOpen = true, reveal = BalanceReveal())
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            assertThat(expectMostRecentItem().balancesHidden).isTrue()

            vm.toggleBalances()
            dispatcher.scheduler.advanceUntilIdle()
            val revealed = expectMostRecentItem()
            assertThat(revealed.balancesHidden).isFalse()
            // The option stays on, so the eye is still there to hide them again.
            assertThat(revealed.hideBalancesOnOpen).isTrue()

            vm.toggleBalances()
            dispatcher.scheduler.advanceUntilIdle()
            assertThat(expectMostRecentItem().balancesHidden).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a reveal survives a new Today screen but not the app going to the background`() = runTest {
        val reveal = BalanceReveal()
        privacyViewModel(hideOnOpen = true, reveal = reveal).toggleBalances()

        // Switching tabs builds a fresh ViewModel on the same process-wide holder.
        val vm = privacyViewModel(hideOnOpen = true, reveal = reveal)
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            assertThat(expectMostRecentItem().balancesHidden).isFalse()

            // What TamekiApp does on ProcessLifecycleOwner ON_STOP.
            reveal.hide()
            dispatcher.scheduler.advanceUntilIdle()
            assertThat(expectMostRecentItem().balancesHidden).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a re-mask while Today was away applies before the summary replays`() = runTest {
        val reveal = BalanceReveal()
        val vm = privacyViewModel(hideOnOpen = true, reveal = reveal)
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            vm.toggleBalances()
            dispatcher.scheduler.advanceUntilIdle()
            assertThat(expectMostRecentItem().balancesHidden).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
        // Today is covered long enough for its summary sharing to stop, then the app leaves.
        dispatcher.scheduler.advanceTimeBy(10_000)
        reveal.hide()
        dispatcher.scheduler.advanceUntilIdle()

        // The very first value Today draws on return is already masked: no frame of figures.
        assertThat(vm.uiState.value.balancesHidden).isTrue()
        vm.uiState.test {
            assertThat(awaitItem().balancesHidden).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun exposesAvailableHeroFromBudget() = runTest {
        val budgets = MutableStateFlow(
            listOf(Budget(1, "Mese", limit = Money(100_000, eur), period = BudgetPeriod.MONTH)),
        )
        val txs = MutableStateFlow(
            listOf(
                Transaction(
                    id = 1,
                    kind = TransactionKind.EXPENSE,
                    amount = Money(20_000, eur),
                    accountId = 1,
                    merchant = "Esselunga",
                    occurredAt = LocalDateTime.of(2026, 11, 10, 12, 0),
                ),
            ),
        )
        val vm = HomeViewModel(
            transactions = FakeTransactions(txs),
            recurrings = FakeRecurrings(),
            budgets = FakeBudgets(budgets),
            categories = FakeCategories(),
            accounts = FakeAccounts(listOf(Account(1, "Carta", eur, AccountType.CARD))),
            inbox = FakeInbox(),
            snoozes = FakeHomeSnoozes(),
            settings = FakeSettings(eur),
            exchangeRates = FakeExchangeRates(),
            clock = clock,
            balanceReveal = BalanceReveal(),
        )
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val state = expectMostRecentItem()
            assertThat(state.loading).isFalse()
            assertThat(state.hero?.mode).isEqualTo(HeroMode.AVAILABLE)
            assertThat(state.hero?.amount?.minor).isEqualTo(80_000)
            assertThat(state.recent).hasSize(1)
            // The recent row keeps its account and time: same quiet meta as Activity.
            assertThat(state.recent.single().meta).isEqualTo(
                "Carta · ${TimeOfDay.short(LocalDateTime.of(2026, 11, 10, 12, 0))}",
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun foreignRecentAndRenewalKeepOriginalAndAddConverted() = runTest {
        // DESIGN: a foreign amount shows the original and the converted value. The row must not
        // lose ¥1.500 to a silent base-currency rewrite, and a missing rate must not invent one.
        val jpy = CurrencyCode("JPY")
        val rates = FakeExchangeRates()
        rates.setManualRate(jpy, eur, "0.0061", LocalDate.of(2026, 1, 1))
        val txs = MutableStateFlow(
            listOf(
                Transaction(
                    id = 1,
                    kind = TransactionKind.EXPENSE,
                    amount = Money(1_500, jpy),
                    accountId = 1,
                    merchant = "Tsutaya",
                    occurredAt = LocalDateTime.of(2026, 11, 10, 12, 0),
                ),
            ),
        )
        val renewals = MutableStateFlow(
            listOf(
                Recurring(
                    id = 9,
                    type = RecurringType.SUBSCRIPTION,
                    name = "Manga",
                    amount = Money(1_500, jpy),
                    cycle = Cycle(1, CycleUnit.MONTH),
                    startDate = LocalDate.of(2026, 9, 20),
                    nextDate = LocalDate.of(2026, 11, 20),
                ),
            ),
        )
        val vm = HomeViewModel(
            transactions = FakeTransactions(txs),
            recurrings = FakeRecurrings(renewals),
            budgets = FakeBudgets(MutableStateFlow(emptyList())),
            categories = FakeCategories(),
            accounts = FakeAccounts(listOf(Account(1, "Carta", eur, AccountType.CARD))),
            inbox = FakeInbox(),
            snoozes = FakeHomeSnoozes(),
            settings = FakeSettings(eur),
            exchangeRates = rates,
            clock = clock,
            balanceReveal = BalanceReveal(),
        )
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val state = expectMostRecentItem()
            val recent = state.recent.single()
            assertThat(recent.transaction.amount).isEqualTo(Money(1_500, jpy))
            assertThat(recent.converted).isEqualTo(Money(915, eur))
            val renewal = state.renewals.single()
            assertThat(renewal.recurring.amount).isEqualTo(Money(1_500, jpy))
            assertThat(renewal.converted).isEqualTo(Money(915, eur))
            assertThat(state.accountBalances.single().balance).isEqualTo(Money(-915, eur))
            assertThat(state.hero?.spentThisMonth).isEqualTo(Money(915, eur))

            val actual = Money(930, eur)
            txs.value = listOf(txs.value.single().copy(chargedAmount = actual))
            dispatcher.scheduler.advanceUntilIdle()
            val reconciled = expectMostRecentItem()
            assertThat(reconciled.accountBalances.single().balance).isEqualTo(actual.negate())
            assertThat(reconciled.hero?.spentThisMonth).isEqualTo(actual)
            assertThat(reconciled.recent.single().transaction.chargedAmount).isEqualTo(actual)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an ending plan shows its final charge without unused or price-up chips`() = runTest {
        val finalDay = LocalDate.of(2026, 11, 20)
        val renewals = MutableStateFlow(
            listOf(
                Recurring(
                    id = 9,
                    type = RecurringType.SUBSCRIPTION,
                    name = "Netflix",
                    amount = Money(1_399, eur),
                    cycle = Cycle(1, CycleUnit.MONTH),
                    startDate = LocalDate.of(2026, 1, 20),
                    nextDate = finalDay,
                    worth = Worth.UNUSED,
                    priceHistory = listOf(
                        dev.antomanc.tameki.core.model.entity.PricePoint(Money(1_199, eur), LocalDate.of(2026, 1, 20)),
                        dev.antomanc.tameki.core.model.entity.PricePoint(Money(1_399, eur), LocalDate.of(2026, 6, 20)),
                    ),
                    endsOn = finalDay,
                    finalAmount = Money(1_599, eur),
                ),
            ),
        )
        val vm = HomeViewModel(
            transactions = FakeTransactions(MutableStateFlow(emptyList())),
            recurrings = FakeRecurrings(renewals),
            budgets = FakeBudgets(MutableStateFlow(emptyList())),
            categories = FakeCategories(),
            accounts = FakeAccounts(listOf(Account(1, "Carta", eur, AccountType.CARD))),
            inbox = FakeInbox(),
            snoozes = FakeHomeSnoozes(),
            settings = FakeSettings(eur),
            exchangeRates = FakeExchangeRates(),
            clock = clock,
            balanceReveal = BalanceReveal(),
        )
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val renewal = expectMostRecentItem().renewals.single()
            assertThat(renewal.flags).isEmpty()
            assertThat(renewal.recurring.amount).isEqualTo(Money(1_599, eur))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a refund for last month's purchase frees margin this month and keeps the limit`() = runTest {
        val txs = MutableStateFlow(
            listOf(
                Transaction(
                    id = 1,
                    kind = TransactionKind.EXPENSE,
                    amount = Money(8_000, eur),
                    accountId = 1,
                    merchant = "Zalando",
                    occurredAt = LocalDateTime.of(2026, 10, 20, 12, 0),
                ),
                Transaction(
                    id = 2,
                    kind = TransactionKind.INCOME,
                    amount = Money(8_000, eur),
                    accountId = 1,
                    merchant = "Zalando",
                    occurredAt = LocalDateTime.of(2026, 11, 2, 9, 0),
                    refundOf = 1,
                ),
            ),
        )
        val vm = HomeViewModel(
            transactions = FakeTransactions(txs),
            recurrings = FakeRecurrings(),
            budgets = FakeBudgets(
                MutableStateFlow(listOf(Budget(1, "Mese", limit = Money(30_000, eur), period = BudgetPeriod.MONTH))),
            ),
            categories = FakeCategories(),
            accounts = FakeAccounts(listOf(Account(1, "Carta", eur, AccountType.CARD))),
            inbox = FakeInbox(),
            snoozes = FakeHomeSnoozes(),
            settings = FakeSettings(eur),
            exchangeRates = FakeExchangeRates(),
            clock = clock,
            balanceReveal = BalanceReveal(),
        )
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val hero = expectMostRecentItem().hero
            assertThat(hero?.amount).isEqualTo(Money(38_000, eur))
            assertThat(hero?.budgetLimit).isEqualTo(Money(30_000, eur))
            assertThat(hero?.refundsThisMonth).isEqualTo(Money(8_000, eur))
            assertThat(hero?.incomeThisMonth).isEqualTo(Money(0, eur))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a single month of spending is not a category spike`() = runTest {
        // The trailing average must come from the previous three months, not from this month
        // itself: with only October/November rows the old code compared 50 against 16.67 and
        // invented a 200% spike.
        val txs = MutableStateFlow(
            listOf(
                Transaction(
                    id = 1,
                    kind = TransactionKind.EXPENSE,
                    amount = Money(5_000, eur),
                    accountId = 1,
                    categoryId = 1,
                    merchant = "Esselunga",
                    occurredAt = LocalDateTime.of(2026, 11, 10, 12, 0),
                ),
            ),
        )
        val vm = HomeViewModel(
            transactions = FakeTransactions(txs),
            recurrings = FakeRecurrings(),
            budgets = FakeBudgets(MutableStateFlow(emptyList())),
            categories = FakeCategories(),
            accounts = FakeAccounts(listOf(Account(1, "Carta", eur, AccountType.CARD))),
            inbox = FakeInbox(),
            snoozes = FakeHomeSnoozes(),
            settings = FakeSettings(eur),
            exchangeRates = FakeExchangeRates(),
            clock = clock,
            balanceReveal = BalanceReveal(),
        )
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val state = expectMostRecentItem()
            assertThat(state.topInsight?.insight).isNotInstanceOf(Insight.CategorySpike::class.java)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun renewalRowUsesTheLocaleDayWords() = runTest {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.ITALIAN)
        try {
            val due = Recurring(
                id = 1,
                type = RecurringType.SUBSCRIPTION,
                name = "Netflix",
                amount = Money(1349, eur),
                cycle = Cycle(1, CycleUnit.DAY),
                startDate = LocalDate.of(2026, 11, 21),
                nextDate = LocalDate.of(2026, 11, 21),
                brandKey = "netflix",
            )
            val vm = HomeViewModel(
                transactions = FakeTransactions(MutableStateFlow(emptyList())),
                recurrings = FakeRecurrings(flowOf(listOf(due))),
                budgets = FakeBudgets(MutableStateFlow(emptyList())),
                categories = FakeCategories(),
                accounts = FakeAccounts(),
                inbox = FakeInbox(),
                snoozes = FakeHomeSnoozes(),
                settings = FakeSettings(eur),
                exchangeRates = FakeExchangeRates(),
                clock = clock,
                balanceReveal = BalanceReveal(),
                brandCatalog = dev.antomanc.tameki.core.ui.brand.BrandCatalog(
                    listOf(
                        dev.antomanc.tameki.core.ui.brand.Brand(
                            "netflix",
                            "Netflix",
                            "#E50914",
                            "streaming",
                        ),
                    ),
                ),
            )
            vm.uiState.test {
                dispatcher.scheduler.advanceUntilIdle()
                val state = expectMostRecentItem()
                assertThat(state.renewals.single().relativeDate).isEqualTo("Tra 3 giorni")
                assertThat(state.renewals.single().brandColor)
                    .isEqualTo(androidx.compose.ui.graphics.Color(0xFFE50914))
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun insightViewModel(subs: List<Recurring>, rates: FakeExchangeRates) = HomeViewModel(
        transactions = FakeTransactions(MutableStateFlow(emptyList())),
        recurrings = FakeRecurrings(flowOf(subs)),
        budgets = FakeBudgets(MutableStateFlow(emptyList())),
        categories = FakeCategories(),
        accounts = FakeAccounts(),
        inbox = FakeInbox(),
        snoozes = FakeHomeSnoozes(),
        settings = FakeSettings(eur),
        exchangeRates = rates,
        clock = clock,
        balanceReveal = BalanceReveal(),
    )

    @Test
    fun `a price rise in another currency reads the same as on the Save tab`() = runTest {
        val today = LocalDate.now(clock)
        val usd = CurrencyCode("USD")
        val plan = Recurring(
            id = 1,
            type = RecurringType.SUBSCRIPTION,
            name = "ChatGPT",
            amount = Money(2400, usd),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = today.minusMonths(12),
            nextDate = today.plusDays(5),
            priceHistory = listOf(
                dev.antomanc.tameki.core.model.entity.PricePoint(Money(2000, usd), today.minusMonths(12)),
                dev.antomanc.tameki.core.model.entity.PricePoint(Money(2400, usd), today.minusDays(10)),
            ),
        )
        val rates = FakeExchangeRates()
        rates.setManualRate(usd, eur, "0.5", today.minusDays(1))
        val vm = insightViewModel(listOf(plan), rates)

        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val rise = expectMostRecentItem().topInsight?.insight as Insight.PriceIncrease
            // Price and history convert together: €10 → €12, €24 a year, as Risparmia shows it.
            assertThat(rise.old).isEqualTo(Money(1000, eur))
            assertThat(rise.new).isEqualTo(Money(1200, eur))
            assertThat(rise.yearlySaving).isEqualTo(Money(2400, eur))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a plan without a rate still gets its insight`() = runTest {
        val today = LocalDate.now(clock)
        val gbp = CurrencyCode("GBP")
        val plan = Recurring(
            id = 1,
            type = RecurringType.SUBSCRIPTION,
            name = "BBC",
            amount = Money(1000, gbp),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = today.minusMonths(3),
            nextDate = today.plusDays(5),
            worth = Worth.UNUSED,
        )
        val vm = insightViewModel(listOf(plan), FakeExchangeRates())

        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val state = expectMostRecentItem()
            assertThat(state.topInsight?.insight?.id).isEqualTo("unused-1")
            assertThat(state.topInsight?.insight?.yearlySaving).isEqualTo(Money(12000, gbp))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `dismissing a second insight does not resurrect the first`() = runTest {
        val today = LocalDate.now(clock)
        val subs = listOf(
            Recurring(
                id = 1,
                type = RecurringType.SUBSCRIPTION,
                name = "Netflix",
                amount = Money(1799, eur),
                cycle = Cycle(1, CycleUnit.MONTH),
                startDate = today.minusMonths(3),
                nextDate = today.plusDays(5),
                worth = Worth.UNUSED,
            ),
            Recurring(
                id = 2,
                type = RecurringType.SUBSCRIPTION,
                name = "Spotify",
                amount = Money(1099, eur),
                cycle = Cycle(1, CycleUnit.MONTH),
                startDate = today.minusMonths(3),
                nextDate = today.plusDays(6),
                worth = Worth.RARELY,
            ),
        )
        val snoozes = FakeHomeSnoozes()
        val vm = HomeViewModel(
            transactions = FakeTransactions(MutableStateFlow(emptyList())),
            recurrings = FakeRecurrings(flowOf(subs)),
            budgets = FakeBudgets(MutableStateFlow(emptyList())),
            categories = FakeCategories(),
            accounts = FakeAccounts(),
            inbox = FakeInbox(),
            snoozes = snoozes,
            settings = FakeSettings(eur),
            exchangeRates = FakeExchangeRates(),
            clock = clock,
            balanceReveal = BalanceReveal(),
        )
        vm.uiState.test {
            dispatcher.scheduler.advanceUntilIdle()
            val first = expectMostRecentItem().topInsight?.insight?.id
            assertThat(first).isNotNull()

            vm.dismissInsight()
            dispatcher.scheduler.advanceUntilIdle()
            val second = expectMostRecentItem().topInsight?.insight?.id
            assertThat(second).isNotNull()
            assertThat(second).isNotEqualTo(first)

            vm.dismissInsight()
            dispatcher.scheduler.advanceUntilIdle()
            val afterBoth = expectMostRecentItem()
            assertThat(afterBoth.topInsight).isNull()
            assertThat(snoozes.snoozed.value.keys).containsExactly(first, second)

            // Even after the second dismiss, the same set is still being read: A never returns.
            assertThat(snoozes.snoozed.value).containsKey(first)
            cancelAndIgnoreRemainingEvents()
        }
    }
}

private class FakeTransactions(
    private val all: MutableStateFlow<List<Transaction>>,
) : TransactionRepository {
    override fun observe(filter: TransactionFilter): Flow<List<Transaction>> = all.map { list ->
        list.filter { tx ->
            val day = tx.occurredAt.toLocalDate()
            (filter.from == null || !day.isBefore(filter.from)) &&
                (filter.to == null || !day.isAfter(filter.to))
        }
    }
    override fun observeDayTotals(filter: TransactionFilter) = flowOf(emptyList<DayTotal>())
    override suspend fun get(id: Long) = all.value.firstOrNull { it.id == id }
    override suspend fun upsert(transaction: Transaction) = transaction.id
    override suspend fun delete(id: Long) = Unit
}

private class FakeRecurrings(
    private val all: Flow<List<Recurring>> = flowOf(emptyList()),
) : RecurringRepository {
    override fun observeAll() = all
    override suspend fun get(id: Long) = null
    override suspend fun upsert(recurring: Recurring) = 0L
    override suspend fun delete(id: Long) = Unit
}

private class FakeBudgets(private val all: MutableStateFlow<List<Budget>>) : BudgetRepository {
    override fun observeAll() = all
    override suspend fun get(id: Long) = all.value.firstOrNull { it.id == id }
    override suspend fun upsert(budget: Budget) = budget.id
    override suspend fun delete(id: Long) = Unit
}

private class FakeCategories : CategoryRepository {
    override fun observeAll(includeArchived: Boolean) = flowOf(
        listOf(Category(1, "Alimentari", CategoryKind.EXPENSE, "groceries", 1)),
    )
    override suspend fun get(id: Long) = null
    override suspend fun upsert(category: Category) = 0L
    override suspend fun archive(id: Long, archived: Boolean) = Unit
    override fun observeMerchantCategoryMemory() = flowOf(emptyMap<String, Long>())
    override suspend fun rememberMerchantCategory(merchant: String, categoryId: Long) = Unit
}

private class FakeInbox : InboxRepository {
    override fun observe(status: InboxStatus?) = flowOf(emptyList<InboxItem>())
    override suspend fun get(id: Long) = null
    override suspend fun upsert(item: InboxItem) = 0L
    override suspend fun setStatus(id: Long, status: InboxStatus) = Unit
}

private class FakeHomeSnoozes : InsightSnoozeRepository {
    val snoozed = MutableStateFlow<Map<String, LocalDate>>(emptyMap())

    override fun observeSnoozed(on: LocalDate): Flow<Set<String>> =
        snoozed.map { entries ->
            entries.filterValues { !it.isBefore(on) }.keys
        }

    override suspend fun snooze(insightId: String, until: LocalDate) {
        snoozed.value = snoozed.value + (insightId to until)
    }

    override suspend fun clear(insightId: String) {
        snoozed.value = snoozed.value - insightId
    }
}

private class FakeSettings(
    private val currency: CurrencyCode,
    private val hideBalances: Flow<Boolean> = flowOf(false),
) : SettingsRepository {
    override fun observeHideBalancesOnOpen() = hideBalances
    override fun observeBaseCurrency() = flowOf(currency)
    override suspend fun setBaseCurrency(currency: CurrencyCode) = Unit
    override fun observeTheme() = flowOf("system")
    override suspend fun setTheme(theme: String) = Unit
    override fun observeDynamicColor() = flowOf(true)
    override suspend fun setDynamicColor(enabled: Boolean) = Unit
    override fun observeLockEnabled() = flowOf(false)
    override suspend fun setLockEnabled(enabled: Boolean) = Unit
    override fun observeNotificationCaptureEnabled() = flowOf(false)
    override suspend fun setNotificationCaptureEnabled(enabled: Boolean) = Unit
    override fun observeNotificationAllowlist() = flowOf(emptySet<String>())
    override suspend fun setNotificationAllowlist(packages: Set<String>) = Unit
    override fun observeSilentAutomationSaves() = flowOf(false)
    override suspend fun setSilentAutomationSaves(enabled: Boolean) = Unit
    override fun observeInsightRules() = flowOf(InsightRules())
    override suspend fun setInsightRules(rules: InsightRules) = Unit
    override fun observeOnboardingDone() = flowOf(true)
    override suspend fun setOnboardingDone(done: Boolean) = Unit
    override fun observeAutoBackupLastSuccessAt() = flowOf(null)
    override suspend fun setAutoBackupLastSuccessAt(at: Instant?) = Unit
    override fun observeAutoBackupLastFailureAt() = flowOf(null)
    override suspend fun setAutoBackupLastFailureAt(at: Instant?) = Unit
    override fun observeAutoBackupLastFailureReason() = flowOf(null)
    override suspend fun setAutoBackupLastFailureReason(reason: String?) = Unit
}

private class FakeAccounts(
    private val accounts: List<Account> = emptyList(),
) : AccountRepository {
    override fun observeAll(includeArchived: Boolean): Flow<List<Account>> = flowOf(accounts)
    override suspend fun get(id: Long): Account? = accounts.firstOrNull { it.id == id }
    override suspend fun upsert(account: Account): Long = account.id
    override suspend fun archive(id: Long, archived: Boolean) = Unit
}
