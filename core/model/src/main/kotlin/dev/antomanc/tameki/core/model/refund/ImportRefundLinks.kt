package dev.antomanc.tameki.core.model.refund

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.LocalDate

/** One row of an imported file, as far as refund links go. */
data class ImportRow(
    /** The row's file-local id (`id` column / field); null when it has none. */
    val ref: String?,
    /** The [ref] of the expense this row refunds (`refund_of`); null for most rows. */
    val refundOfRef: String?,
    val kind: TransactionKind,
    val amount: Money?,
    val on: LocalDate?,
)

/** Why a `refund_of` in a file was not kept. The row is still imported, as plain income. */
enum class ImportLinkIssue {
    /** No expense in the file has that id. */
    UNKNOWN_TARGET,

    /** Only income can refund an expense. */
    NOT_INCOME,

    /**
     * The refund breaks [RefundRules.checkRefund] (another currency, too much, dated before), or
     * the refund or its expense has no date to check that with.
     */
    INVALID,
}

/** Which rows refund which, by index in the file, and which links were dropped. */
data class ImportLinks(
    val targets: Map<Int, Int> = emptyMap(),
    val issues: Map<Int, ImportLinkIssue> = emptyMap(),
)

/**
 * Resolves the refund links of an imported file (CSV or AI JSON). Pure.
 *
 * Ids are local to the file: a JSON or CSV export writes each movement's id and, for a refund, the
 * id of its expense, so the pair survives a round trip into a fresh install. Links are checked with
 * the same [RefundRules] as the sheet, refunds in date order, so two refunds that together pass
 * their expense keep only the first.
 */
object ImportRefundLinks {
    /**
     * [resolve] over only the rows that will actually be written ([saved], by index in [rows]):
     * a refund whose expense row is skipped (an unknown account, a blocking problem) loses its
     * link here, with [ImportLinkIssue.UNKNOWN_TARGET], instead of silently at write time. Rows
     * left out get no issue of their own. Indices in the result are indices in [rows].
     */
    fun resolveSaved(rows: List<ImportRow>, saved: Set<Int>): ImportLinks {
        val kept = rows.indices.filter { it in saved }
        val inner = resolve(kept.map(rows::get))
        return ImportLinks(
            targets = inner.targets.entries.associate { (refund, expense) -> kept[refund] to kept[expense] },
            issues = inner.issues.entries.associate { (refund, issue) -> kept[refund] to issue },
        )
    }

    fun resolve(rows: List<ImportRow>): ImportLinks {
        val byRef = mutableMapOf<String, Int>()
        rows.forEachIndexed { index, row ->
            val ref = row.ref?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEachIndexed
            // A repeated id is ambiguous: neither copy can be a target.
            byRef[ref] = if (ref in byRef) -1 else index
        }
        val targets = mutableMapOf<Int, Int>()
        val issues = mutableMapOf<Int, ImportLinkIssue>()
        val linked = mutableMapOf<Int, Long>()
        val refunds = rows.withIndex()
            .filter { !it.value.refundOfRef.isNullOrBlank() }
            .sortedWith(compareBy({ it.value.on ?: LocalDate.MIN }, { it.index }))
        for ((index, row) in refunds) {
            if (row.kind != TransactionKind.INCOME) {
                issues[index] = ImportLinkIssue.NOT_INCOME
                continue
            }
            val target = byRef[row.refundOfRef?.trim()]?.takeIf { it >= 0 && it != index }
            val expenseRow = target?.let(rows::get)
            val expenseAmount = expenseRow?.amount
            if (target == null || expenseRow == null || expenseRow.kind != TransactionKind.EXPENSE || expenseAmount == null) {
                issues[index] = ImportLinkIssue.UNKNOWN_TARGET
                continue
            }
            val amount = row.amount
            // Both days must be known: a missing one would be filled in later (today, say) and
            // could put the refund before its expense.
            val expenseDay = expenseRow.on
            if (row.on == null || expenseDay == null) {
                issues[index] = ImportLinkIssue.INVALID
                continue
            }
            val expense = Transaction(
                kind = TransactionKind.EXPENSE,
                amount = expenseAmount,
                accountId = 0L,
                occurredAt = expenseDay.atStartOfDay(),
            )
            val others = Money(linked[target] ?: 0L, expenseAmount.currency)
            if (amount == null || RefundRules.checkRefund(amount, row.on, expense, others) != null) {
                issues[index] = ImportLinkIssue.INVALID
                continue
            }
            linked[target] = others.minor + amount.minor
            targets[index] = target
        }
        return ImportLinks(targets, issues)
    }
}
