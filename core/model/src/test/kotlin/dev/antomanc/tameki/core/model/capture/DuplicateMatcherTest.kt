package dev.antomanc.tameki.core.model.capture

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Test

class DuplicateMatcherTest {
    private val eur = CurrencyCode("EUR")
    private val at = LocalDateTime.of(2026, 11, 18, 13, 5)

    private fun booking(
        merchant: String? = "ESSELUNGA SPA",
        minor: Long = 1250,
        currency: CurrencyCode = eur,
        accountId: Long = 1,
        kind: TransactionKind = TransactionKind.EXPENSE,
        occurredAt: LocalDateTime = at,
    ) = PendingBooking(kind, Money(minor, currency), accountId, merchant, occurredAt)

    private fun recorded(
        id: Long = 7,
        merchant: String? = "Esselunga",
        minor: Long = 1250,
        currency: CurrencyCode = eur,
        accountId: Long = 1,
        kind: TransactionKind = TransactionKind.EXPENSE,
        occurredAt: LocalDateTime = at.minusHours(3),
    ) = Transaction(
        id = id,
        kind = kind,
        amount = Money(minor, currency),
        accountId = accountId,
        merchant = merchant,
        occurredAt = occurredAt,
    )

    @Test fun strongEvidenceFindsTheRecordedMovement() {
        val match = DuplicateMatcher.find(booking(), listOf(recorded()), linked = emptySet())
        assertThat(match?.id).isEqualTo(7)
    }

    @Test fun anotherAmountIsNotADuplicate() {
        assertThat(DuplicateMatcher.find(booking(), listOf(recorded(minor = 1251)), emptySet())).isNull()
    }

    @Test fun anotherCurrencyIsNotADuplicate() {
        assertThat(DuplicateMatcher.find(booking(), listOf(recorded(currency = CurrencyCode("USD"))), emptySet())).isNull()
    }

    @Test fun anotherAccountIsNotADuplicate() {
        assertThat(DuplicateMatcher.find(booking(), listOf(recorded(accountId = 2)), emptySet())).isNull()
    }

    @Test fun anotherKindIsNotADuplicate() {
        assertThat(DuplicateMatcher.find(booking(), listOf(recorded(kind = TransactionKind.INCOME)), emptySet())).isNull()
    }

    @Test fun anotherShopIsNotADuplicate() {
        assertThat(DuplicateMatcher.find(booking(), listOf(recorded(merchant = "Coop")), emptySet())).isNull()
    }

    @Test fun aMissingMerchantIsWeakEvidence() {
        assertThat(DuplicateMatcher.find(booking(), listOf(recorded(merchant = null)), emptySet())).isNull()
        assertThat(DuplicateMatcher.find(booking(merchant = null), listOf(recorded()), emptySet())).isNull()
        assertThat(DuplicateMatcher.find(booking(merchant = "  "), listOf(recorded()), emptySet())).isNull()
    }

    @Test fun theWindowIsFortyEightHoursEitherWay() {
        val edgeBefore = recorded(occurredAt = at.minusHours(48))
        val edgeAfter = recorded(occurredAt = at.plusHours(48))
        val tooEarly = recorded(occurredAt = at.minusHours(48).minusMinutes(1))
        val tooLate = recorded(occurredAt = at.plusHours(48).plusMinutes(1))
        assertThat(DuplicateMatcher.find(booking(), listOf(edgeBefore), emptySet())).isNotNull()
        assertThat(DuplicateMatcher.find(booking(), listOf(edgeAfter), emptySet())).isNotNull()
        assertThat(DuplicateMatcher.find(booking(), listOf(tooEarly), emptySet())).isNull()
        assertThat(DuplicateMatcher.find(booking(), listOf(tooLate), emptySet())).isNull()
    }

    @Test fun aLinkedMovementIsNeverOfferedAgain() {
        assertThat(DuplicateMatcher.find(booking(), listOf(recorded(id = 7)), linked = setOf(7L))).isNull()
    }

    @Test fun anUnsavedRowIsNotAMatch() {
        assertThat(DuplicateMatcher.find(booking(), listOf(recorded(id = 0)), emptySet())).isNull()
    }

    @Test fun aZeroAmountNeverMatches() {
        assertThat(DuplicateMatcher.find(booking(minor = 0), listOf(recorded(minor = 0)), emptySet())).isNull()
    }

    @Test fun theClosestInTimeWins() {
        val far = recorded(id = 1, occurredAt = at.minusHours(30))
        val near = recorded(id = 2, occurredAt = at.plusHours(1))
        val linkedNearer = recorded(id = 3, occurredAt = at)
        val match = DuplicateMatcher.find(booking(), listOf(far, near, linkedNearer), linked = setOf(3L))
        assertThat(match?.id).isEqualTo(2)
    }

    @Test fun merchantsMatchIgnoringCaseAccentsAndPunctuation() {
        assertMatch("McDonald's", "MCDONALDS", true)
        assertMatch("Mc Donald's", "McDonalds", true)
        assertMatch("Caffè Nero", "CAFFE NERO", true)
        assertMatch("Amazon.it", "Amazon", true)
    }

    @Test fun merchantsMatchIgnoringLegalSuffixesAndStoreNumbers() {
        assertMatch("Esselunga S.p.A.", "esselunga", true)
        assertMatch("Bar Rossi Srl", "BAR ROSSI SRL", true)
        assertMatch("Bar Rossi S.r.l.", "Bar Rossi", true)
        assertMatch("CONAD 1234", "Conad", true)
        assertMatch("Coop N. 12", "Coop", true)
        assertMatch("Lidl #0457 IT", "LIDL", true)
    }

    @Test fun oneNameContainingTheOtherAsWholeWordsMatches() {
        assertMatch("SUMUP *BAR ROSSI MILANO", "Bar Rossi", true)
        assertMatch("Esselunga", "ESSELUNGA VIALE PIAVE", true)
    }

    @Test fun partOfAWordDoesNotMatch() {
        assertMatch("Bar", "Barilla", false)
        assertMatch("Coop", "Coopervision", false)
    }

    @Test fun aShortContainedNameIsTooWeak() {
        assertMatch("Q8", "Q8 Easy", false)
        assertMatch("Q8", "Q8", true)
    }

    @Test fun aNameThatIsOnlyASuffixMatchesNothing() {
        assertMatch("S.p.A.", "SPA", false)
        assertMatch("1234", "1234", false)
    }

    private fun assertMatch(a: String, b: String, expected: Boolean) {
        assertWithMessage("$a ~ $b").that(DuplicateMatcher.merchantsMatch(a, b)).isEqualTo(expected)
        assertWithMessage("$b ~ $a").that(DuplicateMatcher.merchantsMatch(b, a)).isEqualTo(expected)
    }

    @Test fun normalizeKeepsTheIdentifyingWords() {
        assertThat(DuplicateMatcher.normalizeMerchant("ESSELUNGA S.p.A. n. 123")).isEqualTo("esselunga")
    }

    @Test fun searchDaysCoverTheWholeWindow() {
        val days = DuplicateMatcher.searchDays(LocalDateTime.of(2026, 11, 18, 0, 30))
        assertThat(days.start).isEqualTo(LocalDate.of(2026, 11, 16))
        assertThat(days.endInclusive).isEqualTo(LocalDate.of(2026, 11, 20))
    }
}
