package dev.antomanc.tameki.core.model.capture

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Test

class InboxBookingRulesTest {
    private val eur = CurrencyCode("EUR")
    private val cash = Account(1, "Cash", eur, AccountType.CASH)
    private val bank = Account(2, "Bank", eur, AccountType.BANK)
    private val card = Account(3, "Card", eur, AccountType.CARD, customName = "Visa")
    private val oldCard = Account(4, "Old card", eur, AccountType.CARD, archived = true)

    private fun draft(hint: String? = null, kind: TransactionKind = TransactionKind.EXPENSE) =
        TransactionDraft(kind = kind, amount = Money(500, eur), accountHint = hint)

    @Test fun aHintMatchesTheNameOrTheCustomName() {
        assertThat(InboxBookingRules.account(draft("bank"), listOf(cash, bank, card))).isEqualTo(bank)
        assertThat(InboxBookingRules.account(draft(" VISA "), listOf(cash, bank, card))).isEqualTo(card)
    }

    @Test fun withoutAHintACardWinsThenABankThenTheFirst() {
        assertThat(InboxBookingRules.account(draft(), listOf(cash, bank, card))).isEqualTo(card)
        assertThat(InboxBookingRules.account(draft(), listOf(cash, bank))).isEqualTo(bank)
        assertThat(InboxBookingRules.account(draft(), listOf(cash))).isEqualTo(cash)
        assertThat(InboxBookingRules.account(draft("Ghost"), listOf(cash, card))).isEqualTo(card)
        assertThat(InboxBookingRules.account(draft(), emptyList())).isNull()
    }

    @Test fun anArchivedAccountNeverQualifies() {
        assertThat(InboxBookingRules.account(draft(), listOf(cash, oldCard))).isEqualTo(cash)
        assertThat(InboxBookingRules.account(draft("Old card"), listOf(cash, oldCard))).isEqualTo(cash)
    }

    @Test fun aTransferNeverBorrowsASource() {
        assertThat(InboxBookingRules.account(draft(kind = TransactionKind.TRANSFER), listOf(cash, card))).isNull()
        assertThat(InboxBookingRules.account(draft("cash", TransactionKind.TRANSFER), listOf(cash, card))).isEqualTo(cash)
    }

    @Test fun theTimeIsTheDraftsElseTheArrivalOnTheWallClock() {
        val rome = ZoneId.of("Europe/Rome")
        val item = InboxItem(
            draft = draft(),
            origin = TransactionSource.NOTIFICATION,
            rawText = "",
            receivedAt = Instant.parse("2026-11-18T08:15:00Z"),
        )
        assertThat(InboxBookingRules.occurredAt(item, rome)).isEqualTo(LocalDateTime.of(2026, 11, 18, 9, 15))
        val timed = item.copy(draft = item.draft.copy(occurredAt = LocalDateTime.of(2026, 11, 17, 20, 0)))
        assertThat(InboxBookingRules.occurredAt(timed, rome)).isEqualTo(LocalDateTime.of(2026, 11, 17, 20, 0))
    }

    @Test fun aReviewKeepsTheCapturedClockTimeAndMovesOnlyTheDay() {
        val captured = LocalDateTime.of(2026, 11, 18, 9, 15)
        assertThat(InboxBookingRules.reviewedAt(captured, LocalDate.of(2026, 11, 18))).isEqualTo(captured)
        assertThat(InboxBookingRules.reviewedAt(captured, null)).isEqualTo(captured)
        assertThat(InboxBookingRules.reviewedAt(captured, LocalDate.of(2026, 11, 16)))
            .isEqualTo(LocalDateTime.of(2026, 11, 16, 9, 15))
    }
}
