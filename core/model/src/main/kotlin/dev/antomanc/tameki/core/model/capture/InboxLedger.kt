package dev.antomanc.tameki.core.model.capture

import dev.antomanc.tameki.core.model.refund.RefundRuleException
import dev.antomanc.tameki.core.model.repository.refundWriteProblem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.repository.InboxRepository
import dev.antomanc.tameki.core.model.repository.TransactionRepository

/** What one accept of an inbox item did. */
sealed interface InboxAcceptResult {
    /** Booked as [transactionId]; the item is ACCEPTED and tied to it. */
    data class Booked(val transactionId: Long) : InboxAcceptResult

    /** Nothing written: the item is gone or another path (notification, app, sheet) handled it first. */
    data object AlreadyHandled : InboxAcceptResult
}

/** What answering «Already recorded» did. */
sealed interface DuplicateAnswerResult {
    /** The item is DISMISSED and tied to the movement it repeats; nothing was booked. */
    data object Dismissed : DuplicateAnswerResult

    /**
     * The movement it was compared with is gone or already tied to another capture, so the answer
     * no longer holds: the item was booked as a normal accept, as [transactionId].
     */
    data class BookedInstead(val transactionId: Long) : DuplicateAnswerResult

    /** Nothing written: the item is gone or was handled elsewhere first. */
    data object AlreadyHandled : DuplicateAnswerResult
}

/**
 * The writes that move an inbox item out of (or back into) the inbox together with the movement
 * it stands for. Every operation is all or nothing: an item is never ACCEPTED without its
 * movement and link, never DISMISSED as a duplicate without its link, and a failure leaves it
 * PENDING. Room implements it in one database transaction.
 */
interface InboxLedger {
    /**
     * Claims [itemId] (PENDING → ACCEPTED only if still PENDING), books [transaction] and ties
     * the item to it. A lost claim books nothing. A refund link that breaks the refund rule
     * against what is stored now throws [RefundRuleException] and writes nothing.
     */
    suspend fun accept(itemId: Long, transaction: Transaction): InboxAcceptResult

    /**
     * «Already recorded»: dismisses [itemId] and ties it to [matchId], after checking that
     * [matchId] still exists and no other capture is tied to it. When it fails that check,
     * [fallback] is booked instead, as [accept] would.
     */
    suspend fun dismissAsDuplicate(itemId: Long, matchId: Long, fallback: Transaction): DuplicateAnswerResult

    /**
     * Undo of an accept: deletes [transactionId] and returns [itemId] to PENDING, untied. An item
     * no longer tied to that movement (already undone, or handled again) is left alone.
     */
    suspend fun undoAccept(itemId: Long, transactionId: Long)
}

/**
 * [InboxLedger] as a plain sequence of repository calls, with the same outcomes but no
 * atomicity: for in-memory test doubles, which cannot fail half way. Storage provides the real one.
 */
class SequentialInboxLedger(
    private val inbox: InboxRepository,
    private val transactions: TransactionRepository,
) : InboxLedger {
    override suspend fun accept(itemId: Long, transaction: Transaction): InboxAcceptResult {
        transactions.refundWriteProblem(transaction)?.let { throw RefundRuleException(it) }
        if (!inbox.claim(itemId, InboxStatus.PENDING, InboxStatus.ACCEPTED)) return InboxAcceptResult.AlreadyHandled
        val id = transactions.upsert(transaction)
        inbox.link(itemId, id)
        return InboxAcceptResult.Booked(id)
    }

    override suspend fun dismissAsDuplicate(itemId: Long, matchId: Long, fallback: Transaction): DuplicateAnswerResult {
        val item = inbox.get(itemId) ?: return DuplicateAnswerResult.AlreadyHandled
        if (item.status != InboxStatus.PENDING) return DuplicateAnswerResult.AlreadyHandled
        val stillThere = transactions.get(matchId) != null && matchId !in inbox.linkedTransactionIds()
        if (!stillThere) {
            return when (val booked = accept(itemId, fallback)) {
                is InboxAcceptResult.Booked -> DuplicateAnswerResult.BookedInstead(booked.transactionId)
                InboxAcceptResult.AlreadyHandled -> DuplicateAnswerResult.AlreadyHandled
            }
        }
        if (!inbox.claim(itemId, InboxStatus.PENDING, InboxStatus.DISMISSED)) return DuplicateAnswerResult.AlreadyHandled
        inbox.link(itemId, matchId)
        return DuplicateAnswerResult.Dismissed
    }

    override suspend fun undoAccept(itemId: Long, transactionId: Long) {
        val item = inbox.get(itemId)
        transactions.delete(transactionId)
        if (item?.status == InboxStatus.ACCEPTED && item.transactionId == transactionId) {
            inbox.setStatus(itemId, InboxStatus.PENDING)
            // Storage unties on the way back to PENDING; a double may not, so say it outright.
            inbox.get(itemId)?.takeIf { it.transactionId != null }?.let { inbox.upsert(it.copy(transactionId = null)) }
        }
    }
}
