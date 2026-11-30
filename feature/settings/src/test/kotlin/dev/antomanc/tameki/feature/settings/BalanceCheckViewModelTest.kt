package dev.antomanc.tameki.feature.settings

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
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
        val vm = BalanceCheckViewModel(accounts, transactions, clock)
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
}
