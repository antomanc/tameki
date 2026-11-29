package dev.antomanc.tameki.core.model.ai

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Test

class AiRefundLinkTest {
    private val eur = CurrencyCode("EUR")
    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)

    @Test
    fun anExportedRefundComesBackPointingAtItsExpense() {
        val expense = Transaction(
            id = 41,
            kind = TransactionKind.EXPENSE,
            amount = Money(8_000, eur),
            accountId = 1,
            merchant = "Zalando",
            occurredAt = LocalDateTime.of(2026, 10, 5, 12, 0),
        )
        val refund = Transaction(
            id = 42,
            kind = TransactionKind.INCOME,
            amount = Money(3_000, eur),
            accountId = 1,
            occurredAt = LocalDateTime.of(2026, 11, 2, 12, 0),
            refundOf = 41,
        )
        // A refund whose expense is not in the export keeps no dangling id.
        val orphan = refund.copy(id = 43, refundOf = 7)
        val text = AiExchangeExport.transactions(listOf(refund, expense, orphan), mapOf(1L to "Card"), emptyMap())
        val result = AiExchangeFormat.parse(text, clock = clock)
        assertThat(result.problems).isEmpty()
        val (r, e, o) = result.transactions
        assertThat(e.ref).isEqualTo("41")
        assertThat(r.refundOfRef).isEqualTo("41")
        assertThat(o.refundOfRef).isNull()
    }

    @Test
    fun aLinkThatCannotBeKeptIsNamedAndTheRowStaysIncome() {
        val result = AiExchangeFormat.parse(
            """{"tameki":1,"transactions":[
                {"id":"a","amount":"10","kind":"expense"},
                {"amount":"30","kind":"income","refund_of":"a"},
                {"amount":"5","kind":"income","refund_of":"nope"}
            ]}""",
            clock = clock,
        )
        assertThat(result.transactions).hasSize(3)
        assertThat(result.transactions.map { it.refundOfRef }).containsExactly(null, null, null).inOrder()
        assertThat(result.problems.map { it.path to it.code }).containsExactly(
            "transactions[1].refund_of" to ProblemCode.REFUND_LINK_IGNORED,
            "transactions[2].refund_of" to ProblemCode.REFUND_LINK_IGNORED,
        )
    }

    @Test
    fun aValidLinkIsKept() {
        val result = AiExchangeFormat.parse(
            """{"tameki":1,"transactions":[
                {"id":1,"amount":"80","kind":"expense","date":"2026-11-01"},
                {"amount":"30","kind":"income","refund_of":1,"date":"2026-11-10"}
            ]}""",
            clock = clock,
        )
        assertThat(result.problems).isEmpty()
        assertThat(result.transactions[1].refundOfRef).isEqualTo("1")
    }
}
