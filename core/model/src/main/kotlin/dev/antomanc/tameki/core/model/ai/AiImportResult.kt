package dev.antomanc.tameki.core.model.ai

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import java.time.LocalDate

/**
 * Stable problem identity for UI localisation. [Problem.message] stays English for logs/tests;
 * screens map [code] (+ optional [arg]) to IT/EN strings.
 */
enum class ProblemCode {
    NO_JSON,
    INVALID_JSON,
    MISSING_VERSION,
    VERSION_NOT_NUMBER,
    UNSUPPORTED_VERSION,
    EXPECTED_OBJECT,
    UNKNOWN_KIND,
    MISSING_AMOUNT,
    AMOUNT_TYPE,
    CANNOT_PARSE_AMOUNT,

    /**
     * A lone separator with three digits after it ("1,000", "1.234"): a thousands mark in one
     * country, a decimal mark in another. The row is refused until the amount is written
     * unambiguously (`1000.00`); [Problem.arg] is the value as written.
     */
    AMBIGUOUS_AMOUNT,
    /** The amount has more decimals than its currency; [Problem.arg] is the value as written. */
    AMOUNT_TOO_PRECISE,
    /** The amount is beyond what the app stores; [Problem.arg] is the value as written. */
    AMOUNT_TOO_LARGE,
    MISSING_NAME,
    MISSING_CYCLE_DEFAULT,
    UNRECOGNIZED_CYCLE,
    INVALID_DATE,
    INVALID_TIME,
    UNKNOWN_CATEGORY,
    UNKNOWN_ACCOUNT,
    NO_ACCOUNT,
    /** A transfer without a known destination account (`to_account`). */
    TRANSFER_NO_DESTINATION,
    /** A transfer whose source and destination are the same account. */
    TRANSFER_SAME_ACCOUNT,
    /** A transfer between accounts, or with an amount, in different currencies; [Problem.arg] names them. */
    TRANSFER_CURRENCY_MISMATCH,
    /**
     * `refund_of` names no expense in the same paste, sits on a row that is not income, or would
     * refund more than the expense (or another currency): the row imports as plain income.
     * [Problem.arg] is the id it named.
     */
    REFUND_LINK_IGNORED,
    CHARGED_AMOUNT_IGNORED,
}

data class Problem(
    val path: String,
    val message: String,
    val code: ProblemCode,
    /** Optional detail for localisation (category/account name, raw value, version…). */
    val arg: String? = null,
)

data class SubscriptionDraft(
    /** Blank when the paste gave none: the row is shown with that problem instead of vanishing. */
    val name: String,
    /** Null when the paste gave no readable amount (see the problems at `subscriptions[i].amount`). */
    val amount: Money?,
    val cycle: Cycle,
    val nextDate: LocalDate?,
    val trialEndsOn: LocalDate?,
    val categoryHint: String?,
    val cancelUrl: String?,
)

/**
 * Lenient AI paste outcome: usable drafts plus per-path problems for the preview UI.
 * Never throws — malformed chatbot output must still show something actionable.
 */
data class AiImportResult(
    val transactions: List<TransactionDraft> = emptyList(),
    val subscriptions: List<SubscriptionDraft> = emptyList(),
    val problems: List<Problem> = emptyList(),
    /**
     * The position in the pasted `transactions` array of each draft in [transactions], same
     * order. A problem's path (`transactions[2].date`) names that position, not the draft's place
     * in the list: an entry that is not an object has no draft, and the drafts after it shift.
     */
    val transactionIndices: List<Int> = transactions.indices.toList(),
    /** Like [transactionIndices], for [subscriptions]. */
    val subscriptionIndices: List<Int> = subscriptions.indices.toList(),
)
