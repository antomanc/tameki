package dev.antomanc.tameki.core.model.repository

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import java.io.File
import java.time.LocalDate

/**
 * Schedules local reminders for renewals and trial endings.
 * WorkManager (or AlarmManager) implements this in app/core:data — domain only needs the contract.
 */
interface ReminderScheduler {
    /** Ensures the daily renewal/trial worker is registered. */
    suspend fun ensureDailyWorker()
    suspend fun scheduleRecurringReminder(recurringId: Long, on: LocalDate, daysBefore: Int)
    suspend fun cancelRecurringReminder(recurringId: Long)
    suspend fun scheduleTrialEnding(recurringId: Long, endsOn: LocalDate)
    suspend fun cancelTrialEnding(recurringId: Long)
}

/**
 * Logs the auto-log charges that are due and not logged yet, the same work the daily worker does.
 * Callers that are about to stop a plan's worker (pause, cancel) run it first, so a charge already
 * due is not lost when the plan later renews from today.
 */
interface AutoLogger {
    /** Logs every auto-log charge due by [today]; returns how many transactions were written. */
    suspend fun logDueCharges(today: LocalDate): Int

    /**
     * Makes the charge of plan [recurringId] already auto-logged on [on], if there is one, the
     * plan's final charge of [amount]: its amount is corrected when the user confirmed a different
     * one, unless it is split or its linked refunds already give back more than [amount] (an
     * expense never drops below its refunds; it then keeps its logged amount). Returns true when
     * such a charge exists, false when nothing was logged on that day.
     */
    suspend fun recordFinalCharge(recurringId: Long, on: LocalDate, amount: Money): Boolean

    /** Refunds already linked to the auto-logged charge on this day. */
    suspend fun finalChargeRefunds(recurringId: Long, on: LocalDate): Money?
}

/**
 * Encrypted backup of JSON + receipt files.
 * AES-GCM with a key derived via PBKDF2-HMAC-SHA256 (310k iterations) from the user password.
 */
interface BackupService {
    suspend fun export(destination: File, password: CharArray)
    suspend fun import(source: File, password: CharArray)

    /** Schedule periodic auto-backup into a user-chosen SAF folder; stores [password] for the worker. */
    suspend fun scheduleAutoBackup(folderTreeUri: String, password: CharArray)
    suspend fun cancelAutoBackup()
}

/**
 * Stores the auto-backup password encrypted at rest (Android Keystore AES-GCM in production).
 */
interface BackupPasswordStore {
    suspend fun save(password: CharArray)
    suspend fun load(): CharArray?
    suspend fun clear()
}

/** Logical CSV columns the importer understands. */
object CsvColumns {
    const val DATE = "date"
    const val AMOUNT = "amount"
    const val CURRENCY = "currency"
    const val MERCHANT = "merchant"
    const val CATEGORY = "category"
    const val NOTE = "note"
    const val ACCOUNT = "account"
    const val KIND = "kind"
    const val TAGS = "tags"

    /** Transfer only: the account that receives the money. */
    const val TO_ACCOUNT = "to_account"

    /** A row id local to the file, so a refund can name its expense. Tameki's own export writes it. */
    const val ID = "id"

    /** Income only: the [ID] of the expense in the same file this refund gives back. */
    const val REFUND_OF = "refund_of"
    const val CHARGED_AMOUNT = "charged_amount"
    const val CHARGED_CURRENCY = "charged_currency"
}

/** How signed amounts map to expense/income when [CsvColumns.KIND] is absent. */
enum class CsvSignConvention {
    /** Negative amounts are expenses (bank-statement style). Default. */
    NegativeIsExpense,
    /** Negative amounts are income. */
    NegativeIsIncome,
}

/** Explicit date pattern for ambiguous numeric dates like 04/05/2026. */
enum class CsvDateFormat {
    ISO,
    /** day/month/year (EU). */
    DMY,
    /** month/day/year (US). */
    MDY,
}

data class CsvImportOptions(
    val signConvention: CsvSignConvention = CsvSignConvention.NegativeIsExpense,
    /** When null, auto-detected from the date column (day>12 decides; else device locale). */
    val dateFormat: CsvDateFormat? = null,
)

data class CsvProblem(
    val lineNumber: Int,
    val kind: CsvProblemKind,
    /** The offending cell or column key, when naming it makes the message concrete. */
    val detail: String? = null,
)

/** Every CSV import problem the user can be shown; localised in the settings feature. */
enum class CsvProblemKind {
    EMPTY_FILE,
    MISSING_MAPPING,
    UNPARSEABLE_DATE,
    MISSING_DATE,
    UNPARSEABLE_CURRENCY,
    UNPARSEABLE_AMOUNT,
    MISSING_AMOUNT,
    UNKNOWN_ACCOUNT,
    UNKNOWN_KIND,

    /** A transfer row with no destination, or one naming no account ([CsvProblem.detail]). */
    TRANSFER_NO_DESTINATION,

    /** A transfer row whose source and destination are the same account. */
    TRANSFER_SAME_ACCOUNT,

    /** A transfer row across currencies; [CsvProblem.detail] names them ("EUR → USD"). */
    TRANSFER_CURRENCY_MISMATCH,

    /**
     * A `refund_of` that cannot be kept (no such expense in the file, not income, another
     * currency, more than the expense). Not blocking: the row imports as plain income.
     */
    REFUND_LINK_IGNORED,
    CHARGED_AMOUNT_IGNORED,
}

data class CsvParsedRow(
    val lineNumber: Int,
    val date: LocalDate?,
    val amount: Money?,
    val currency: CurrencyCode?,
    val merchant: String?,
    val category: String?,
    val note: String?,
    val account: String?,
    val kind: String? = null,
    val tags: String? = null,
    val toAccount: String? = null,
    val problems: List<CsvProblem> = emptyList(),
    val ref: String? = null,
    val refundOf: String? = null,
    val chargedAmount: Money? = null,
)

data class CsvImportPreview(
    val rows: List<CsvParsedRow>,
    val problems: List<CsvProblem>,
    /** Date format that will be used (resolved from [CsvImportOptions.dateFormat] or auto-detect). */
    val resolvedDateFormat: CsvDateFormat = CsvDateFormat.ISO,
)

data class CsvImportResult(
    val imported: Int,
    val skippedDuplicates: Int,
    /**
     * Refunds imported whose valid `refund_of` could not be restored (their expense was skipped,
     * or repeats more than one stored row): they are plain income now.
     */
    val unlinkedRefunds: Int = 0,
)

/**
 * CSV import with column mapping and CSV export for migration.
 * [columnMapping] maps [CsvColumns] keys to header names in the file.
 */
interface CsvService {
    suspend fun exportTransactions(destination: File)
    suspend fun previewImport(
        source: File,
        columnMapping: Map<String, String>,
        options: CsvImportOptions = CsvImportOptions(),
    ): CsvImportPreview
    suspend fun importTransactions(
        source: File,
        columnMapping: Map<String, String>,
        options: CsvImportOptions = CsvImportOptions(),
    ): CsvImportResult
}
