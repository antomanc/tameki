package dev.antomanc.tameki.core.model.recurring

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.LocalDate
import org.junit.Test

class RecurringDetectorTest {
    private val eur = CurrencyCode("EUR")
    private val today = LocalDate.of(2026, 11, 20)
    private var nextId = 1L

    private fun charge(
        date: LocalDate,
        merchant: String? = "Palestra FitLab",
        minor: Long = 3900,
        account: Long = 1,
        category: Long? = 7,
        kind: TransactionKind = TransactionKind.EXPENSE,
        currency: CurrencyCode = eur,
        toAccountId: Long? = null,
        refundOf: Long? = null,
        recurringId: Long? = null,
    ) = Transaction(
        id = nextId++,
        kind = kind,
        amount = Money(minor, currency),
        accountId = account,
        toAccountId = toAccountId,
        categoryId = category,
        merchant = merchant,
        occurredAt = date.atTime(9, 30),
        refundOf = refundOf,
        recurringId = recurringId,
    )

    private fun monthly(vararg dates: String, merchant: String = "Palestra FitLab", minor: Long = 3900) =
        dates.map { charge(LocalDate.parse(it), merchant = merchant, minor = minor) }

    private fun plan(name: String, status: RecurringStatus = RecurringStatus.ACTIVE, endsOn: LocalDate? = null) =
        Recurring(
            id = 50,
            type = RecurringType.SUBSCRIPTION,
            name = name,
            amount = Money(3900, eur),
            cycle = Cycle(1, CycleUnit.MONTH),
            startDate = LocalDate.of(2026, 1, 5),
            nextDate = endsOn ?: LocalDate.of(2026, 12, 5),
            status = status,
            endsOn = endsOn,
        )

    @Test
    fun threeConsecutiveMonthsMakeACandidateWithEverythingTheFormNeeds() {
        val charges = monthly("2026-09-05", "2026-10-05", "2026-11-05")

        val found = RecurringDetector.detect(charges, emptyList(), today)

        assertThat(found).hasSize(1)
        val candidate = found.single()
        assertThat(candidate.name).isEqualTo("Palestra FitLab")
        assertThat(candidate.amount).isEqualTo(Money(3900, eur))
        assertThat(candidate.accountId).isEqualTo(1)
        assertThat(candidate.categoryId).isEqualTo(7)
        assertThat(candidate.anchorDay).isEqualTo(5)
        assertThat(candidate.nextDate).isEqualTo(LocalDate.of(2026, 12, 5))
        assertThat(candidate.cycle).isEqualTo(Cycle(1, CycleUnit.MONTH))
        assertThat(candidate.charges.map { it.transactionId }).containsExactlyElementsIn(charges.map { it.id }).inOrder()
    }

    @Test
    fun twoChargesAreNotAPattern() {
        assertThat(RecurringDetector.detect(monthly("2026-10-05", "2026-11-05"), emptyList(), today)).isEmpty()
    }

    @Test
    fun aMissedMonthBreaksTheRun() {
        val charges = monthly("2026-07-05", "2026-08-05", "2026-10-05", "2026-11-05")
        assertThat(RecurringDetector.detect(charges, emptyList(), today)).isEmpty()
    }

    @Test
    fun chargesMayDriftAFewDays() {
        // Due on the 15th: posted Monday the 18th once, early on the 12th once.
        val charges = monthly("2026-08-15", "2026-09-18", "2026-10-12", "2026-11-15")

        val candidate = RecurringDetector.detect(charges, emptyList(), today).single()

        assertThat(candidate.charges).hasSize(4)
        assertThat(candidate.anchorDay).isEqualTo(15)
        assertThat(candidate.nextDate).isEqualTo(LocalDate.of(2026, 12, 15))
    }

    @Test
    fun aChargeAWeekOffIsNotTheSameSchedule() {
        val charges = monthly("2026-09-05", "2026-10-12", "2026-11-05")
        assertThat(RecurringDetector.detect(charges, emptyList(), today)).isEmpty()
    }

    @Test
    fun monthEndClampingKeepsTheRunAndAnchorsOnThe31st() {
        val charges = monthly("2025-12-31", "2026-01-31", "2026-02-28")

        val candidate = RecurringDetector.detect(charges, emptyList(), LocalDate.of(2026, 3, 10)).single()

        assertThat(candidate.anchorDay).isEqualTo(31)
        assertThat(candidate.nextDate).isEqualTo(LocalDate.of(2026, 3, 31))
    }

    @Test
    fun aRunStartingOnAShortMonthsLastDayFollowsTheMonthEnd() {
        val charges = monthly("2026-02-28", "2026-03-31", "2026-04-30")

        val candidate = RecurringDetector.detect(charges, emptyList(), LocalDate.of(2026, 5, 2)).single()

        assertThat(candidate.anchorDay).isEqualTo(31)
        assertThat(candidate.nextDate).isEqualTo(LocalDate.of(2026, 5, 31))
    }

    @Test
    fun aSecondPurchaseInTheSameMonthDoesNotBreakThePattern() {
        val charges = monthly("2026-09-05", "2026-10-05", "2026-10-20", "2026-11-05")

        val candidate = RecurringDetector.detect(charges, emptyList(), today).single()

        assertThat(candidate.charges.map { it.date.toString() })
            .containsExactly("2026-09-05", "2026-10-05", "2026-11-05").inOrder()
    }

    @Test
    fun aPatternThatStoppedIsNotSuggested() {
        val charges = monthly("2026-05-05", "2026-06-05", "2026-07-05")
        assertThat(RecurringDetector.detect(charges, emptyList(), today)).isEmpty()
    }

    @Test
    fun aChargeNotLoggedYetStillCountsForAWhile() {
        // Expected on 5 Nov, nothing yet on 12 Nov: the pattern stands, the next date moves on.
        val charges = monthly("2026-08-05", "2026-09-05", "2026-10-05")

        val candidate = RecurringDetector.detect(charges, emptyList(), LocalDate.of(2026, 11, 12)).single()

        assertThat(candidate.nextDate).isEqualTo(LocalDate.of(2026, 12, 5))
    }

    @Test
    fun amountAccountAndCurrencyMustMatch() {
        val mixedAmount = listOf(
            charge(LocalDate.of(2026, 9, 5), minor = 3900),
            charge(LocalDate.of(2026, 10, 5), minor = 4200),
            charge(LocalDate.of(2026, 11, 5), minor = 3900),
        )
        val mixedAccount = listOf(
            charge(LocalDate.of(2026, 9, 5), account = 1),
            charge(LocalDate.of(2026, 10, 5), account = 2),
            charge(LocalDate.of(2026, 11, 5), account = 1),
        )
        val mixedCurrency = listOf(
            charge(LocalDate.of(2026, 9, 5)),
            charge(LocalDate.of(2026, 10, 5), currency = CurrencyCode("USD")),
            charge(LocalDate.of(2026, 11, 5)),
        )

        assertThat(RecurringDetector.detect(mixedAmount, emptyList(), today)).isEmpty()
        assertThat(RecurringDetector.detect(mixedAccount, emptyList(), today)).isEmpty()
        assertThat(RecurringDetector.detect(mixedCurrency, emptyList(), today)).isEmpty()
    }

    @Test
    fun merchantSpellingsCompareLikeTheInbox() {
        val charges = listOf(
            charge(LocalDate.of(2026, 9, 5), merchant = "PALESTRA FITLAB S.R.L."),
            charge(LocalDate.of(2026, 10, 5), merchant = "Palestra Fitlab"),
            charge(LocalDate.of(2026, 11, 5), merchant = "SUMUP *PALESTRA FITLAB"),
        )

        val candidate = RecurringDetector.detect(charges, emptyList(), today).single()

        assertThat(candidate.name).isEqualTo("Palestra Fitlab")
        assertThat(candidate.key).isEqualTo("palestra fitlab|1|3900|EUR")
    }

    @Test
    fun differentMerchantsAtTheSameAmountStayApart() {
        val charges = listOf(
            charge(LocalDate.of(2026, 9, 5), merchant = "Amazon"),
            charge(LocalDate.of(2026, 10, 5), merchant = "Amazon Prime"),
            charge(LocalDate.of(2026, 11, 5), merchant = "Amazon"),
        )
        assertThat(RecurringDetector.detect(charges, emptyList(), today)).isEmpty()
    }

    @Test
    fun aMissingOrWeakMerchantIsNeverAPattern() {
        val none = (9..11).map { charge(LocalDate.of(2026, it, 5), merchant = null) }
        val digits = (9..11).map { charge(LocalDate.of(2026, it, 5), merchant = "1234") }
        assertThat(RecurringDetector.detect(none, emptyList(), today)).isEmpty()
        assertThat(RecurringDetector.detect(digits, emptyList(), today)).isEmpty()
    }

    @Test
    fun refundsTransfersAndPlanChargesNeverFormAPattern() {
        val refunds = (9..11).map {
            charge(LocalDate.of(2026, it, 5), kind = TransactionKind.INCOME, refundOf = 99)
        }
        val transfers = (9..11).map {
            charge(LocalDate.of(2026, it, 5), kind = TransactionKind.TRANSFER, toAccountId = 2)
        }
        val logged = (9..11).map { charge(LocalDate.of(2026, it, 5), recurringId = 4) }

        assertThat(RecurringDetector.detect(refunds, emptyList(), today)).isEmpty()
        assertThat(RecurringDetector.detect(transfers, emptyList(), today)).isEmpty()
        assertThat(RecurringDetector.detect(logged, emptyList(), today)).isEmpty()
    }

    @Test
    fun aRefundBetweenTheChargesChangesNothing() {
        val charges = monthly("2026-09-05", "2026-10-05", "2026-11-05") +
            charge(LocalDate.of(2026, 10, 6), kind = TransactionKind.INCOME, refundOf = 2)

        assertThat(RecurringDetector.detect(charges, emptyList(), today).single().charges).hasSize(3)
    }

    @Test
    fun aMerchantWithAPlanIsSkippedWhetherActivePausedOrEnding() {
        val charges = monthly("2026-09-05", "2026-10-05", "2026-11-05")

        val active = plan("Palestra FitLab")
        val paused = plan("palestra fitlab", status = RecurringStatus.PAUSED)
        val ending = plan("Palestra FitLab", endsOn = LocalDate.of(2026, 12, 5))
        val trial = plan("Palestra FitLab", status = RecurringStatus.TRIAL)

        for (existing in listOf(active, paused, ending, trial)) {
            assertThat(RecurringDetector.detect(charges, listOf(existing), today)).isEmpty()
        }
    }

    @Test
    fun aCancelledPlanOrAnotherMerchantsPlanDoesNotHideTheCandidate() {
        val charges = monthly("2026-09-05", "2026-10-05", "2026-11-05")
        val cancelled = plan("Palestra FitLab", status = RecurringStatus.CANCELLED)
        val other = plan("Netflix")

        assertThat(RecurringDetector.detect(charges, listOf(cancelled, other), today)).hasSize(1)
    }

    @Test
    fun aFourthIdenticalChargeKeepsTheKeyAndANewPriceIsANewPattern() {
        val three = monthly("2026-08-05", "2026-09-05", "2026-10-05")
        val key = RecurringDetector.detect(three, emptyList(), LocalDate.of(2026, 10, 20)).single().key

        val four = three + monthly("2026-11-05")
        assertThat(RecurringDetector.detect(four, emptyList(), today).single().key).isEqualTo(key)

        val repriced = three + monthly("2026-11-05", "2026-12-05", "2027-01-05", minor = 4500)
        val after = RecurringDetector.detect(repriced, emptyList(), LocalDate.of(2027, 1, 10))
        assertThat(after.map { it.amount.minor }).containsExactly(4500L)
        assertThat(after.single().key).isNotEqualTo(key)
    }

    @Test
    fun theCategoryIsTheMostCommonOne() {
        val charges = listOf(
            charge(LocalDate.of(2026, 8, 5), category = 3),
            charge(LocalDate.of(2026, 9, 5), category = 7),
            charge(LocalDate.of(2026, 10, 5), category = 7),
            charge(LocalDate.of(2026, 11, 5), category = null),
        )
        assertThat(RecurringDetector.detect(charges, emptyList(), today).single().categoryId).isEqualTo(7)
    }

    @Test
    fun chargesOutsideTheLookbackAreIgnored() {
        val old = monthly("2025-08-05", "2025-09-05", "2025-10-05")
        assertThat(RecurringDetector.lookbackStart(today)).isEqualTo(LocalDate.of(2025, 10, 20))
        assertThat(RecurringDetector.detect(old, emptyList(), today)).isEmpty()
    }

    @Test
    fun visibleDropsDismissedKeysAndPlansSavedSinceTheScan() {
        val gym = RecurringDetector.detect(monthly("2026-09-05", "2026-10-05", "2026-11-05"), emptyList(), today)
        val tv = RecurringDetector.detect(
            monthly("2026-09-10", "2026-10-10", "2026-11-10", merchant = "Netflix", minor = 1399),
            emptyList(),
            today,
        )
        val all = gym + tv

        assertThat(RecurringDetector.visible(all, emptyList(), emptySet(), today)).hasSize(2)
        assertThat(RecurringDetector.visible(all, emptyList(), setOf(gym.single().key), today)).isEqualTo(tv)
        val differentlyPriced = plan("NETFLIX")
        assertThat(RecurringDetector.visible(all, listOf(differentlyPriced), emptySet(), today)).isEqualTo(all)
        val matching = differentlyPriced.copy(amount = Money(1399, eur))
        assertThat(RecurringDetector.visible(all, listOf(matching), emptySet(), today)).isEqualTo(gym)
    }

    @Test
    fun monthEndDriftDoesNotOfferAChargeThatHasAlreadyPosted() {
        val charges = monthly("2026-07-31", "2026-09-02", "2026-10-02")
        val candidate = RecurringDetector.detect(charges, emptyList(), LocalDate.parse("2026-10-02")).single()
        assertThat(candidate.anchorDay).isEqualTo(31)
        assertThat(candidate.nextDate).isEqualTo(LocalDate.parse("2026-10-31"))
    }

    @Test
    fun aLaterPunctualChargeCanEstablishTheAnchor() {
        val charges = monthly("2026-09-06", "2026-10-11", "2026-11-09")
        val candidate = RecurringDetector.detect(charges, emptyList(), today).single()
        assertThat(candidate.anchorDay).isEqualTo(9)
        assertThat(candidate.nextDate).isEqualTo(LocalDate.parse("2026-12-09"))
    }

    @Test
    fun lateMonthAnchorsSurviveLeapFebruary() {
        for (day in 29..31) {
            val charges = monthly("2028-01-$day", "2028-02-29", "2028-03-$day")
            val candidate = RecurringDetector.detect(charges, emptyList(), LocalDate.parse("2028-04-02")).single()
            assertThat(candidate.anchorDay).isEqualTo(day)
            assertThat(candidate.nextDate).isEqualTo(LocalDate.of(2028, 4, minOf(day, 30)))
        }
    }

    @Test
    fun processorPrefixesAndSpacingDoNotResurrectADismissalAtTheSamePrice() {
        val first = monthly("2026-08-05", "2026-09-05", "2026-10-05", merchant = "SUMUP *PALESTRA FIT LAB")
        val dismissed = RecurringDetector.detect(first, emptyList(), LocalDate.parse("2026-10-20")).single().key
        val four = first + monthly("2026-11-05")
        val newScan = RecurringDetector.detect(four.reversed(), emptyList(), today)
        assertThat(newScan.single().charges).hasSize(4)
        assertThat(RecurringDetector.visible(newScan, emptyList(), setOf(dismissed), today)).isEmpty()

        val repriced = listOf(
            charge(LocalDate.parse("2026-09-05"), merchant = "SUMUP *PALESTRA FITLAB", minor = 4500),
            charge(LocalDate.parse("2026-10-05"), merchant = "Palestra Fit Lab", minor = 4500),
            charge(LocalDate.parse("2026-11-05"), merchant = "PAYPAL *PALESTRA FITLAB", minor = 4500),
        )
        val scanned = RecurringDetector.detect(four + repriced, emptyList(), today)
        val visible = RecurringDetector.visible(scanned, emptyList(), setOf(dismissed), today)
        assertThat(visible.single().amount.minor).isEqualTo(4500)
        assertThat(visible.single().charges).hasSize(3)
    }

    @Test
    fun aPlanMustMatchTheAmountCurrencyAccountAndCycle() {
        val charges = monthly("2026-09-05", "2026-10-05", "2026-11-05")
        val matching = plan("Palestra FitLab").copy(accountId = 1)
        val others = listOf(
            matching.copy(accountId = 2),
            matching.copy(amount = Money(3999, eur)),
            matching.copy(amount = Money(3900, CurrencyCode("USD"))),
            matching.copy(cycle = Cycle(2, CycleUnit.MONTH)),
            matching.copy(type = RecurringType.INCOME),
        )
        assertThat(RecurringDetector.detect(charges, others, today)).hasSize(1)
        assertThat(RecurringDetector.detect(charges, listOf(matching), today)).isEmpty()
    }
}
