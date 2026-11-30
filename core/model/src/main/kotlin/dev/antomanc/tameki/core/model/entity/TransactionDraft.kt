package dev.antomanc.tameki.core.model.entity

import dev.antomanc.tameki.core.model.Money
import java.time.LocalDateTime

/**
 * Unconfirmed capture from OCR, notification, AI or deep link.
 * Fields are nullable so partial parses still land in the inbox for one-tap fix-up.
 */
data class TransactionDraft(
    val kind: TransactionKind = TransactionKind.EXPENSE,
    val amount: Money? = null,
    val merchant: String? = null,
    val categoryHint: String? = null,
    val occurredAt: LocalDateTime? = null,
    val note: String? = null,
    val items: List<ReceiptItem> = emptyList(),
    val accountHint: String? = null,
    /** TRANSFER only: the destination account's name, matched without guessing. */
    val toAccountHint: String? = null,
    /** A file-local id (AI/CSV import) another row's [refundOfRef] can point at. */
    val ref: String? = null,
    /** INCOME only: the [ref] of the expense in the same file this refund gives back. */
    val refundOfRef: String? = null,
    val chargedAmount: Money? = null,
)
