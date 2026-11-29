package dev.antomanc.tameki.core.data

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.reminder.AutoLogProcessor
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AutoLogProcessorTest : DbTestRule() {
    private val eur = CurrencyCode("EUR")

    @Test
    fun catchesUpMissedOccurrencesInOnePassAtomically() = runTest {
        val accountId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val id = recurring.upsert(
            Recurring(
                type = RecurringType.SUBSCRIPTION,
                name = "Netflix",
                amount = Money(1_399L, eur),
                cycle = Cycle(1, CycleUnit.MONTH),
                startDate = LocalDate.of(2026, 1, 15),
                nextDate = LocalDate.of(2026, 9, 15),
                status = RecurringStatus.ACTIVE,
                accountId = accountId,
                autoLog = true,
            ),
        )
        val processor = AutoLogProcessor(db)
        val today = LocalDate.of(2026, 11, 18)
        val logged = processor.processDue(today)
        assertThat(logged).isEqualTo(3) // Sep, Oct, Nov

        val txs = transactions.observe().first()
        assertThat(txs).hasSize(3)
        assertThat(txs.map { it.occurredAt.toLocalDate() }).containsExactly(
            LocalDate.of(2026, 9, 15),
            LocalDate.of(2026, 10, 15),
            LocalDate.of(2026, 11, 15),
        )
        val advanced = recurring.get(id)!!
        assertThat(advanced.nextDate).isEqualTo(LocalDate.of(2026, 12, 15))

        // Second pass is idempotent thanks to unique (recurringId, occurredAt) + IGNORE.
        assertThat(processor.processDue(today)).isEqualTo(0)
        assertThat(transactions.observe().first()).hasSize(3)
    }

    @Test
    fun followsAMovedNextDateInsteadOfTheStartDay() = runTest {
        val accountId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        // Started on the 10th, then moved to the 25th in the edit form.
        val id = recurring.upsert(
            plan(accountId, start = LocalDate.of(2026, 1, 10), next = LocalDate.of(2026, 9, 25), anchorDay = 25),
        )
        AutoLogProcessor(db).processDue(LocalDate.of(2026, 11, 18))

        assertThat(transactions.observe().first().map { it.occurredAt.toLocalDate() })
            .containsExactly(LocalDate.of(2026, 9, 25), LocalDate.of(2026, 10, 25))
        assertThat(checkNotNull(recurring.get(id)).nextDate).isEqualTo(LocalDate.of(2026, 11, 25))
    }

    @Test
    fun aPlanOnThe31stClampsAndComesBackAcrossPasses() = runTest {
        val accountId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val id = recurring.upsert(
            plan(accountId, start = LocalDate.of(2026, 1, 10), next = LocalDate.of(2026, 1, 31), anchorDay = 31),
        )
        val processor = AutoLogProcessor(db)
        processor.processDue(LocalDate.of(2026, 3, 31))
        assertThat(checkNotNull(recurring.get(id)).nextDate).isEqualTo(LocalDate.of(2026, 4, 30))

        // A later pass reads the row back: the stored anchor keeps May on the 31st.
        processor.processDue(LocalDate.of(2026, 5, 31))
        assertThat(transactions.observe().first().map { it.occurredAt.toLocalDate() }).containsExactly(
            LocalDate.of(2026, 1, 31),
            LocalDate.of(2026, 2, 28),
            LocalDate.of(2026, 3, 31),
            LocalDate.of(2026, 4, 30),
            LocalDate.of(2026, 5, 31),
        )
        assertThat(checkNotNull(recurring.get(id)).nextDate).isEqualTo(LocalDate.of(2026, 6, 30))
    }

    @Test
    fun aPlanSavedWithoutAnAnchorStoresTheDerivedOne() = runTest {
        val id = recurring.upsert(
            plan(accountId = null, start = LocalDate.of(2026, 1, 31), next = LocalDate.of(2026, 2, 28), anchorDay = null),
        )
        assertThat(checkNotNull(recurring.get(id)).anchorDay).isEqualTo(31)
    }

    @Test
    fun anEndingPlanLogsOnlyItsFinalChargeThenCloses() = runTest {
        val accountId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val finalDay = LocalDate.of(2026, 12, 15)
        val id = recurring.upsert(
            plan(accountId, start = LocalDate.of(2026, 1, 15), next = finalDay, anchorDay = 15).copy(endsOn = finalDay),
        )
        val processor = AutoLogProcessor(db)
        // On the day: the final charge is logged and the plan closes with it, so no screen can
        // show the next cycle it would have moved to as one more charge.
        processor.processDue(finalDay)
        assertThat(checkNotNull(recurring.get(id)).status).isEqualTo(RecurringStatus.CANCELLED)
        // Weeks later: nothing after the final charge is logged, and the plan is closed.
        processor.processDue(LocalDate.of(2027, 2, 20))

        assertThat(transactions.observe().first().map { it.occurredAt.toLocalDate() }).containsExactly(finalDay)
        val closed = checkNotNull(recurring.get(id))
        assertThat(closed.status).isEqualTo(RecurringStatus.CANCELLED)
        assertThat(closed.endsOn).isNull()
    }

    @Test
    fun anEndingPlanWithoutAutoLogClosesAfterItsFinalDay() = runTest {
        val finalDay = LocalDate.of(2026, 12, 15)
        val id = recurring.upsert(
            plan(accountId = null, start = LocalDate.of(2026, 1, 15), next = finalDay, anchorDay = 15).copy(endsOn = finalDay),
        )
        val processor = AutoLogProcessor(db)
        processor.processDue(finalDay)
        assertThat(checkNotNull(recurring.get(id)).status).isEqualTo(RecurringStatus.ACTIVE)
        processor.processDue(finalDay.plusDays(1))
        assertThat(checkNotNull(recurring.get(id)).status).isEqualTo(RecurringStatus.CANCELLED)
        assertThat(transactions.observe().first()).isEmpty()
    }

    @Test
    fun theFinalChargeIsLoggedAtItsOwnAmountAndThePriceStays() = runTest {
        val accountId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val finalDay = LocalDate.of(2026, 12, 15)
        val id = recurring.upsert(
            plan(accountId, start = LocalDate.of(2026, 1, 15), next = finalDay, anchorDay = 15)
                .copy(endsOn = finalDay, finalAmount = Money(85_000L, eur)),
        )
        AutoLogProcessor(db).processDue(finalDay)

        assertThat(transactions.observe().first().single().amount).isEqualTo(Money(85_000L, eur))
        val closed = checkNotNull(recurring.get(id))
        assertThat(closed.amount).isEqualTo(Money(80_000L, eur))
        assertThat(closed.finalAmount).isNull()
    }

    @Test
    fun recordFinalChargeCorrectsTheChargeAlreadyLoggedThatDay() = runTest {
        val accountId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val day = LocalDate.of(2026, 12, 15)
        val id = recurring.upsert(plan(accountId, start = LocalDate.of(2026, 1, 15), next = day, anchorDay = 15))
        val processor = AutoLogProcessor(db)
        processor.processDue(day)

        assertThat(processor.recordFinalCharge(id, day, Money(85_000L, eur))).isTrue()
        assertThat(transactions.observe().first().single().amount).isEqualTo(Money(85_000L, eur))
        assertThat(processor.recordFinalCharge(id, day.plusDays(1), Money(85_000L, eur))).isFalse()
    }

    @Test
    fun aFinalChargeBelowItsRefundsKeepsTheLoggedAmount() = runTest {
        val accountId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val day = LocalDate.of(2026, 12, 15)
        val id = recurring.upsert(plan(accountId, start = LocalDate.of(2026, 1, 15), next = day, anchorDay = 15))
        val processor = AutoLogProcessor(db)
        processor.processDue(day)
        val charge = transactions.observe().first().single()
        transactions.upsert(
            Transaction(
                kind = TransactionKind.INCOME,
                amount = Money(80_000L, eur),
                accountId = accountId,
                occurredAt = day.atTime(18, 0),
                refundOf = charge.id,
            ),
        )

        // €500 confirmed, but €800 already came back: the €800 charge stays, net cost zero.
        assertThat(processor.recordFinalCharge(id, day, Money(50_000L, eur))).isTrue()
        assertThat(checkNotNull(transactions.get(charge.id)).amount).isEqualTo(Money(80_000L, eur))
        // At or above the refunds the correction still applies.
        assertThat(processor.recordFinalCharge(id, day, Money(85_000L, eur))).isTrue()
        assertThat(checkNotNull(transactions.get(charge.id)).amount).isEqualTo(Money(85_000L, eur))
    }

    private fun plan(accountId: Long?, start: LocalDate, next: LocalDate, anchorDay: Int?) = Recurring(
        type = RecurringType.SUBSCRIPTION,
        name = "Rent",
        amount = Money(80_000L, eur),
        cycle = Cycle(1, CycleUnit.MONTH),
        startDate = start,
        nextDate = next,
        status = RecurringStatus.ACTIVE,
        accountId = accountId,
        autoLog = accountId != null,
        anchorDay = anchorDay,
    )
}
