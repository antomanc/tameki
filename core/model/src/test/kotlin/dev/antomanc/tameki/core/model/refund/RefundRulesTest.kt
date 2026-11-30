package dev.antomanc.tameki.core.model.refund

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Test

class RefundRulesTest {
    @Test
    fun aFinalChargeCanEqualItsRefundsButCannotGoBelowThem() {
        val currency = CurrencyCode("EUR")
        val refunded = Money(8000, currency)
        assertThat(RefundRules.finalChargeRefundFloor(Money(7999, currency), refunded)).isEqualTo(refunded)
        assertThat(RefundRules.finalChargeRefundFloor(refunded, refunded)).isNull()
        assertThat(RefundRules.finalChargeRefundFloor(Money(8001, currency), refunded)).isNull()
        assertThat(RefundRules.finalChargeRefundFloor(Money(7999, currency), null)).isNull()
    }

    private val eur = CurrencyCode("EUR")
    private val usd = CurrencyCode("USD")
    private val today = LocalDate.of(2026, 11, 20)

    private fun expense(id: Long, minor: Long, date: LocalDate = today.minusDays(10), merchant: String? = "Zalando", currency: CurrencyCode = eur) =
        Transaction(
            id = id,
            kind = TransactionKind.EXPENSE,
            amount = Money(minor, currency),
            accountId = 1,
            merchant = merchant,
            occurredAt = date.atTime(12, 0),
        )

    private fun refund(id: Long, minor: Long, of: Long?) = Transaction(
        id = id,
        kind = TransactionKind.INCOME,
        amount = Money(minor, eur),
        accountId = 1,
        occurredAt = LocalDateTime.of(today, java.time.LocalTime.NOON),
        refundOf = of,
    )

    @Test
    fun aRefundUpToWhatIsLeftIsFine() {
        val e = expense(1, 8_000)
        assertThat(RefundRules.checkRefund(Money(3_000, eur), today, e, Money(5_000, eur))).isNull()
    }

    @Test
    fun aRefundPastTheExpenseSaysWhatIsLeft() {
        val e = expense(1, 8_000)
        assertThat(RefundRules.checkRefund(Money(3_001, eur), today, e, Money(5_000, eur)))
            .isEqualTo(RefundProblem.ExceedsExpense(Money(3_000, eur)))
    }

    @Test
    fun aRefundIsLinkedOnlyWithinOneCurrency() {
        val e = expense(1, 8_000, currency = usd)
        assertThat(RefundRules.checkRefund(Money(1_000, eur), today, e, Money(0, usd)))
            .isEqualTo(RefundProblem.CurrencyMismatch(usd))
    }

    @Test
    fun aRefundCannotPrecedeItsExpenseNorPointAtIncome() {
        val e = expense(1, 8_000)
        assertThat(RefundRules.checkRefund(Money(1_000, eur), today.minusDays(11), e, Money(0, eur)))
            .isEqualTo(RefundProblem.BeforeExpense)
        assertThat(RefundRules.checkRefund(Money(1_000, eur), today, refund(2, 10, null), Money(0, eur)))
            .isEqualTo(RefundProblem.NotAnExpense)
        assertThat(RefundRules.checkRefund(Money(1_000, eur), today, null, Money(0, eur)))
            .isEqualTo(RefundProblem.NotAnExpense)
    }

    @Test
    fun aRefundedExpenseKeepsItsKindCurrencyAndAtLeastItsRefunds() {
        val refunded = Money(3_000, eur)
        assertThat(RefundRules.checkExpenseEdit(TransactionKind.EXPENSE, Money(3_000, eur), refunded)).isNull()
        assertThat(RefundRules.checkExpenseEdit(TransactionKind.EXPENSE, Money(2_999, eur), refunded))
            .isEqualTo(RefundProblem.BelowRefunds(refunded))
        assertThat(RefundRules.checkExpenseEdit(TransactionKind.INCOME, Money(8_000, eur), refunded))
            .isEqualTo(RefundProblem.HasRefunds(refunded))
        assertThat(RefundRules.checkExpenseEdit(TransactionKind.EXPENSE, Money(8_000, usd), refunded))
            .isEqualTo(RefundProblem.HasRefunds(refunded))
        assertThat(RefundRules.checkExpenseEdit(TransactionKind.INCOME, Money(8_000, eur), Money(0, eur))).isNull()
    }

    @Test
    fun candidatesListTheSameMerchantFirstThenTheMostRecent() {
        val journal = listOf(
            expense(1, 1_000, date = today.minusDays(1), merchant = "Bar"),
            expense(2, 8_000, date = today.minusDays(30), merchant = "ZALANDO SE"),
            expense(3, 2_000, date = today.minusDays(2), merchant = "Esselunga"),
            // Refunded in full: nothing left to give back.
            expense(4, 500, date = today.minusDays(3)),
            refund(5, 500, of = 4),
            // Another currency, after the refund, or too old.
            expense(6, 500, currency = usd),
            expense(7, 500, date = today.plusDays(1)),
            expense(8, 500, date = today.minusDays(RefundRules.CANDIDATE_DAYS + 1)),
        )
        val list = RefundRules.candidates(journal, eur, merchant = "Zalando", on = today, refundId = null)
        assertThat(list.map { it.expense.id }).containsExactly(2L, 1L, 3L).inOrder()
        assertThat(list.first().sameMerchant).isTrue()
    }

    @Test
    fun theRefundBeingEditedKeepsItsOwnExpenseOnTheList() {
        val journal = listOf(expense(4, 500), refund(5, 500, of = 4))
        val editing = RefundRules.candidates(journal, eur, merchant = null, on = today, refundId = 5)
        assertThat(editing.single().refundable).isEqualTo(Money(500, eur))
        val other = RefundRules.candidates(journal, eur, merchant = null, on = today, refundId = null, keepId = 4)
        assertThat(other.single().refundable).isEqualTo(Money(0, eur))
    }
}
