package dev.antomanc.tameki.core.data.reminder

import androidx.room.withTransaction
import dev.antomanc.tameki.core.model.refund.RefundLedger
import dev.antomanc.tameki.core.model.refund.RefundRules
import dev.antomanc.tameki.core.data.db.TamekiDatabase
import dev.antomanc.tameki.core.data.db.entity.TransactionEntity
import dev.antomanc.tameki.core.data.db.entity.toDomain
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.recurring.RecurrenceCalculator
import dev.antomanc.tameki.core.model.recurring.amountOn
import dev.antomanc.tameki.core.model.recurring.RecurringLifecycle
import dev.antomanc.tameki.core.model.recurring.currentNext
import dev.antomanc.tameki.core.model.recurring.following
import dev.antomanc.tameki.core.model.recurring.isRunning
import dev.antomanc.tameki.core.model.repository.AutoLogger
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Persists auto-logged recurring charges and advances nextDate atomically with compare-and-set.
 * Catches up every missed occurrence up to [maxCatchUp] while nextDate <= today, never past an
 * ending plan's final charge (logged at its own amount, [amountOn]), and closes an ending plan as
 * soon as that charge is behind it, on the final day itself ([RecurringLifecycle.hasEnded]): its
 * next date then lies past the final charge and no screen may present it as a renewal.
 */
class AutoLogProcessor(
    private val db: TamekiDatabase,
) : AutoLogger {
    override suspend fun logDueCharges(today: LocalDate): Int = processDue(today)

    suspend fun processDue(today: LocalDate, maxCatchUp: Int = MAX_CATCH_UP): Int {
        val entities = db.recurringDao().getAll()
        var logged = 0
        for (entity in entities) {
            val prices = db.recurringDao().pricePointsFor(entity.id)
            var recurring = entity.toDomain(prices)
            if (!recurring.autoLog || recurring.accountId == null) {
                // Nothing to log, but the renewal date still has to follow the calendar: a plan
                // nobody logs must not show "12 days late" forever, nor stop reminding.
                if (recurring.isRunning && recurring.nextDate.isBefore(today)) {
                    val newDate = RecurrenceCalculator.currentNext(recurring, today)
                    db.recurringDao().updateNextDateCas(
                        id = recurring.id,
                        expectedDate = recurring.nextDate,
                        newDate = newDate,
                    )
                    recurring = recurring.copy(nextDate = newDate)
                }
                closeIfEnded(recurring, today)
                continue
            }
            if (recurring.status == RecurringStatus.CANCELLED || recurring.status == RecurringStatus.PAUSED) continue
            val accountId = recurring.accountId ?: continue
            var steps = 0
            val last = recurring.endsOn?.let { minOf(it, today) } ?: today
            while (!recurring.nextDate.isAfter(last) && steps < maxCatchUp) {
                val chargeDate = recurring.nextDate
                val nextDate = RecurrenceCalculator.following(recurring, chargeDate)
                val kind = when (recurring.type) {
                    RecurringType.INCOME -> TransactionKind.INCOME
                    else -> TransactionKind.EXPENSE
                }
                val occurredAt = chargeTime(chargeDate)
                val charge = recurring.amountOn(chargeDate)
                val step = db.withTransaction {
                    val rowId = db.transactionDao().insertIgnore(
                        TransactionEntity(
                            kind = kind.name,
                            amountMinor = charge.minor,
                            currency = charge.currency.value,
                            accountId = accountId,
                            categoryId = recurring.categoryId,
                            merchant = recurring.name,
                            occurredAt = occurredAt,
                            recurringId = recurring.id,
                            source = TransactionSource.RECURRING.name,
                        ),
                    )
                    val updated = db.recurringDao().updateNextDateCas(
                        id = recurring.id,
                        expectedDate = chargeDate,
                        newDate = nextDate,
                    )
                    if (updated == 0) {
                        // Lost the race; stop this series for this pass.
                        return@withTransaction null
                    }
                    rowId > 0
                }
                if (step == null) break
                if (step) logged++
                recurring = recurring.copy(nextDate = nextDate)
                steps++
            }
            closeIfEnded(recurring, today)
        }
        return logged
    }

    override suspend fun finalChargeRefunds(recurringId: Long, on: LocalDate): Money? =
        db.withTransaction {
            val logged = db.transactionDao().findRecurringCharge(recurringId, chargeTime(on))
                ?: return@withTransaction null
            val refunds = db.transactionDao().refundsOf(listOf(logged.id))
            RefundLedger.linkedTotal(logged.toDomain(), refunds.map { it.transaction.toDomain() })
        }

    override suspend fun recordFinalCharge(recurringId: Long, on: LocalDate, amount: Money): Boolean =
        db.withTransaction {
            val logged = db.transactionDao().findRecurringCharge(recurringId, chargeTime(on))
                ?: return@withTransaction false
            // A split charge keeps its amount: rewriting the total would break its parts. So does
            // a charge already refunded past the new amount: an expense never costs less than
            // what its refunds gave back (RefundRules), and those refunds really arrived. The
            // plan still closes on this charge; the stored amount stays the one the refunds fit.
            val refunded = RefundLedger.linkedTotal(
                logged.toDomain(),
                db.transactionDao().refundsOf(listOf(logged.id)).map { it.transaction.toDomain() },
            )
            val corrected = logged.amountMinor != amount.minor &&
                logged.currency == amount.currency.value &&
                RefundRules.finalChargeRefundFloor(amount, refunded) == null &&
                db.transactionDao().splitsFor(logged.id).isEmpty()
            if (corrected) db.transactionDao().updateAmount(logged.id, amount.minor)
            true
        }

    private fun chargeTime(day: LocalDate): LocalDateTime = LocalDateTime.of(day, LocalTime.NOON)

    private suspend fun closeIfEnded(recurring: Recurring, today: LocalDate) {
        val ends = recurring.endsOn ?: return
        if (RecurringLifecycle.hasEnded(recurring, today)) db.recurringDao().closeEnded(recurring.id, ends)
    }

    companion object {
        const val MAX_CATCH_UP = 500
    }
}
