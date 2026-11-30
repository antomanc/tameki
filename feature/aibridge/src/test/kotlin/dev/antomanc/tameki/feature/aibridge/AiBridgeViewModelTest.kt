package dev.antomanc.tameki.feature.aibridge

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.exchange.FakeExchangeRates
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.ai.ProblemCode
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.insight.InsightRules
import dev.antomanc.tameki.core.model.recurring.RecurringSuggestionScans
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.DayTotal
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.repository.SettingsRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the preview shows for a paste: every problem on the row it was found in, by pasted position. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AiBridgeViewModelTest {
    private val eur = CurrencyCode("EUR")
    private val clock = Clock.fixed(Instant.parse("2026-11-18T12:00:00Z"), ZoneOffset.UTC)
    private val dispatcher = StandardTestDispatcher()
    private val recurrings = RecordingRecurrings()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = AiBridgeViewModel(
        transactions = NoTransactions,
        recurrings = recurrings,
        accounts = Accounts(listOf(Account(id = 1, name = "Card", currency = eur, type = AccountType.CARD))),
        categories = NoCategories,
        settings = EuroSettings(),
        exchangeRates = FakeExchangeRates(),
        clock = clock,
        appContext = ApplicationProvider.getApplicationContext(),
        suggestionScans = NoScans,
    )

    private fun parsed(json: String, block: suspend (AiBridgeViewModel) -> Unit) = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.prefillPaste(json)
        advanceUntilIdle()
        block(vm)
    }

    @Test
    fun aRejectedSubscriptionAmountStaysOnItsOwnRow() = parsed(
        """{"tameki":1,"subscriptions":[
            {"name":"Netflix","amount":"1.234","cycle":"1 month"},
            {"name":"Spotify","amount":"9.99","cycle":"1 month"}]}""",
    ) { vm ->
        val rows = vm.uiState.value.draftRows
        assertThat(rows.map { it.title }).containsExactly("Netflix", "Spotify").inOrder()
        val netflix = rows[0]
        assertThat(netflix.amount).isNull()
        assertThat(netflix.hasBlockingProblem).isTrue()
        assertThat(netflix.problems.map { it.code }).containsExactly(ProblemCode.AMBIGUOUS_AMOUNT)
        // The next subscription inherits nothing.
        val spotify = rows[1]
        assertThat(spotify.amount?.minor).isEqualTo(999L)
        assertThat(spotify.problems).isEmpty()
        assertThat(vm.uiState.value.importableCount).isEqualTo(1)
    }

    @Test
    fun aLoneRejectedSubscriptionShowsARowWithItsProblem() = parsed(
        """{"tameki":1,"subscriptions":[{"name":"Netflix","amount":"12.3456","cycle":"1 month"}]}""",
    ) { vm ->
        val row = vm.uiState.value.draftRows.single()
        assertThat(row.title).isEqualTo("Netflix")
        assertThat(row.isSubscription).isTrue()
        assertThat(row.problems.map { it.code }).containsExactly(ProblemCode.AMOUNT_TOO_PRECISE)
        assertThat(row.hasBlockingProblem).isTrue()
        assertThat(vm.uiState.value.importableCount).isEqualTo(0)
    }

    @Test
    fun aSubscriptionWithoutAnAmountSaysSoOnce() = parsed(
        """{"tameki":1,"subscriptions":[{"name":"Netflix","cycle":"1 month"}]}""",
    ) { vm ->
        val row = vm.uiState.value.draftRows.single()
        assertThat(row.problems.map { it.code }).containsExactly(ProblemCode.MISSING_AMOUNT)
    }

    @Test
    fun importWritesTheGoodSubscriptionAndSkipsTheRejectedOne() = parsed(
        """{"tameki":1,"subscriptions":[
            {"name":"Netflix","amount":"1.234","cycle":"1 month"},
            {"name":"Spotify","amount":"9.99","cycle":"1 month"}]}""",
    ) { vm ->
        vm.importAll()
        dispatcher.scheduler.advanceUntilIdle()
        assertThat(recurrings.saved.map { it.name }).containsExactly("Spotify")
    }

    @Test
    fun aProblemFollowsItsPastedPositionWhenAnEarlierEntryIsNotAnObject() = parsed(
        """{"tameki":1,"transactions":["oops",{"amount":"5.00","account":"Card","date":"not-a-date"}]}""",
    ) { vm ->
        val row = vm.uiState.value.draftRows.single()
        assertThat(row.problems.map { it.code }).contains(ProblemCode.INVALID_DATE)
    }

    private class RecordingRecurrings : RecurringRepository {
        val saved = mutableListOf<Recurring>()
        override fun observeAll(): Flow<List<Recurring>> = flowOf(saved.toList())
        override suspend fun get(id: Long): Recurring? = null
        override suspend fun upsert(recurring: Recurring): Long {
            saved += recurring
            return saved.size.toLong()
        }
        override suspend fun delete(id: Long) = Unit
    }

    private class Accounts(private val all: List<Account>) : AccountRepository {
        override fun observeAll(includeArchived: Boolean): Flow<List<Account>> = flowOf(all)
        override suspend fun get(id: Long): Account? = all.firstOrNull { it.id == id }
        override suspend fun upsert(account: Account): Long = account.id
        override suspend fun archive(id: Long, archived: Boolean) = Unit
    }

    private object NoCategories : CategoryRepository {
        override fun observeAll(includeArchived: Boolean): Flow<List<Category>> = flowOf(emptyList())
        override suspend fun get(id: Long): Category? = null
        override suspend fun upsert(category: Category): Long = category.id
        override suspend fun archive(id: Long, archived: Boolean) = Unit
        override fun observeMerchantCategoryMemory(): Flow<Map<String, Long>> = flowOf(emptyMap())
        override suspend fun rememberMerchantCategory(merchant: String, categoryId: Long) = Unit
    }

    private object NoTransactions : TransactionRepository {
        override fun observe(filter: TransactionFilter): Flow<List<Transaction>> = flowOf(emptyList())
        override fun observeDayTotals(filter: TransactionFilter): Flow<List<DayTotal>> = flowOf(emptyList())
        override suspend fun get(id: Long): Transaction? = null
        override suspend fun upsert(transaction: Transaction): Long = 1L
        override suspend fun delete(id: Long) = Unit
    }

    private object NoScans : RecurringSuggestionScans {
        override fun onRecurringOpened() = Unit
        override fun onJournalImported() = Unit
    }

    private class EuroSettings : SettingsRepository {
        private val base = MutableStateFlow(CurrencyCode("EUR"))
        override fun observeBaseCurrency(): Flow<CurrencyCode> = base
        override suspend fun setBaseCurrency(currency: CurrencyCode) {
            base.value = currency
        }
        override fun observeTheme(): Flow<String> = flowOf("system")
        override suspend fun setTheme(theme: String) = Unit
        override fun observeDynamicColor(): Flow<Boolean> = flowOf(true)
        override suspend fun setDynamicColor(enabled: Boolean) = Unit
        override fun observeLockEnabled(): Flow<Boolean> = flowOf(false)
        override suspend fun setLockEnabled(enabled: Boolean) = Unit
        override fun observeNotificationCaptureEnabled(): Flow<Boolean> = flowOf(false)
        override suspend fun setNotificationCaptureEnabled(enabled: Boolean) = Unit
        override fun observeNotificationAllowlist(): Flow<Set<String>> = flowOf(emptySet())
        override suspend fun setNotificationAllowlist(packages: Set<String>) = Unit
        override fun observeSilentAutomationSaves(): Flow<Boolean> = flowOf(false)
        override suspend fun setSilentAutomationSaves(enabled: Boolean) = Unit
        override fun observeInsightRules(): Flow<InsightRules> = flowOf(InsightRules())
        override suspend fun setInsightRules(rules: InsightRules) = Unit
        override fun observeOnboardingDone(): Flow<Boolean> = flowOf(true)
        override suspend fun setOnboardingDone(done: Boolean) = Unit
        override fun observeAutoBackupLastSuccessAt(): Flow<Instant?> = flowOf(null)
        override suspend fun setAutoBackupLastSuccessAt(at: Instant?) = Unit
        override fun observeAutoBackupLastFailureAt(): Flow<Instant?> = flowOf(null)
        override suspend fun setAutoBackupLastFailureAt(at: Instant?) = Unit
        override fun observeAutoBackupLastFailureReason(): Flow<String?> = flowOf(null)
        override suspend fun setAutoBackupLastFailureReason(reason: String?) = Unit
    }
}
