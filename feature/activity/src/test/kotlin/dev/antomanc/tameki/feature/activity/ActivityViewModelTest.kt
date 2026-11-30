package dev.antomanc.tameki.feature.activity

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.exchange.FakeExchangeRates
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.CategoryKind
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.repository.DayTotal
import dev.antomanc.tameki.core.ui.format.TimeOfDay
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Runs under Robolectric: day labels come from the platform's ICU data
 * ([dev.antomanc.tameki.core.ui.format.RelativeDates]), which the plain-JVM android.jar stubs do
 * not implement.
 */
@RunWith(RobolectricTestRunner::class)
class ActivityViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")
    private val jpy = CurrencyCode("JPY")
    private val today = LocalDate.of(2026, 11, 18)
    private val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)

    private fun viewModel(
        transactions: FakeTransactionRepository,
        clock: Clock = this.clock,
        rates: FakeExchangeRates = FakeExchangeRates(),
        accounts: List<Account> = emptyList(),
        savedState: SavedStateHandle = SavedStateHandle(),
    ): ActivityViewModel =
        ActivityViewModel(
            transactions = transactions,
            categories = FakeCategoryRepository(emptyList()),
            accounts = FakeAccountRepository(accounts),
            inbox = FakeInboxRepository(),
            settings = FakeSettingsRepository(eur),
            exchangeRates = rates,
            clock = clock,
            savedState = savedState,
        )

    @Test
    fun `cleared statement filters stay cleared after recreation`() = runTest {
        val savedState = SavedStateHandle()
        val repo = FakeTransactionRepository()
        val vm = viewModel(repo, savedState = savedState)
        vm.restoreStatementWindow(1L, today)
        assertThat(vm.pagingKeys.first().filter.accountId).isEqualTo(1L)
        assertThat(vm.pagingKeys.first().filter.from).isEqualTo(today.minusDays(29))

        vm.applyFilters(ActivityFilters(period = ActivityPeriod.THIS_YEAR))
        val snapshot = savedState.keys().associateWith { savedState.get<Any?>(it) }
        val restored = viewModel(repo, savedState = SavedStateHandle(snapshot))
        restored.restoreStatementWindow(1L, today)

        val restoredFilter = restored.pagingKeys.first().filter
        assertThat(restoredFilter.accountId).isNull()
        assertThat(restoredFilter.from).isEqualTo(today.withDayOfYear(1))
        assertThat(restoredFilter.to).isEqualTo(today)
    }

    @Test
    fun `a filtered transfer identifies both accounts and direction`() = runTest {
        val cash = Account(id = 1, name = "Cash", currency = eur, type = AccountType.CASH, archived = true)
        val bank = Account(id = 2, name = "Bank", currency = eur, type = AccountType.BANK)
        val transfer = Transaction(
            kind = TransactionKind.TRANSFER,
            amount = Money(20_000, eur),
            accountId = cash.id,
            toAccountId = bank.id,
            occurredAt = today.atTime(12, 0),
        )
        suspend fun row(accountId: Long?) = ActivityViewModel.buildItems(
            transactions = listOf(transfer),
            categories = emptyList(),
            accounts = listOf(bank),
            totals = emptyList(),
            today = today,
            base = eur,
            rates = FakeExchangeRates(),
            ledger = listOf(cash, bank),
            accountId = accountId,
        ).filterIsInstance<ActivityListItem.Row>().single()
        assertThat(row(bank.id).accountTransfer).isEqualTo(AccountTransfer(cash, bank, incoming = true))
        assertThat(row(cash.id).accountTransfer).isEqualTo(AccountTransfer(cash, bank, incoming = false))
        assertThat(row(null).accountTransfer).isNull()
    }

    /** A clock the test moves by hand: the midnight rollover is a fact about time, not the device. */
    private class MutableClock(var local: LocalDateTime) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = local.toInstant(ZoneOffset.UTC)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a period preset keeps its meaning after midnight`() = runTest {
        val clock = MutableClock(LocalDateTime.of(2026, 11, 30, 23, 40))
        val vm = viewModel(FakeTransactionRepository(), clock)
        val keys = mutableListOf<ActivityViewModel.PagingKey>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.pagingKeys.collect { keys += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.applyFilters(ActivityFilters(period = ActivityPeriod.THIS_MONTH))
        advanceUntilIdle()
        assertThat(keys.last().day).isEqualTo(LocalDate.of(2026, 11, 30))
        assertThat(keys.last().filter.from).isEqualTo(LocalDate.of(2026, 11, 1))
        assertThat(keys.last().filter.to).isEqualTo(LocalDate.of(2026, 11, 30))

        // Midnight passes while the filter still says "this month".
        clock.local = LocalDateTime.of(2026, 12, 1, 8, 0)
        vm.refreshToday()
        advanceUntilIdle()

        // The chip is still selected and the query follows the clock: December, not yesterday.
        // Before the preset was stored, the chip deselected while the repository kept cutting at
        // 30 November, so the list looked correctly empty and was simply wrong.
        assertThat(vm.uiState.value.filters.period).isEqualTo(ActivityPeriod.THIS_MONTH)
        assertThat(keys.last().day).isEqualTo(LocalDate.of(2026, 12, 1))
        assertThat(keys.last().filter.from).isEqualTo(LocalDate.of(2026, 12, 1))
        assertThat(keys.last().filter.to).isEqualTo(LocalDate.of(2026, 12, 1))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun categoryFilterFromAnotherScreenIsApplied() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf())
        val vm = viewModel(transactions)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setCategoryFilter(7L)
        advanceUntilIdle()

        assertThat(vm.uiState.value.filters.categoryId).isEqualTo(7L)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun acknowledgeDeleteZeroesTheEventSoItCannotReplayAndDropsUndo() = runTest {
        val transactions = FakeTransactionRepository(
            mutableMapOf(
                7L to Transaction(
                    id = 7L,
                    kind = TransactionKind.EXPENSE,
                    amount = Money(1_000, eur),
                    accountId = 1L,
                    occurredAt = today.atTime(9, 0),
                ),
            ),
        )
        val vm = viewModel(transactions)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.delete(7L)
        advanceUntilIdle()
        assertThat(transactions.contains(7L)).isFalse()
        val token = checkNotNull(vm.uiState.value.notice).token
        assertThat(vm.uiState.value.notice).isInstanceOf(ActivityNotice.Deleted::class.java)

        // The snackbar was shown and let go: the event must not replay on a tab return or a
        // rotation, and no stale row may come back through a later Undo.
        vm.acknowledgeNotice(token)
        advanceUntilIdle()
        assertThat(vm.uiState.value.notice).isNull()

        vm.undo(token)
        advanceUntilIdle()
        assertThat(transactions.contains(7L)).isFalse()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun undoDeleteBeforeAcknowledgeRestoresTheRow() = runTest {
        val stored = mutableMapOf(
            7L to Transaction(
                id = 7L,
                kind = TransactionKind.EXPENSE,
                amount = Money(1_000, eur),
                accountId = 1L,
                occurredAt = today.atTime(9, 0),
            ),
        )
        val transactions = FakeTransactionRepository(stored)
        val vm = viewModel(transactions)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.delete(7L)
        advanceUntilIdle()
        val token = checkNotNull(vm.uiState.value.notice).token
        vm.undo(token)
        vm.acknowledgeNotice(token)
        advanceUntilIdle()

        assertThat(transactions.contains(7L)).isTrue()
        assertThat(vm.uiState.value.notice).isNull()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a merchant edit refreshes the pager key even when day totals do not change`() = runTest {
        val stored = Transaction(
            id = 7L,
            kind = TransactionKind.EXPENSE,
            amount = Money(1_000, eur),
            accountId = 1L,
            merchant = "Esselunga",
            occurredAt = today.atTime(9, 0),
        )
        val transactions = FakeTransactionRepository(mutableMapOf(7L to stored))
        val vm = viewModel(transactions)
        val keys = mutableListOf<ActivityViewModel.PagingKey>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.pagingKeys.collect { keys += it }
        }
        advanceUntilIdle()
        assertThat(keys.map { key -> key.transactions.single().merchant })
            .containsExactly("Esselunga")

        // Same amount and day: filters and day totals are identical, so a key made only of those
        // left the one-shot PagingSource holding the old title. The rows are now part of the key.
        transactions.upsert(stored.copy(merchant = "Esselunga Market"))
        advanceUntilIdle()

        assertThat(keys).hasSize(2)
        assertThat(keys.last().transactions.single().merchant).isEqualTo("Esselunga Market")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a rate landing later rebuilds the pager so day totals convert`() = runTest {
        val usd = CurrencyCode("USD")
        val stored = Transaction(
            id = 9L,
            kind = TransactionKind.EXPENSE,
            amount = Money(1_000, usd),
            accountId = 1L,
            merchant = "Steam",
            occurredAt = today.atTime(9, 0),
        )
        val rates = FakeExchangeRates()
        val vm = viewModel(FakeTransactionRepository(mutableMapOf(9L to stored)), rates = rates)
        val keys = mutableListOf<ActivityViewModel.PagingKey>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.pagingKeys.collect { keys += it }
        }
        advanceUntilIdle()
        val before = keys.size

        // Rates live outside the transactions table: without the revision in the key, the pager
        // kept the "not converted" header after the download finished.
        rates.setManualRate(eur, usd, "1.25", today)
        advanceUntilIdle()

        assertThat(keys.size).isGreaterThan(before)
        assertThat(keys.last().ratesRevision).isGreaterThan(keys[before - 1].ratesRevision)
    }

    @Test
    fun buildItemsGroupsByDayWithHeaders() = runTest {
        val cats = listOf(Category(1, "Alimentari", CategoryKind.EXPENSE, "groceries", 1))
        val accounts = listOf(Account(1, "Carta", eur, AccountType.CARD))
        val txs = listOf(
            Transaction(
                id = 1,
                kind = TransactionKind.EXPENSE,
                amount = Money(1000, eur),
                accountId = 1,
                categoryId = 1,
                merchant = "Esselunga",
                occurredAt = LocalDateTime.of(2026, 11, 18, 10, 0),
            ),
            Transaction(
                id = 2,
                kind = TransactionKind.EXPENSE,
                amount = Money(250, eur),
                accountId = 1,
                categoryId = 1,
                merchant = "Bar",
                occurredAt = LocalDateTime.of(2026, 11, 17, 9, 0),
            ),
        )
        val items = ActivityViewModel.buildItems(
            transactions = txs,
            categories = cats,
            accounts = accounts,
            totals = listOf(
                DayTotal(today, eur, Money(1000, eur), Money.zero(eur)),
                DayTotal(today.minusDays(1), eur, Money(250, eur), Money.zero(eur)),
            ),
            today = today,
            base = eur,
            rates = FakeExchangeRates(),
            locale = Locale.ITALIAN,
        )
        assertThat(items.filterIsInstance<ActivityListItem.Header>()).hasSize(2)
        assertThat(items.filterIsInstance<ActivityListItem.Row>()).hasSize(2)
        assertThat(items.filterIsInstance<ActivityListItem.Header>().map { it.label })
            .containsExactly("Oggi", "Ieri")
            .inOrder()
        // Rows show an expense as "−" and income as "+": the header follows the same sign.
        assertThat((items.first() as ActivityListItem.Header).net).isEqualTo(Money(-1000, eur))
    }

    @Test
    fun buildItemsHeaderAddsIncomeAndSubtractsExpense() = runTest {
        val items = ActivityViewModel.buildItems(
            transactions = listOf(
                Transaction(
                    id = 1,
                    kind = TransactionKind.EXPENSE,
                    amount = Money(1000, eur),
                    accountId = 1,
                    occurredAt = LocalDateTime.of(2026, 11, 18, 10, 0),
                ),
                Transaction(
                    id = 2,
                    kind = TransactionKind.INCOME,
                    amount = Money(2500, eur),
                    accountId = 1,
                    occurredAt = LocalDateTime.of(2026, 11, 18, 11, 0),
                ),
            ),
            categories = emptyList(),
            accounts = emptyList(),
            totals = listOf(
                DayTotal(today, eur, Money(1000, eur), Money(2500, eur)),
            ),
            today = today,
            base = eur,
            rates = FakeExchangeRates(),
            locale = Locale.ITALIAN,
        )
        assertThat((items.first() as ActivityListItem.Header).net).isEqualTo(Money(1500, eur))
    }

    @Test
    fun buildItemsFallsBackToCategoryAccountNoteThenTime() = runTest {
        val cats = listOf(Category(1, "Alimentari", CategoryKind.EXPENSE, "groceries", 1))
        val accounts = listOf(Account(1, "Carta", eur, AccountType.CARD))
        suspend fun titleOf(transaction: Transaction): String = ActivityViewModel.buildItems(
            transactions = listOf(transaction),
            categories = cats,
            accounts = accounts,
            totals = emptyList(),
            today = today,
            base = eur,
            rates = FakeExchangeRates(),
            locale = Locale.ITALIAN,
        ).filterIsInstance<ActivityListItem.Row>().single().title

        val anonymous = Transaction(
            id = 1,
            kind = TransactionKind.EXPENSE,
            amount = Money(1000, eur),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 11, 18, 9, 5),
        )
        // No merchant: the category still names the row, and it beats the account.
        assertThat(titleOf(anonymous.copy(categoryId = 1))).isEqualTo("Alimentari")
        // Without a category the account comes next, before the note.
        assertThat(titleOf(anonymous.copy(note = "Caffè"))).isEqualTo("Carta")
        // ...and a row with no known category, account, note or merchant shows its time,
        // never a bare dash.
        val bare = ActivityViewModel.buildItems(
            transactions = listOf(anonymous.copy(accountId = 99)),
            categories = cats,
            accounts = accounts,
            totals = emptyList(),
            today = today,
            base = eur,
            rates = FakeExchangeRates(),
            locale = Locale.ITALIAN,
        ).filterIsInstance<ActivityListItem.Row>().single()
        assertThat(bare.title).isNotEmpty()
        assertThat(bare.title).isNotEqualTo("—")
    }

    @Test
    fun buildItemsConvertsForeignDayTotalsAndKeepsUnconverted() = runTest {
        val rates = FakeExchangeRates()
        rates.setManualRate(usd, eur, "0.9", today)
        val header = ActivityViewModel.buildItems(
            transactions = listOf(
                Transaction(
                    id = 1,
                    kind = TransactionKind.EXPENSE,
                    amount = Money(1000, eur),
                    accountId = 1,
                    occurredAt = LocalDateTime.of(2026, 11, 18, 10, 0),
                ),
            ),
            categories = emptyList(),
            accounts = listOf(Account(1, "Cash", eur, AccountType.CASH)),
            totals = listOf(
                DayTotal(today, eur, Money(1000, eur), Money.zero(eur)),
                DayTotal(today, usd, Money(1250, usd), Money.zero(usd)),
                DayTotal(today, jpy, Money(500, jpy), Money.zero(jpy)),
            ),
            today = today,
            base = eur,
            rates = rates,
            locale = Locale.ITALIAN,
        ).filterIsInstance<ActivityListItem.Header>().single()
        // 10,00 EUR + 12,50 USD × 0,9 = 10,00 + 11,25 = 21,25 spent, so the net is negative.
        assertThat(header.net).isEqualTo(Money(-2125, eur))
        // The day's net is negative (spending), so the unconverted line keeps that sign too.
        assertThat(header.unconverted).containsExactly(Money(-500, jpy))
    }

    @Test
    fun rowMetaCarriesAccountAndTime() = runTest {
        val accounts = listOf(Account(1, "Carta", eur, AccountType.CARD))
        val tx = Transaction(
            id = 1,
            kind = TransactionKind.EXPENSE,
            amount = Money(1000, eur),
            accountId = 1,
            merchant = "Esselunga",
            occurredAt = LocalDateTime.of(2026, 11, 18, 18, 42),
        )
        val row = ActivityViewModel.buildItems(
            transactions = listOf(tx),
            categories = emptyList(),
            accounts = accounts,
            totals = emptyList(),
            today = today,
            base = eur,
            rates = FakeExchangeRates(),
            locale = Locale.ITALIAN,
        ).filterIsInstance<ActivityListItem.Row>().single()
        assertThat(row.meta).isEqualTo("Carta · ${TimeOfDay.short(tx.occurredAt, Locale.ITALIAN)}")
    }

    @Test
    fun aLinkedRefundRowNamesTheExpenseItGivesBack() = runTest {
        val coat = Transaction(
            id = 41,
            kind = TransactionKind.EXPENSE,
            amount = Money(8000, eur),
            accountId = 1,
            merchant = "Zalando",
            occurredAt = LocalDateTime.of(2026, 10, 5, 12, 0),
        )
        val refund = Transaction(
            id = 50,
            kind = TransactionKind.INCOME,
            amount = Money(3000, eur),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 11, 18, 9, 0),
            refundOf = 41,
        )
        val gone = refund.copy(id = 51, refundOf = 7)
        val plain = refund.copy(id = 52, refundOf = null)
        val rows = ActivityViewModel.buildItems(
            transactions = listOf(refund, gone, plain),
            categories = emptyList(),
            accounts = listOf(Account(1, "Carta", eur, AccountType.CARD)),
            totals = emptyList(),
            today = today,
            base = eur,
            rates = FakeExchangeRates(),
            locale = Locale.ITALIAN,
            refundTargets = mapOf(41L to coat),
        ).filterIsInstance<ActivityListItem.Row>().associateBy { it.transaction.id }
        assertThat(rows.getValue(50).refund).isEqualTo(dev.antomanc.tameki.core.ui.components.RefundBadge("Zalando"))
        // The expense is gone: still a refund, just without a name.
        assertThat(rows.getValue(51).refund).isEqualTo(dev.antomanc.tameki.core.ui.components.RefundBadge(null))
        assertThat(rows.getValue(52).refund).isNull()
    }

    private val repeatedCapture = InboxItem(
        id = 5,
        draft = TransactionDraft(
            kind = TransactionKind.EXPENSE,
            amount = Money(1250, eur),
            merchant = "BAR CENTRALE SRL",
            occurredAt = LocalDateTime.of(2026, 11, 18, 9, 0),
        ),
        origin = TransactionSource.NOTIFICATION,
        rawText = "Pagamento 12,50 EUR",
        receivedAt = Instant.parse("2026-11-18T08:00:00Z"),
    )

    private val typedByHand = Transaction(
        id = 1,
        kind = TransactionKind.EXPENSE,
        amount = Money(1250, eur),
        accountId = 1,
        merchant = "Bar Centrale",
        occurredAt = LocalDateTime.of(2026, 11, 18, 8, 40),
    )

    private fun duplicateViewModel(transactions: FakeTransactionRepository, inbox: FakeInboxRepository) =
        ActivityViewModel(
            transactions = transactions,
            categories = FakeCategoryRepository(emptyList()),
            accounts = FakeAccountRepository(listOf(Account(1, "Carta", eur, AccountType.CARD))),
            inbox = inbox,
            settings = FakeSettingsRepository(eur),
            exchangeRates = FakeExchangeRates(),
            clock = clock,
        )

    @Test
    fun `a one-tap confirm that repeats a recorded movement asks and books nothing`() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(1L to typedByHand))
        val inbox = FakeInboxRepository(listOf(repeatedCapture))
        val vm = duplicateViewModel(transactions, inbox)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        assertThat(vm.confirmInbox(repeatedCapture)).isTrue()
        advanceUntilIdle()

        val prompt = checkNotNull(vm.uiState.value.duplicate)
        assertThat(prompt.inboxItemId).isEqualTo(5L)
        assertThat(prompt.matchId).isEqualTo(1L)
        assertThat(transactions.contains(2)).isFalse()
        assertThat(inbox.statuses[5]).isNull()
        assertThat(vm.uiState.value.inbox.single().confirming).isFalse()

        vm.alreadyRecorded()
        advanceUntilIdle()

        assertThat(vm.uiState.value.duplicate).isNull()
        assertThat(inbox.statuses[5]).isEqualTo(InboxStatus.DISMISSED)
        assertThat(inbox.get(5)?.transactionId).isEqualTo(1L)
        assertThat(transactions.contains(2)).isFalse()
    }

    @Test
    fun `record anyway books the capture and ties it to the new movement`() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(1L to typedByHand))
        val inbox = FakeInboxRepository(listOf(repeatedCapture))
        val vm = duplicateViewModel(transactions, inbox)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()
        vm.confirmInbox(repeatedCapture)
        advanceUntilIdle()

        vm.recordAnyway()
        advanceUntilIdle()

        assertThat(vm.uiState.value.duplicate).isNull()
        assertThat(inbox.statuses[5]).isEqualTo(InboxStatus.ACCEPTED)
        assertThat(transactions.get(2)?.merchant).isEqualTo("BAR CENTRALE SRL")
        assertThat(inbox.get(5)?.transactionId).isEqualTo(2L)
        assertThat(vm.uiState.value.notice).isInstanceOf(ActivityNotice.InboxAccepted::class.java)
    }

    @Test
    fun `a movement already tied to another capture is not offered`() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(1L to typedByHand))
        val earlier = repeatedCapture.copy(id = 4, status = InboxStatus.ACCEPTED, transactionId = 1L)
        val inbox = FakeInboxRepository(listOf(earlier, repeatedCapture))
        val vm = duplicateViewModel(transactions, inbox)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.confirmInbox(repeatedCapture)
        advanceUntilIdle()

        assertThat(vm.uiState.value.duplicate).isNull()
        assertThat(inbox.statuses[5]).isEqualTo(InboxStatus.ACCEPTED)
    }

    @Test
    fun `an inbox amount is confirmed in one tap and undo restores it`() = runTest {
        val item = InboxItem(
            id = 5,
            draft = TransactionDraft(
                kind = TransactionKind.EXPENSE,
                amount = Money(1250, eur),
                merchant = "Bar Centrale",
                categoryHint = "coffee",
                occurredAt = LocalDateTime.of(2026, 11, 18, 9, 0),
            ),
            origin = TransactionSource.NOTIFICATION,
            rawText = "Pagamento 12,50 EUR",
            receivedAt = Instant.parse("2026-11-18T08:00:00Z"),
        )
        val transactions = FakeTransactionRepository()
        val inbox = FakeInboxRepository(listOf(item))
        val vm = ActivityViewModel(
            transactions = transactions,
            categories = FakeCategoryRepository(
                listOf(Category(3, "Caffè", CategoryKind.EXPENSE, "coffee", 1)),
            ),
            accounts = FakeAccountRepository(listOf(Account(1, "Carta", eur, AccountType.CARD))),
            inbox = inbox,
            settings = FakeSettingsRepository(eur),
            exchangeRates = FakeExchangeRates(),
            clock = clock,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()
        assertThat(vm.confirmInbox(item)).isTrue()
        // A second tap while the first is being written is the same confirm, not a second booking.
        assertThat(vm.confirmInbox(item)).isTrue()
        advanceUntilIdle()
        assertThat(inbox.statuses[5]).isEqualTo(InboxStatus.ACCEPTED)
        assertThat(transactions.contains(2)).isFalse()
        val booked = transactions.get(1)
        assertThat(booked?.amount).isEqualTo(Money(1250, eur))
        assertThat(booked?.accountId).isEqualTo(1)
        // The hint names the category the capture already knew: no guessing by layout.
        assertThat(booked?.categoryId).isEqualTo(3)
        assertThat(booked?.source).isEqualTo(TransactionSource.NOTIFICATION)

        vm.undo(checkNotNull(vm.uiState.value.notice).token)
        advanceUntilIdle()
        assertThat(inbox.statuses[5]).isEqualTo(InboxStatus.PENDING)
        assertThat(transactions.contains(1)).isFalse()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun brokenTransfersAreCountedFlaggedAndListedForAFix() = runTest {
        val ledger = listOf(
            Account(1, "Card", eur, AccountType.CARD),
            Account(2, "Bank", eur, AccountType.BANK),
            Account(3, "Dollars", usd, AccountType.BANK),
        )
        fun transfer(id: Long, to: Long?) = Transaction(
            id = id,
            kind = TransactionKind.TRANSFER,
            amount = Money(5_000, eur),
            accountId = 1L,
            toAccountId = to,
            occurredAt = today.atTime(9, id.toInt()),
        )
        val expense = Transaction(
            id = 9L,
            kind = TransactionKind.EXPENSE,
            amount = Money(1_000, eur),
            accountId = 1L,
            occurredAt = today.atTime(10, 0),
        )
        val transactions = FakeTransactionRepository(
            mutableMapOf(
                1L to transfer(1, 2),
                2L to transfer(2, null),
                3L to transfer(3, 1),
                4L to transfer(4, 3),
                9L to expense,
            ),
            ledger = ledger,
        )
        val vm = viewModel(transactions, accounts = ledger)
        val keys = mutableListOf<ActivityViewModel.PagingKey>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.pagingKeys.collect { keys += it } }
        advanceUntilIdle()

        assertThat(vm.uiState.value.transfersToFix).isEqualTo(3)
        assertThat(keys.last().transactions).hasSize(5)

        vm.applyFilters(vm.uiState.value.filters.copy(categoryId = 4L).showingTransfersToFix())
        advanceUntilIdle()
        assertThat(vm.uiState.value.filters.transfersToFix).isTrue()
        assertThat(vm.uiState.value.filters.categoryId).isNull()
        assertThat(keys.last().transactions.map { it.id }).containsExactly(2L, 3L, 4L)

        // Fixing one (a valid destination) drops it from the count and from the list.
        transactions.upsert(transfer(2, 2))
        advanceUntilIdle()
        assertThat(vm.uiState.value.transfersToFix).isEqualTo(2)
        assertThat(keys.last().transactions.map { it.id }).containsExactly(3L, 4L)

        // Clearing the facets leaves the fix list.
        vm.applyFilters(vm.uiState.value.filters.clearedSheetFacets())
        advanceUntilIdle()
        assertThat(keys.last().transactions).hasSize(5)
    }

    @Test
    fun rowsCarryTheirTransferProblem() = runTest {
        val ledger = listOf(Account(1, "Card", eur, AccountType.CARD), Account(2, "Bank", eur, AccountType.BANK))
        val ok = Transaction(
            id = 1L,
            kind = TransactionKind.TRANSFER,
            amount = Money(5_000, eur),
            accountId = 1L,
            toAccountId = 2L,
            occurredAt = today.atTime(9, 0),
        )
        val rows = ActivityViewModel.buildItems(
            transactions = listOf(ok, ok.copy(id = 2L, toAccountId = null)),
            categories = emptyList(),
            accounts = ledger,
            totals = emptyList(),
            today = today,
            base = eur,
            rates = FakeExchangeRates(),
            locale = Locale.ENGLISH,
        ).filterIsInstance<ActivityListItem.Row>().associateBy { it.transaction.id }
        assertThat(rows.getValue(1L).transferProblem).isNull()
        assertThat(rows.getValue(2L).transferProblem)
            .isEqualTo(dev.antomanc.tameki.core.model.entity.TransferProblem.NoDestination)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun theFixListIgnoresThePeriodAndItsHeadersCarryNoAmount() = runTest {
        val ledger = listOf(Account(1, "Card", eur, AccountType.CARD))
        val old = Transaction(
            id = 1L,
            kind = TransactionKind.TRANSFER,
            amount = Money(5_000, eur),
            accountId = 1L,
            occurredAt = LocalDateTime.of(2025, 3, 2, 9, 0),
        )
        val transactions = FakeTransactionRepository(mutableMapOf(1L to old), ledger = ledger)
        val vm = viewModel(transactions, accounts = ledger)
        val keys = mutableListOf<ActivityViewModel.PagingKey>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.pagingKeys.collect { keys += it } }
        advanceUntilIdle()

        // A period picked inside the fix list (or left from before) narrows nothing.
        vm.applyFilters(ActivityFilters(transfersToFix = true, period = ActivityPeriod.THIS_MONTH))
        advanceUntilIdle()
        val filter = transactions.filters.last()
        assertThat(filter.transfersToFix).isTrue()
        assertThat(filter.from).isNull()
        assertThat(filter.to).isNull()
        assertThat(vm.uiState.value.filters.hasPeriod).isFalse()
        assertThat(keys.last().transactions.map { it.id }).containsExactly(1L)

        val header = ActivityViewModel.buildItems(
            transactions = keys.last().transactions,
            categories = emptyList(),
            accounts = ledger,
            totals = emptyList(),
            today = today,
            base = eur,
            rates = FakeExchangeRates(),
            locale = Locale.ENGLISH,
            dayAmounts = false,
        ).first() as ActivityListItem.Header
        assertThat(header.net).isNull()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun inAppAcceptBooksAValidTransferAndSendsAnInvalidOneToReview() = runTest {
        fun item(id: Long, to: String?) = InboxItem(
            id = id,
            draft = TransactionDraft(
                kind = TransactionKind.TRANSFER,
                amount = Money(5_000, eur),
                accountHint = "Card",
                toAccountHint = to,
                categoryHint = "coffee",
            ),
            origin = TransactionSource.NOTIFICATION,
            rawText = "Giroconto 50,00 EUR",
            receivedAt = Instant.parse("2026-11-18T08:00:00Z"),
        )
        val valid = item(5, "Bank")
        val invalid = item(6, "Dollars")
        val transactions = FakeTransactionRepository()
        val inbox = FakeInboxRepository(listOf(valid, invalid))
        val vm = ActivityViewModel(
            transactions = transactions,
            categories = FakeCategoryRepository(listOf(Category(3, "Caffè", CategoryKind.EXPENSE, "coffee", 1))),
            accounts = FakeAccountRepository(
                listOf(
                    Account(1, "Card", eur, AccountType.CARD),
                    Account(2, "Bank", eur, AccountType.BANK),
                    Account(3, "Dollars", usd, AccountType.BANK),
                ),
            ),
            inbox = inbox,
            settings = FakeSettingsRepository(eur),
            exchangeRates = FakeExchangeRates(),
            clock = clock,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        assertThat(vm.confirmInbox(valid)).isTrue()
        advanceUntilIdle()
        val booked = transactions.get(1)
        assertThat(booked?.accountId).isEqualTo(1L)
        assertThat(booked?.toAccountId).isEqualTo(2L)
        assertThat(booked?.categoryId).isNull()
        assertThat(inbox.statuses[5]).isEqualTo(InboxStatus.ACCEPTED)

        // False makes the screen open the review sheet, which names the problem.
        assertThat(vm.confirmInbox(invalid)).isFalse()
        advanceUntilIdle()
        assertThat(inbox.statuses[6]).isNull()
        assertThat(transactions.contains(2)).isFalse()
    }
}
