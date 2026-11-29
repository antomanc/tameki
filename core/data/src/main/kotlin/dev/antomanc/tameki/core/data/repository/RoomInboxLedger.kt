package dev.antomanc.tameki.core.data.repository

import androidx.room.withTransaction
import dev.antomanc.tameki.core.data.db.TamekiDatabase
import dev.antomanc.tameki.core.model.capture.DuplicateAnswerResult
import dev.antomanc.tameki.core.model.capture.InboxAcceptResult
import dev.antomanc.tameki.core.model.capture.InboxLedger
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.refund.RefundRuleException
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import dev.antomanc.tameki.core.model.repository.refundWriteProblem

/**
 * [InboxLedger] in one Room transaction per operation: the claim, the movement and the link
 * commit together or not at all, so a crash or a failed write between them leaves the item
 * PENDING with nothing booked. The claim is a compare-and-set inside the same transaction, so
 * two paths racing on one capture (the notification's Add, the in-app confirm, the review sheet)
 * book it once.
 */
class RoomInboxLedger(
    private val db: TamekiDatabase,
    private val transactions: TransactionRepository,
) : InboxLedger {
    private val inbox get() = db.inboxDao()

    override suspend fun accept(itemId: Long, transaction: Transaction): InboxAcceptResult =
        db.withTransaction { acceptInTransaction(itemId, transaction) }

    override suspend fun dismissAsDuplicate(
        itemId: Long,
        matchId: Long,
        fallback: Transaction,
    ): DuplicateAnswerResult = db.withTransaction {
        val item = inbox.get(itemId)
        if (item == null || item.status != InboxStatus.PENDING.name) return@withTransaction DuplicateAnswerResult.AlreadyHandled
        // The comparison was shown a while ago: the movement may have been deleted, or tied to
        // another capture, since. Then «Already recorded» no longer points at anything, and the
        // capture is booked like a normal accept.
        val stillThere = db.transactionDao().get(matchId) != null && inbox.idsLinkedTo(matchId, exceptId = itemId).isEmpty()
        if (!stillThere) {
            return@withTransaction when (val booked = acceptInTransaction(itemId, fallback)) {
                is InboxAcceptResult.Booked -> DuplicateAnswerResult.BookedInstead(booked.transactionId)
                InboxAcceptResult.AlreadyHandled -> DuplicateAnswerResult.AlreadyHandled
            }
        }
        if (inbox.compareAndSetStatus(itemId, InboxStatus.PENDING.name, InboxStatus.DISMISSED.name) != 1) {
            return@withTransaction DuplicateAnswerResult.AlreadyHandled
        }
        inbox.link(itemId, matchId)
        DuplicateAnswerResult.Dismissed
    }

    override suspend fun undoAccept(itemId: Long, transactionId: Long) {
        db.withTransaction {
            val item = inbox.get(itemId)
            transactions.delete(transactionId)
            // Only the accept being undone: an item that went elsewhere since stays where it is.
            if (item != null && item.status == InboxStatus.ACCEPTED.name && item.transactionId == transactionId) {
                inbox.setStatus(itemId, InboxStatus.PENDING.name)
            }
        }
    }

    private suspend fun acceptInTransaction(itemId: Long, transaction: Transaction): InboxAcceptResult {
        // The sheet checked a refund link against a snapshot; this checks what is stored now.
        transactions.refundWriteProblem(transaction)?.let { throw RefundRuleException(it) }
        if (inbox.compareAndSetStatus(itemId, InboxStatus.PENDING.name, InboxStatus.ACCEPTED.name) != 1) {
            return InboxAcceptResult.AlreadyHandled
        }
        // Nested in the caller's transaction: a throw here rolls the claim back too.
        val id = transactions.upsert(transaction)
        inbox.link(itemId, id)
        return InboxAcceptResult.Booked(id)
    }
}
