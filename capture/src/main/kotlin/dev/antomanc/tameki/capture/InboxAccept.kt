package dev.antomanc.tameki.capture

import dev.antomanc.tameki.core.model.capture.InboxDuplicateCheck
import dev.antomanc.tameki.core.model.capture.PendingBooking
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.CategoryMatcher
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.TransferProblem
import dev.antomanc.tameki.core.model.entity.TransferRules
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.InboxRepository
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
import java.time.LocalDateTime
import kotlinx.coroutines.flow.first

/** What one Accept did. */
sealed interface InboxAcceptOutcome {
    /** Booked; the item is ACCEPTED. */
    data object Accepted : InboxAcceptOutcome

    /** Nothing booked: gone, already handled, no amount, no account, or a racing accept won. */
    data object NotAccepted : InboxAcceptOutcome

    /** Nothing booked: a transfer the rule rejects. The item stays PENDING; [problem] says why. */
    data class InvalidTransfer(val problem: TransferProblem) : InboxAcceptOutcome

    /**
     * Nothing booked: the movement [transactionId] already looks like this payment. The item stays
     * PENDING until the user compares the two in the app.
     */
    data class LikelyDuplicate(val transactionId: Long) : InboxAcceptOutcome
}

/**
 * Accepts a PENDING inbox item: creates a transaction with [CategoryMatcher] suggestion
 * and merchant memory, then marks the item ACCEPTED.
 */
class InboxAccept(
    private val inbox: InboxRepository,
    private val transactions: TransactionRepository,
    private val categories: CategoryRepository,
    private val accounts: AccountRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val duplicates = InboxDuplicateCheck(transactions, inbox)

    suspend fun accept(itemId: Long): Boolean = acceptWithOutcome(itemId) == InboxAcceptOutcome.Accepted

    suspend fun acceptWithOutcome(itemId: Long): InboxAcceptOutcome {
        val notAccepted = InboxAcceptOutcome.NotAccepted
        val item = inbox.get(itemId) ?: return notAccepted
        if (item.status != InboxStatus.PENDING) return notAccepted
        val amount = item.draft.amount ?: return notAccepted
        val transfer = item.draft.kind == TransactionKind.TRANSFER
        val accountId = if (transfer) {
            // A transfer never borrows the preferred account as its source: which account the
            // money left is a fact the capture must carry, like the destination.
            TransferRules.accountByHint(item.draft.accountHint, accounts.observeAll().first())?.id
                ?: return InboxAcceptOutcome.InvalidTransfer(TransferProblem.NoSource)
        } else {
            resolveAccount(item.draft) ?: return notAccepted
        }
        // A one-tap accept never books a transfer it cannot credit: without a valid destination the
        // capture stays pending, and the caller says what is wrong (notification text, review sheet).
        val toAccountId = if (transfer) {
            val all = accounts.observeAll(includeArchived = true).first()
            val to = TransferRules.accountByHint(item.draft.toAccountHint, all)
            TransferRules.check(accountId, to?.id, amount.currency, all)?.let {
                return InboxAcceptOutcome.InvalidTransfer(it)
            }
            to?.id
        } else {
            null
        }
        val occurredAt = item.draft.occurredAt ?: LocalDateTime.ofInstant(item.receivedAt, clock.zone)
        // Strong evidence of a payment already recorded: nothing is booked from here, where no
        // comparison can be shown. The app asks.
        duplicates.find(PendingBooking(item.draft.kind, amount, accountId, item.draft.merchant, occurredAt))
            ?.let { return InboxAcceptOutcome.LikelyDuplicate(it.id) }
        val categoryList = categories.observeAll().first()
        val memory = categories.observeMerchantCategoryMemory().first()
        // Claim the capture before booking it: a second Accept (a double tap on the notification
        // action, or the in-app button at the same time) loses the claim and books nothing.
        if (!inbox.claim(itemId, InboxStatus.PENDING, InboxStatus.ACCEPTED)) return notAccepted
        val categoryId = if (toAccountId != null) {
            null
        } else {
            CategoryMatcher.match(
                hint = item.draft.categoryHint,
                categories = categoryList,
                merchantHistory = memory,
                merchant = item.draft.merchant,
            )
        }
        val merchant = item.draft.merchant
        val transactionId = try {
          transactions.upsert(
            Transaction(
                kind = item.draft.kind,
                amount = amount,
                accountId = accountId,
                toAccountId = toAccountId,
                categoryId = categoryId,
                merchant = merchant,
                note = item.draft.note,
                occurredAt = occurredAt,
                source = item.origin.takeIf { it != TransactionSource.MANUAL }
                    ?: TransactionSource.NOTIFICATION,
            ),
          )
        } catch (e: Exception) {
            // The booking failed: give the capture back to the inbox rather than lose it.
            inbox.setStatus(itemId, InboxStatus.PENDING)
            throw e
        }
        inbox.link(itemId, transactionId)
        if (!merchant.isNullOrBlank() && categoryId != null) {
            categories.rememberMerchantCategory(merchant, categoryId)
        }
        return InboxAcceptOutcome.Accepted
    }

    suspend fun dismiss(itemId: Long) {
        inbox.setStatus(itemId, InboxStatus.DISMISSED)
    }

    private suspend fun resolveAccount(draft: TransactionDraft): Long? {
        val all = accounts.observeAll().first().filter { !it.archived }
        if (all.isEmpty()) return null
        val hint = draft.accountHint?.trim()
        if (!hint.isNullOrBlank()) {
            all.firstOrNull { it.name.equals(hint, ignoreCase = true) }?.id?.let { return it }
        }
        return preferredAccount(all)?.id
    }

    companion object {
        fun preferredAccount(accounts: List<Account>): Account? =
            accounts.firstOrNull { it.type == AccountType.CARD }
                ?: accounts.firstOrNull { it.type == AccountType.BANK }
                ?: accounts.firstOrNull()
    }
}
