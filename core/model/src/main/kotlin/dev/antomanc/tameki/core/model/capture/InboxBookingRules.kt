package dev.antomanc.tameki.core.model.capture

import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransferRules
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * How every way of accepting an inbox item (one-tap confirm, the review sheet, the notification's
 * Add) resolves the account and the time of the movement it books, so the same capture becomes
 * the same movement whichever path books it, and the duplicate check sees the same booking.
 */
object InboxBookingRules {
    /**
     * The account [draft] is booked on, among [accounts] (archived ones never qualify). A hint
     * matches an account's name or custom name, ignoring case. Without a match, an expense or
     * income goes to the preferred account ([preferredAccount]): captures come from card and bank
     * notifications. A transfer never borrows one: which account the money left is a fact the
     * capture must carry, so it gets null.
     */
    fun account(draft: TransactionDraft, accounts: List<Account>): Account? {
        TransferRules.accountByHint(draft.accountHint, accounts)?.let { return it }
        if (draft.kind == TransactionKind.TRANSFER) return null
        return preferredAccount(accounts.filter { !it.archived })
    }

    /** A card first, then a bank account, then whatever comes first. */
    fun preferredAccount(accounts: List<Account>): Account? =
        accounts.firstOrNull { it.type == AccountType.CARD }
            ?: accounts.firstOrNull { it.type == AccountType.BANK }
            ?: accounts.firstOrNull()

    /**
     * When the captured payment happened: the draft's own time, else the moment the notification
     * arrived, on the wall clock of [zone]. Never the moment the user taps.
     */
    fun occurredAt(item: InboxItem, zone: ZoneId): LocalDateTime =
        item.draft.occurredAt ?: LocalDateTime.ofInstant(item.receivedAt, zone)

    /**
     * The time a reviewed capture is booked at. The sheet edits only the day, so the capture's
     * clock time survives: kept as is when the day did not change, moved to [day] when it did.
     */
    fun reviewedAt(captured: LocalDateTime, day: LocalDate?): LocalDateTime =
        (day ?: captured.toLocalDate()).atTime(captured.toLocalTime())
}
