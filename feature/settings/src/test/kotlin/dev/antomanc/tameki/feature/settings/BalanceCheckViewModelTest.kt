package dev.antomanc.tameki.feature.settings

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.exchange.FakeExchangeRates
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.DayTotal
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BalanceCheckViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun changingTheDateClearsTheStatementEntryAndReturningDoesNotRestoreIt() = runTest(dispatcher) {
        val today = LocalDate.of(2026, 11, 18)
        val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)
        val eur = CurrencyCode("EUR")
        val account = Account(id = 1, name = "Card", currency = eur, type = AccountType.CARD, archived = true)
        val opening = Transaction(
            kind = TransactionKind.INCOME,
            amount = Money(10_000, eur),
            accountId = account.id,
            occurredAt = today.atStartOfDay(),
            source = TransactionSource.OPENING_BALANCE,
        )
        val accounts = object : AccountRepository {
            override fun observeAll(includeArchived: Boolean) = flowOf(listOf(account).filter { includeArchived })
            override suspend fun get(id: Long) = account.takeIf { it.id == id }
            override suspend fun upsert(account: Account): Long = error("Read-only")
            override suspend fun archive(id: Long, archived: Boolean): Unit = error("Read-only")
        }
        val transactions = object : TransactionRepository {
            override fun observe(filter: TransactionFilter) = flowOf(listOf(opening))
            override fun observeDayTotals(filter: TransactionFilter) = flowOf(emptyList<DayTotal>())
            override suspend fun get(id: Long) = opening.takeIf { it.id == id }
            override suspend fun upsert(transaction: Transaction): Long = error("Read-only")
            override suspend fun delete(id: Long): Unit = error("Read-only")
        }
        val vm = BalanceCheckViewModel(accounts, transactions, clock, FakeExchangeRates())
        vm.uiState.test {
            runCurrent()
            assertThat(expectMostRecentItem().account).isEqualTo(account)
            vm.enterAmount(account.id, today, Money(11_000, eur))
            runCurrent()
            assertThat(expectMostRecentItem().difference).isEqualTo(Money(1_000, eur))

            val earlier = today.minusDays(1)
            vm.selectDate(earlier)
            vm.enterAmount(account.id, today, Money(11_000, eur))
            runCurrent()
            val beforeOpening = expectMostRecentItem()
            assertThat(beforeOpening.date).isEqualTo(earlier)
            assertThat(beforeOpening.actual).isNull()
            assertThat(beforeOpening.difference).isNull()
            assertThat(beforeOpening.calculated?.recordedMovements).isEqualTo(0)

            vm.selectDate(today)
            runCurrent()
            assertThat(expectMostRecentItem().actual).isNull()
        }
    }
    @Test
    fun aForeignMovementWithoutAChargeCountsAtTodaysEstimateAndIsFlagged() = runTest(dispatcher) {
        val today = LocalDate.of(2026, 11, 18)
        val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)
        val eur = CurrencyCode("EUR")
        val usd = CurrencyCode("USD")
        val account = Account(id = 1, name = "Card", currency = eur, type = AccountType.CARD)
        val opening = Transaction(
            id = 1,
            kind = TransactionKind.INCOME,
            amount = Money(10_000, eur),
            accountId = account.id,
            occurredAt = today.minusDays(5).atStartOfDay(),
            source = TransactionSource.OPENING_BALANCE,
        )
        val estimated = Transaction(
            id = 2,
            kind = TransactionKind.EXPENSE,
            amount = Money(1_000, usd),
            accountId = account.id,
            occurredAt = today.atTime(12, 0),
        )
        val charged = estimated.copy(id = 3, chargedAmount = Money(930, eur))
        val rates = FakeExchangeRates().apply { setManualRate(usd, eur, "0.925", today.minusDays(10)) }
        val accounts = object : AccountRepository {
            override fun observeAll(includeArchived: Boolean) = flowOf(listOf(account))
            override suspend fun get(id: Long) = account.takeIf { it.id == id }
            override suspend fun upsert(account: Account): Long = error("Read-only")
            override suspend fun archive(id: Long, archived: Boolean): Unit = error("Read-only")
        }
        fun repository(rows: List<Transaction>) = object : TransactionRepository {
            override fun observe(filter: TransactionFilter) = flowOf(rows)
            override fun observeDayTotals(filter: TransactionFilter) = flowOf(emptyList<DayTotal>())
            override suspend fun get(id: Long) = rows.firstOrNull { it.id == id }
            override suspend fun upsert(transaction: Transaction): Long = error("Read-only")
            override suspend fun delete(id: Long): Unit = error("Read-only")
        }

        // The same €9,25 Today subtracts, not €0; one estimated movement is flagged.
        val withEstimate = BalanceCheckViewModel(accounts, repository(listOf(opening, estimated)), clock, rates)
        withEstimate.uiState.test {
            runCurrent()
            val state = expectMostRecentItem()
            assertThat(state.calculated?.balance).isEqualTo(Money(9_075, eur))
            assertThat(state.calculated?.estimatedMovements).isEqualTo(1)
            assertThat(state.calculated?.excludesOtherCurrencies).isFalse()
            assertThat(state.movements?.accountId).isEqualTo(account.id)
        }

        // An actual charge is exact, so nothing is estimated.
        val withCharge = BalanceCheckViewModel(accounts, repository(listOf(opening, charged)), clock, rates)
        withCharge.uiState.test {
            runCurrent()
            val state = expectMostRecentItem()
            assertThat(state.calculated?.balance).isEqualTo(Money(9_070, eur))
            assertThat(state.calculated?.estimatedMovements).isEqualTo(0)
        }

        // No rate: left out, and the old note applies.
        val withoutRate = BalanceCheckViewModel(accounts, repository(listOf(opening, estimated)), clock, FakeExchangeRates())
        withoutRate.uiState.test {
            runCurrent()
            val state = expectMostRecentItem()
            assertThat(state.calculated?.balance).isEqualTo(Money(10_000, eur))
            assertThat(state.calculated?.excludesOtherCurrencies).isTrue()
            assertThat(state.calculated?.estimatedMovements).isEqualTo(0)
        }
    }
}
