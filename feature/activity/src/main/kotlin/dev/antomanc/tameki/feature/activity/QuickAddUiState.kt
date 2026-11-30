package dev.antomanc.tameki.feature.activity

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind as ModelKind
import dev.antomanc.tameki.core.model.entity.TransferProblem
import dev.antomanc.tameki.core.model.entity.TransferRules
import dev.antomanc.tameki.core.model.money.MoneyParser
import dev.antomanc.tameki.core.model.refund.NetCost
import dev.antomanc.tameki.core.model.refund.RefundProblem
import dev.antomanc.tameki.core.model.refund.RefundRules
import dev.antomanc.tameki.core.ui.components.TransactionKind
import java.time.LocalDate

/**
 * Where the sheet is in its life. Legal transitions:
 * Hidden → Editing (open) · Editing ⇄ ReadingReceipt (scan) · Editing → Saving → Hidden (save)
 * · any → Hidden (dismiss, delete). Input is ignored while [Saving], so a double tap books once.
 */
enum class SheetPhase { Hidden, Editing, ReadingReceipt, Saving }

/** What a save will do with the form. */
sealed interface QuickAddMode {
    /** A new movement typed by the user (or prefilled by a deep link, scan or AI). */
    data object New : QuickAddMode

    /** Editing a stored movement. */
    data class Edit(val id: Long) : QuickAddMode

    /** Reviewing a captured payment; saving books it and accepts the inbox item. */
    data class FromInbox(val inboxId: Long) : QuickAddMode
}

/**
 * A one-shot message for the app's snackbar host. [token] makes every notice distinct, so two
 * saves in a row raise two snackbars and an acknowledgement for an old one can never drop a newer
 * one's Undo.
 */
sealed interface QuickAddNotice {
    val token: Long

    data class Saved(override val token: Long, val variant: SavedVariant) : QuickAddNotice
    data class Deleted(override val token: Long) : QuickAddNotice
    data class ReceiptFailed(override val token: Long) : QuickAddNotice

    /** Save found the capture already handled (by the notification or a one-tap confirm); nothing was written. */
    data class AlreadyHandled(override val token: Long) : QuickAddNotice

    /** Whether the snackbar offers Undo. */
    val undoable: Boolean get() = this !is ReceiptFailed && this !is AlreadyHandled
}

/**
 * The expense an income gives back. [othersLinked] is what its other refunds already return, so
 * the sheet can say how much is left without another read.
 */
data class RefundTarget(
    val expense: Transaction,
    val title: String,
    val othersLinked: Money,
    /** The expense was deleted after it was picked: the link cannot be saved as a new one. */
    val gone: Boolean = false,
)

/** One expense the «Refund of…» picker offers. */
data class RefundCandidateUi(
    val id: Long,
    val title: String,
    val date: LocalDate,
    val amount: Money,
    /** What is still refundable; below [amount] when other refunds are linked already. */
    val refundable: Money,
    /** A purchase in another currency found through its actual charge: what the account was charged. */
    val charged: Money? = null,
)

/** How a saved edit treated the splits it could not show. */
enum class SavedVariant { Plain, SplitsScaled, SplitsDropped }

data class QuickAddUiState(
    val phase: SheetPhase = SheetPhase.Hidden,
    val mode: QuickAddMode = QuickAddMode.New,
    val kind: TransactionKind = TransactionKind.EXPENSE,
    val amount: AmountDraft = AmountDraft(),
    val currency: CurrencyCode = CurrencyCode("EUR"),
    val categories: List<Category> = emptyList(),
    val selectedCategoryId: Long? = null,
    /**
     * The ranker's real-signal suggestion, kept apart from [selectedCategoryId] so the sheet can
     * mark it without inventing a selection. Null when the order is layout only. It stays marked
     * while it is also selected (the usual case, since the ranker preselects it); picking another
     * chip drops it, because a recommendation the user declined is not a suggestion any more.
     */
    val suggestedCategoryId: Long? = null,
    val accounts: List<Account> = emptyList(),
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    /**
     * Every account including archived ones. The pickers offer [accounts]; the transfer rule reads
     * this, so an edit of a transfer to an archived account is not mistaken for a broken one.
     */
    val allAccounts: List<Account> = emptyList(),
    /**
     * The sheet opened on a stored or prefilled transfer (edit, deep link, inbox), so a missing
     * destination is a fact to name. A transfer the user just started is merely unfinished.
     */
    val flagMissingDestination: Boolean = false,
    val date: LocalDate? = null,
    /** The injected clock's today; the date chips compare against it, never against the device. */
    val today: LocalDate? = null,
    val note: String? = null,
    val merchant: String? = null,
    val receiptPath: String? = null,
    val receiptId: Long? = null,
    val receiptEngineLabel: String? = null,
    /**
     * How many stored splits the transaction being edited carries. The sheet has no split editor,
     * but it must say so before an amount edit rescales them; zero for a new entry.
     */
    val splitCount: Int = 0,
    val showNoteEditor: Boolean = false,
    val notice: QuickAddNotice? = null,
    /** Saving a reviewed capture stopped on a likely duplicate: the question to show, if any. */
    val duplicate: DuplicatePrompt? = null,
    /** INCOME only: the expense this money gives back. */
    val refundTarget: RefundTarget? = null,
    /** The «Refund of…» picker is open with these expenses. */
    val refundCandidates: List<RefundCandidateUi>? = null,
    /**
     * Editing a refunded expense: what its linked refunds give back (raw stored total), so the
     * sheet shows the net cost and keeps the amount at or above it. Zero otherwise.
     */
    val linkedRefunds: Money? = null,
    /** Editing a refunded expense: the day of its first refund; the expense cannot move after it. */
    val firstRefundOn: LocalDate? = null,
    /**
     * INCOME only: a stored link whose expense was deleted. It is kept as it is (it gives nothing
     * back) until the user unlinks it or picks another expense, so editing the note keeps it.
     */
    val danglingRefundOf: Long? = null,
    val chargedText: String = "",
    /**
     * The currency [chargedText] was written in (the account's at that moment). Switching accounts
     * keeps the text aside instead of clearing it: it applies again when an account in that
     * currency is selected, and never reads as another currency. Null while nothing was typed.
     */
    val chargedCurrency: CurrencyCode? = null,
) {
    fun money(): Money = amount.toMoney(currency)

    /** The currency of the selected account. */
    val accountCurrency: CurrencyCode?
        get() = allAccounts.ifEmpty { accounts }.firstOrNull { it.id == accountId }?.currency

    val chargeCurrency: CurrencyCode?
        get() = accountCurrency?.takeIf { kind != TransactionKind.TRANSFER && it != currency }

    /** The charge text for the account selected now; text kept for another currency is not shown or read. */
    val shownChargedText: String
        get() = chargedText.takeIf { chargedCurrency == null || chargedCurrency == chargeCurrency }.orEmpty()

    /** The whole text must be an amount: "9-30" is refused, never read as 930. */
    val chargedAmount: Money?
        get() = chargeCurrency?.let { MoneyParser.parseStrict(shownChargedText, it) }?.takeIf { it.minor > 0 }

    val invalidCharge: Boolean
        get() = chargeCurrency != null && shownChargedText.isNotBlank() && chargedAmount == null

    val visible: Boolean get() = phase != SheetPhase.Hidden

    /** Calm in-sheet progress while OCR / Gemini Nano runs after a scan. */
    val readingReceipt: Boolean get() = phase == SheetPhase.ReadingReceipt

    val editingId: Long? get() = (mode as? QuickAddMode.Edit)?.id

    /**
     * Why the transfer cannot be saved as it stands (core:model's [TransferRules]); null for a
     * valid transfer and for every other kind.
     */
    val transferProblem: TransferProblem?
        get() = if (kind != TransactionKind.TRANSFER) {
            null
        } else {
            TransferRules.check(accountId, toAccountId, currency, allAccounts.ifEmpty { accounts })
        }

    /**
     * The problem the sheet names under the accounts, if any. A missing side on a transfer the
     * user is still building is unfinished, not wrong, so it is named only for prefilled sheets.
     */
    val visibleTransferProblem: TransferProblem?
        get() = transferProblem?.takeIf {
            flagMissingDestination || (it != TransferProblem.NoDestination && it != TransferProblem.NoSource)
        }

    /**
     * Why the refund link, or the edit of a refunded expense, cannot be saved (core:model's
     * [RefundRules]); null when it can.
     */
    val refundProblem: RefundProblem?
        get() {
            val target = refundTarget
            if (kind == TransactionKind.INCOME && target != null) {
                if (target.gone) return RefundProblem.NotAnExpense
                return RefundRules.checkRefund(money(), date, target.expense, target.othersLinked)
            }
            val refunded = linkedRefunds ?: return null
            val model = when (kind) {
                TransactionKind.EXPENSE -> ModelKind.EXPENSE
                TransactionKind.INCOME -> ModelKind.INCOME
                TransactionKind.TRANSFER -> ModelKind.TRANSFER
            }
            return RefundRules.checkExpenseEdit(model, money(), refunded, date, firstRefundOn)
        }

    /** «€80 · refunded €30 · net cost €50» while editing a refunded expense. */
    val netCost: NetCost?
        get() {
            val refunded = linkedRefunds?.takeIf { it.minor > 0L } ?: return null
            if (kind != TransactionKind.EXPENSE || refunded.currency != currency) return null
            return NetCost(expense = money(), refunded = Money(minOf(refunded.minor, money().minor), currency))
        }

    /** The form is complete: an account, a positive amount, and for a transfer a valid target. */
    val formValid: Boolean
        get() = accountId != null &&
            money().minor > 0L &&
            transferProblem == null &&
            refundProblem == null && !invalidCharge

    /** Save is offered: a valid form while the user is editing (not reading, not already saving). */
    val canSave: Boolean get() = formValid && phase == SheetPhase.Editing
}
