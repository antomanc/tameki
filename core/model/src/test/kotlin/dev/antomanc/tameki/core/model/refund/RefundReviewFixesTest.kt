package dev.antomanc.tameki.core.model.refund

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.budget.BudgetRefunds
import dev.antomanc.tameki.core.model.entity.Split
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.money.creditsToBase
import dev.antomanc.tameki.core.model.money.transactionToBaseOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The ledger and the write rule after review: dates both ways, cut-off, split balances, FX splits. */
class RefundReviewFixesTest {
    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")

    private fun expense(
        id: Long,
        minor: Long,
        day: LocalDate = LocalDate.of(2026, 10, 5),
        currency: CurrencyCode = eur,
        splits: List<Split> = emptyList(),
    ) = Transaction(
        id = id,
        kind = TransactionKind.EXPENSE,
        amount = Money(minor, currency),
        accountId = 1,
        categoryId = 7,
        splits = splits,
        merchant = "Zalando",
        occurredAt = day.atTime(12, 0),
    )

    private fun refund(id: Long, minor: Long, of: Long?, day: LocalDate = LocalDate.of(2026, 11, 20), currency: CurrencyCode = eur) =
        Transaction(
            id = id,
            kind = TransactionKind.INCOME,
            amount = Money(minor, currency),
            accountId = 1,
            occurredAt = day.atTime(9, 0),
            refundOf = of,
        )

    @Test
    fun aRefundDatedBeforeItsExpenseGivesNothingBack() {
        val journal = listOf(expense(1, 8_000, day = LocalDate.of(2026, 11, 25)), refund(2, 8_000, of = 1))
        assertThat(RefundLedger.credits(journal)).isEmpty()
    }

    @Test
    fun aRefundAfterTheCutOffIsNotCreditedYet() {
        val journal = listOf(expense(1, 8_000), refund(2, 8_000, of = 1, day = LocalDate.of(2026, 11, 28)))
        assertThat(RefundLedger.credits(journal, asOf = LocalDate.of(2026, 11, 27))).isEmpty()
        val onTheDay = RefundLedger.credits(journal, asOf = LocalDate.of(2026, 11, 28)).single()
        assertThat(onTheDay.closesExpense).isTrue()
    }

    @Test
    fun repeatedCentRefundsFollowWhatEachSplitHasLeft() {
        val splits = listOf(Split(10, Money(1, eur)), Split(20, Money(1, eur)))
        val journal = listOf(
            expense(1, 2, splits = splits),
            refund(2, 1, of = 1, day = LocalDate.of(2026, 11, 1)),
            refund(3, 1, of = 1, day = LocalDate.of(2026, 11, 2)),
        )
        val credits = RefundLedger.credits(journal)
        assertThat(credits.map { it.categoryShares().filter { s -> s.second.minor > 0 }.map { s -> s.first } })
            .containsExactly(listOf(10L), listOf(20L)).inOrder()
    }

    @Test
    fun aFullRefundInPartsRestoresEveryShareExactly() {
        val splits = listOf(Split(10, Money(3_333, eur)), Split(20, Money(3_333, eur)), Split(30, Money(3_334, eur)))
        val journal = listOf(expense(1, 10_000, splits = splits)) +
            (1..7).map { refund(100L + it, if (it < 7) 1_111 else 3_334, of = 1, day = LocalDate.of(2026, 11, it)) }
        val credits = RefundLedger.credits(journal)
        assertThat(credits.sumOf { it.amount.minor }).isEqualTo(10_000)
        for (split in splits) {
            val back = credits.sumOf { c -> c.categoryShares().filter { it.first == split.categoryId }.sumOf { it.second.minor } }
            assertThat(back).isEqualTo(split.amount.minor)
        }
        // A budget over one category gets back exactly what was spent in it.
        val inPeriod = BudgetRefunds.inPeriod(credits, setOf(20L), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), eur)
        assertThat(inPeriod).isEqualTo(Money(3_333, eur))
    }

    /** Dollars convert at 0,90 on every day. */
    private val rates = object : ExchangeRates {
        override suspend fun convert(money: Money, to: CurrencyCode, on: LocalDate): Money? =
            if (money.currency == usd && to == eur) Money(money.minor * 9 / 10, eur) else null

        override suspend fun setManualRate(from: CurrencyCode, to: CurrencyCode, rate: String, since: LocalDate) = Unit

        override suspend fun refreshRemoteRates(base: CurrencyCode): Boolean = true
    }

    @Test
    fun aForeignSplitPurchaseRefundedInFullNetsToZeroPerCategory() = runTest {
        val splits = listOf(Split(10, Money(5_000, usd)), Split(20, Money(3_000, usd)))
        val purchase = expense(1, 8_000, currency = usd, splits = splits)
        val journal = listOf(purchase, refund(2, 8_000, of = 1, currency = usd))
        val converted = rates.transactionToBaseOrNull(purchase, eur)
        assertThat(converted?.amount).isEqualTo(Money(7_200, eur))
        assertThat(converted?.splits?.map { it.amount }).containsExactly(Money(4_500, eur), Money(2_700, eur)).inOrder()

        val credits = rates.creditsToBase(RefundLedger.credits(journal), eur)
        assertThat(credits.single().categoryShares()).containsExactly(10L to Money(4_500, eur), 20L to Money(2_700, eur)).inOrder()
    }

    @Test
    fun movingARefundedExpenseAfterItsFirstRefundIsRefused() {
        val problem = RefundRules.checkExpenseEdit(
            kind = TransactionKind.EXPENSE,
            amount = Money(8_000, eur),
            refunded = Money(3_000, eur),
            on = LocalDate.of(2026, 11, 21),
            firstRefund = LocalDate.of(2026, 11, 20),
        )
        assertThat(problem).isEqualTo(RefundProblem.AfterRefunds(LocalDate.of(2026, 11, 20)))
        assertThat(
            RefundRules.checkExpenseEdit(TransactionKind.EXPENSE, Money(8_000, eur), Money(3_000, eur), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 20)),
        ).isNull()
    }

    @Test
    fun theWriteCheckSeesARefundLinkedSinceTheSheetOpened() {
        val target = expense(1, 8_000)
        val sinceLinked = refund(3, 6_000, of = 1)
        val mine = refund(0, 5_000, of = 1)
        val problem = RefundRules.checkWrite(mine, previous = null, target = target, targetRefunds = listOf(sinceLinked), ownRefunds = emptyList())
        assertThat(problem).isEqualTo(RefundProblem.ExceedsExpense(Money(2_000, eur)))
    }

    @Test
    fun theWriteCheckKeepsADanglingLinkButRefusesANewOne() {
        val stored = refund(2, 3_000, of = 9)
        val noteEdited = stored.copy(merchant = "Zalando")
        assertThat(RefundRules.checkWrite(noteEdited, previous = stored, target = null, targetRefunds = emptyList(), ownRefunds = emptyList()))
            .isNull()
        assertThat(RefundRules.checkWrite(refund(0, 3_000, of = 9), previous = null, target = null, targetRefunds = emptyList(), ownRefunds = emptyList()))
            .isEqualTo(RefundProblem.NotAnExpense)
    }

    @Test
    fun theWriteCheckRefusesAnExpenseShrunkOrMovedPastItsStoredRefunds() {
        val stored = expense(1, 8_000)
        val refunds = listOf(refund(2, 8_000, of = 1, day = LocalDate.of(2026, 10, 10)))
        assertThat(RefundRules.checkWrite(stored.copy(amount = Money(5_000, eur)), stored, null, emptyList(), refunds))
            .isEqualTo(RefundProblem.BelowRefunds(Money(8_000, eur)))
        val moved = stored.copy(occurredAt = LocalDateTime.of(2026, 10, 11, 12, 0))
        assertThat(RefundRules.checkWrite(moved, stored, null, emptyList(), refunds))
            .isEqualTo(RefundProblem.AfterRefunds(LocalDate.of(2026, 10, 10)))
    }

    @Test
    fun aRefundMovedBeforeItsExpenseIsRefusedOnWrite() {
        val target = expense(1, 8_000, day = LocalDate.of(2026, 11, 10))
        val stored = refund(2, 3_000, of = 1)
        val moved = stored.copy(occurredAt = LocalDateTime.of(2026, 11, 9, 9, 0))
        assertThat(RefundRules.checkWrite(moved, stored, target, listOf(stored), emptyList()))
            .isEqualTo(RefundProblem.BeforeExpense)
    }

    @Test
    fun anImportLinkWithoutADateIsNotKept() {
        val rows = listOf(
            ImportRow("a", null, TransactionKind.EXPENSE, Money(5_000, eur), null),
            ImportRow("b", "a", TransactionKind.INCOME, Money(5_000, eur), LocalDate.of(2026, 11, 2)),
        )
        assertThat(ImportRefundLinks.resolve(rows).issues).containsExactly(1, ImportLinkIssue.INVALID)
    }

    @Test
    fun anImportLinkToARowThatWillNotBeSavedIsDropped() {
        val rows = listOf(
            ImportRow("a", null, TransactionKind.EXPENSE, Money(5_000, eur), LocalDate.of(2026, 11, 1)),
            ImportRow("b", "a", TransactionKind.INCOME, Money(5_000, eur), LocalDate.of(2026, 11, 2)),
            ImportRow("c", null, TransactionKind.EXPENSE, Money(1_000, eur), LocalDate.of(2026, 11, 1)),
            ImportRow("d", "c", TransactionKind.INCOME, Money(1_000, eur), LocalDate.of(2026, 11, 2)),
        )
        val links = ImportRefundLinks.resolveSaved(rows, saved = setOf(1, 2, 3))
        assertThat(links.targets).containsExactly(3, 2)
        assertThat(links.issues).containsExactly(1, ImportLinkIssue.UNKNOWN_TARGET)
    }
}
