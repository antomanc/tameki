package dev.antomanc.tameki.capture

import dev.antomanc.tameki.core.model.capture.InboxAcceptResult
import dev.antomanc.tameki.core.model.capture.InboxBookingRules
import dev.antomanc.tameki.core.model.capture.InboxDuplicateCheck
import dev.antomanc.tameki.core.model.capture.InboxLedger
import dev.antomanc.tameki.core.model.capture.SequentialInboxLedger
import dev.antomanc.tameki.core.model.capture.PendingBooking
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.CategoryMatcher
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.TransferProblem
import dev.antomanc.tameki.core.model.entity.TransferRules
import dev.antomanc.tameki.core.model.entity.validChargeFor
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.InboxRepository
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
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
 * Accepts a PENDING inbox item from the notification: creates a transaction with
 * [CategoryMatcher] suggestion and merchant memory, marks the item ACCEPTED and ties it to the
 * movement, all in one [InboxLedger] write. Account and time follow [InboxBookingRules], like the
 * in-app confirm and the review sheet.
 */
class InboxAccept(
    private val inbox: InboxRepository,
    private val transactions: TransactionRepository,
    private val categories: CategoryRepository,
    private val accounts: AccountRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val ledger: InboxLedger = SequentialInboxLedger(inbox, transactions),
) {
    private val duplicates = InboxDuplicateCheck(transactions, inbox)

    suspend fun accept(itemId: Long): Boolean = acceptWithOutcome(itemId) == InboxAcceptOutcome.Accepted

    suspend fun acceptWithOutcome(itemId: Long): InboxAcceptOutcome {
        val notAccepted = InboxAcceptOutcome.NotAccepted
        val item = inbox.get(itemId) ?: return notAccepted
        if (item.status != InboxStatus.PENDING) return notAccepted
        val amount = item.draft.amount ?: return notAccepted
        val transfer = item.draft.kind == TransactionKind.TRANSFER
        val account = InboxBookingRules.account(item.draft, accounts.observeAll().first())
            // A transfer never borrows the preferred account as its source: which account the
            // money left is a fact the capture must carry, like the destination.
            ?: return if (transfer) InboxAcceptOutcome.InvalidTransfer(TransferProblem.NoSource) else notAccepted
        val accountId = account.id
        val chargedAmount = item.draft.chargedAmount?.takeIf {
            it.validChargeFor(item.draft.kind, amount.currency, account.currency)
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
        val occurredAt = InboxBookingRules.occurredAt(item, clock.zone)
        // Strong evidence of a payment already recorded: nothing is booked from here, where no
        // comparison can be shown. The app asks.
        duplicates.find(
            PendingBooking(item.draft.kind, amount, accountId, item.draft.merchant, occurredAt, toAccountId, chargedAmount),
        )
            ?.let { return InboxAcceptOutcome.LikelyDuplicate(it.id) }
        val categoryId = if (toAccountId != null) {
            null
        } else {
            CategoryMatcher.match(
                hint = item.draft.categoryHint,
                categories = categories.observeAll().first(),
                merchantHistory = categories.observeMerchantCategoryMemory().first(),
                merchant = item.draft.merchant,
            )
        }
        val merchant = item.draft.merchant
        val booking = Transaction(
            kind = item.draft.kind,
            amount = amount,
            chargedAmount = chargedAmount,
            accountId = accountId,
            toAccountId = toAccountId,
            categoryId = categoryId,
            merchant = merchant,
            note = item.draft.note,
            occurredAt = occurredAt,
            source = item.origin.takeIf { it != TransactionSource.MANUAL } ?: TransactionSource.NOTIFICATION,
        )
        // Claim, booking and link in one write: a second Accept (a double tap on the notification
        // action, the in-app button, the review sheet) loses the claim and books nothing, and a
        // failure half way leaves the capture pending.
        if (ledger.accept(itemId, booking) is InboxAcceptResult.AlreadyHandled) return notAccepted
        if (!merchant.isNullOrBlank() && categoryId != null) {
            categories.rememberMerchantCategory(merchant, categoryId)
        }
        return InboxAcceptOutcome.Accepted
    }

    suspend fun dismiss(itemId: Long) {
        inbox.setStatus(itemId, InboxStatus.DISMISSED)
    }

    companion object {
        fun preferredAccount(accounts: List<Account>): Account? = InboxBookingRules.preferredAccount(accounts)
    }
}
