package dev.antomanc.tameki.core.model.refund

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.LocalDate
import org.junit.Test

class ImportRefundLinksTest {
    private val eur = CurrencyCode("EUR")
    private val day = LocalDate.of(2026, 11, 1)

    private fun row(ref: String?, of: String?, kind: TransactionKind, minor: Long, plusDays: Long = 0, currency: CurrencyCode = eur) =
        ImportRow(ref, of, kind, Money(minor, currency), day.plusDays(plusDays))

    @Test
    fun aRefundPointsAtItsExpenseByFileId() {
        val links = ImportRefundLinks.resolve(
            listOf(
                row("12", null, TransactionKind.EXPENSE, 8_000),
                row("13", "12", TransactionKind.INCOME, 3_000, plusDays = 5),
            ),
        )
        assertThat(links.targets).containsExactly(1, 0)
        assertThat(links.issues).isEmpty()
    }

    @Test
    fun brokenLinksAreNamedAndDropped() {
        val links = ImportRefundLinks.resolve(
            listOf(
                row("a", null, TransactionKind.EXPENSE, 8_000),
                row("b", "zz", TransactionKind.INCOME, 1_000, 1),
                row("c", "a", TransactionKind.EXPENSE, 1_000, 1),
                row("d", "a", TransactionKind.INCOME, 1_000, 1, currency = CurrencyCode("USD")),
                row("e", "b", TransactionKind.INCOME, 1_000, 1),
            ),
        )
        assertThat(links.targets).isEmpty()
        assertThat(links.issues).containsExactly(
            1, ImportLinkIssue.UNKNOWN_TARGET,
            2, ImportLinkIssue.NOT_INCOME,
            3, ImportLinkIssue.INVALID,
            4, ImportLinkIssue.UNKNOWN_TARGET,
        )
    }

    @Test
    fun refundsThatTogetherPassTheExpenseKeepOnlyTheEarlierOnes() {
        val links = ImportRefundLinks.resolve(
            listOf(
                row("a", null, TransactionKind.EXPENSE, 8_000),
                row("late", "a", TransactionKind.INCOME, 5_000, plusDays = 9),
                row("early", "a", TransactionKind.INCOME, 5_000, plusDays = 2),
            ),
        )
        assertThat(links.targets).containsExactly(2, 0)
        assertThat(links.issues).containsExactly(1, ImportLinkIssue.INVALID)
    }

    @Test
    fun aRepeatedIdIsNoTarget() {
        val links = ImportRefundLinks.resolve(
            listOf(
                row("a", null, TransactionKind.EXPENSE, 8_000),
                row("a", null, TransactionKind.EXPENSE, 8_000),
                row("b", "a", TransactionKind.INCOME, 1_000, 1),
            ),
        )
        assertThat(links.issues).containsExactly(2, ImportLinkIssue.UNKNOWN_TARGET)
    }
}
