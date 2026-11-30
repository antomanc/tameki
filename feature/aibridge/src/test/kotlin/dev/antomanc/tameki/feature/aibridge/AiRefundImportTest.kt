package dev.antomanc.tameki.feature.aibridge

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.exchange.FakeExchangeRates
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.CategoryKind
import dev.antomanc.tameki.core.model.entity.Split
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.repository.DayTotal
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The AI import keeps only links among rows it writes; the month review credits foreign refunds. */
class AiRefundImportTest {
    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val accounts = listOf(Account(id = 1, name = "Card", currency = eur, type = AccountType.CARD))

    private fun draft(kind: TransactionKind, minor: Long, ref: String, refundOf: String? = null, account: String = "Card") =
        TransactionDraft(
            kind = kind,
            amount = Money(minor, eur),
            merchant = "Zalando",
            occurredAt = LocalDateTime.of(2026, 11, if (kind == TransactionKind.EXPENSE) 2 else 10, 12, 0),
            accountHint = account,
            ref = ref,
            refundOfRef = refundOf,
        )

    private fun resolve(vararg drafts: TransactionDraft) = drafts.mapIndexed { i, d ->
        AiDraftMapper.resolveTransaction(d, emptyList(), accounts, path = "transactions[$i]")
    }

    @Test
    fun aRefundWhoseExpenseRowIsSkippedIsWarnedOnItsRow() {
        val rows = resolve(
            draft(TransactionKind.EXPENSE, 8_000, ref = "a", account = "Wallet"), // unknown account: skipped
            draft(TransactionKind.INCOME, 3_000, ref = "b", refundOf = "a"),
        )
        val plan = AiDraftMapper.importPlan(rows, clock)
        assertThat(plan.rows[0]).isNull()
        assertThat(plan.links.targets).isEmpty()
        assertThat(plan.droppedLinks).containsExactly(1, "a")
    }

    @Test
    fun aRefundWhoseExpenseIsWrittenKeepsItsLink() {
        val rows = resolve(
            draft(TransactionKind.INCOME, 3_000, ref = "b", refundOf = "a"),
            draft(TransactionKind.EXPENSE, 8_000, ref = "a"),
        )
        val plan = AiDraftMapper.importPlan(rows, clock)
        assertThat(plan.links.targets).containsExactly(0, 1)
        assertThat(plan.droppedLinks).isEmpty()
    }

    private class Repo(rows: List<Transaction>) : TransactionRepository {
        private val items = MutableStateFlow(rows)
        override fun observe(filter: TransactionFilter): Flow<List<Transaction>> = items.map { list ->
            list.filter {
                val d = it.occurredAt.toLocalDate()
                (filter.from == null || !d.isBefore(filter.from)) && (filter.to == null || !d.isAfter(filter.to))
            }
        }
        override fun observeDayTotals(filter: TransactionFilter): Flow<List<DayTotal>> = flowOf(emptyList())
        override suspend fun get(id: Long): Transaction? = items.value.firstOrNull { it.id == id }
        override suspend fun upsert(transaction: Transaction): Long = transaction.id
        override suspend fun delete(id: Long) = Unit
    }

    @Test
    fun theMonthReviewCreditsAForeignRefundLikeToday() = runTest {
        // Bought in October in dollars, refunded in November in dollars.
        val purchase = Transaction(
            id = 1,
            kind = TransactionKind.EXPENSE,
            amount = Money(8_000, usd),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 10, 20, 12, 0),
        )
        val refund = Transaction(
            id = 2,
            kind = TransactionKind.INCOME,
            amount = Money(8_000, usd),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 11, 2, 12, 0),
            refundOf = 1,
        )
        val spent = Transaction(
            id = 3,
            kind = TransactionKind.EXPENSE,
            amount = Money(1_000, usd),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 11, 5, 12, 0),
        )
        val rates = FakeExchangeRates().apply { setManualRate(usd, eur, "0.9", LocalDate.of(2026, 10, 1)) }
        val today = LocalDate.of(2026, 11, 20)

        val input = MonthReviewInput.load(Repo(listOf(purchase, refund, spent)), rates, eur, today)
        val summary = MonthSummaryBuilder.build(
            month = YearMonth.from(today),
            base = eur,
            transactions = input.transactions,
            categories = emptyList(),
            recurrings = emptyList(),
            refunds = input.refunds,
        )

        assertThat(summary.totalRefunds).isEqualTo(Money(7_200, eur))
        assertThat(summary.totalExpenses).isEqualTo(Money(900, eur))
        assertThat(summary.totalIncome).isEqualTo(Money(0, eur))
    }
    @Test
    fun theMonthReviewSplitsAChargedPurchaseAcrossItsCategories() = runTest {
        // $10 charged €9,30, split 25/75: the total and the categories both read the €9,30.
        val purchase = Transaction(
            id = 1,
            kind = TransactionKind.EXPENSE,
            amount = Money(1_000, usd),
            chargedAmount = Money(930, eur),
            accountId = 1,
            categoryId = 1,
            splits = listOf(Split(1, Money(250, usd)), Split(2, Money(750, usd))),
            occurredAt = LocalDateTime.of(2026, 11, 5, 12, 0),
        )
        val today = LocalDate.of(2026, 11, 20)
        val input = MonthReviewInput.load(Repo(listOf(purchase)), FakeExchangeRates(), eur, today)
        val summary = MonthSummaryBuilder.build(
            month = YearMonth.from(today),
            base = eur,
            transactions = input.transactions,
            categories = listOf(
                Category(1, "Books", CategoryKind.EXPENSE, "books", 1),
                Category(2, "Gifts", CategoryKind.EXPENSE, "gifts", 2),
            ),
            recurrings = emptyList(),
            refunds = input.refunds,
        )
        assertThat(summary.totalExpenses).isEqualTo(Money(930, eur))
        assertThat(summary.byCategory).containsExactly("Gifts" to Money(697, eur), "Books" to Money(233, eur)).inOrder()
    }

    @Test
    fun aSplitPurchaseWithoutAHeadlineCategoryStillReachesItsCategories() {
        val purchase = Transaction(
            id = 1,
            kind = TransactionKind.EXPENSE,
            amount = Money(1_000, eur),
            accountId = 1,
            splits = listOf(Split(1, Money(400, eur)), Split(2, Money(600, eur))),
            occurredAt = LocalDateTime.of(2026, 11, 5, 12, 0),
        )
        val summary = MonthSummaryBuilder.build(
            month = YearMonth.of(2026, 11),
            base = eur,
            transactions = listOf(purchase),
            categories = listOf(
                Category(1, "Books", CategoryKind.EXPENSE, "books", 1),
                Category(2, "Gifts", CategoryKind.EXPENSE, "gifts", 2),
            ),
            recurrings = emptyList(),
        )
        assertThat(summary.byCategory).containsExactly("Gifts" to Money(600, eur), "Books" to Money(400, eur)).inOrder()
    }
}
