package dev.antomanc.tameki.feature.aibridge

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.ai.SubscriptionDraft
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.recurring.RecurrenceCalculator
import dev.antomanc.tameki.core.model.recurring.nextRenewals
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Test

class AiDraftMapperRecurringTest {
    private val eur = CurrencyCode("EUR")

    private fun clockOn(day: LocalDate) = Clock.fixed(day.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)

    private fun import(next: LocalDate?, today: LocalDate, trialEndsOn: LocalDate? = null): Recurring {
        val draft = SubscriptionDraft(
            name = "Palestra",
            amount = Money(3_900, eur),
            cycle = Cycle(1, CycleUnit.MONTH),
            nextDate = next,
            trialEndsOn = trialEndsOn,
            categoryHint = null,
            cancelUrl = null,
        )
        val resolved = AiDraftMapper.resolveSubscription(draft, emptyList())
        return requireNotNull(AiDraftMapper.toRecurring(resolved, clockOn(today)))
    }

    @Test
    fun theBillingDayComesFromTheNextChargeNotFromToday() {
        // Today is the 30th; the plan bills on the 28th. 28 Feb must not read as the 30th clamped.
        val plan = import(next = LocalDate.of(2026, 2, 28), today = LocalDate.of(2026, 1, 30))

        assertThat(plan.anchorDay).isEqualTo(28)
        assertThat(RecurrenceCalculator.nextRenewals(plan, LocalDate.of(2026, 1, 30), 3)).containsExactly(
            LocalDate.of(2026, 2, 28),
            LocalDate.of(2026, 3, 28),
            LocalDate.of(2026, 4, 28),
        ).inOrder()
    }

    @Test
    fun aNextChargeInThePastRollsForwardAndNeverPrecedesTheFirstCharge() {
        val today = LocalDate.of(2026, 11, 20)
        val plan = import(next = LocalDate.of(2026, 9, 15), today = today)

        assertThat(plan.nextDate).isEqualTo(LocalDate.of(2026, 12, 15))
        assertThat(plan.anchorDay).isEqualTo(15)
        assertThat(plan.startDate).isAtMost(plan.nextDate)
        assertThat(plan.startDate).isEqualTo(LocalDate.of(2026, 9, 15))
    }

    @Test
    fun aFutureNextChargeStartsTodayAndKeepsItsDate() {
        val today = LocalDate.of(2026, 11, 20)
        val plan = import(next = LocalDate.of(2026, 12, 3), today = today)

        assertThat(plan.startDate).isEqualTo(today)
        assertThat(plan.nextDate).isEqualTo(LocalDate.of(2026, 12, 3))
        assertThat(plan.anchorDay).isEqualTo(3)
    }

    @Test
    fun aRunningTrialImportsAsTrial() {
        val today = LocalDate.of(2026, 11, 20)
        val plan = import(next = LocalDate.of(2026, 12, 3), today = today, trialEndsOn = LocalDate.of(2026, 12, 2))

        assertThat(plan.status).isEqualTo(RecurringStatus.TRIAL)
    }
}
