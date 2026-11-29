package dev.antomanc.tameki.core.model.capture

import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.repository.InboxRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import kotlinx.coroutines.flow.first

/**
 * The one duplicate check every way of accepting an inbox item runs (one-tap confirm, the review
 * sheet, the notification's Add): reads the movements near [PendingBooking.occurredAt] on the same
 * account and lets [DuplicateMatcher] decide.
 */
class InboxDuplicateCheck(
    private val transactions: TransactionRepository,
    private val inbox: InboxRepository,
) {
    suspend fun find(booking: PendingBooking): Transaction? {
        val days = DuplicateMatcher.searchDays(booking.occurredAt)
        val nearby = transactions
            .observe(TransactionFilter(from = days.start, to = days.endInclusive, accountId = booking.accountId))
            .first()
        if (nearby.isEmpty()) return null
        return DuplicateMatcher.find(booking, nearby, inbox.linkedTransactionIds())
    }
}
