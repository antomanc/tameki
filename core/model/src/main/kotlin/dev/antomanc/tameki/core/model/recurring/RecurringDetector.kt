package dev.antomanc.tameki.core.model.recurring

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.capture.DuplicateMatcher
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.min

/** One journal charge that supports a [RecurringCandidate]. */
data class CandidateCharge(
    val transactionId: Long,
    val date: LocalDate,
)

/**
 * A monthly payment the journal suggests but no plan covers yet: the same merchant, account and
 * amount charged in consecutive months. [key] names the pattern (merchant, account, amount and
 * currency), so a dismissal hides this pattern only: the same merchant at a new price is a new key.
 * [charges] are the run that justifies it, oldest first. [nextDate] is the first renewal on or
 * after the scan day, on [anchorDay].
 */
data class RecurringCandidate(
    val key: String,
    val name: String,
    val amount: Money,
    val accountId: Long,
    val categoryId: Long?,
    val charges: List<CandidateCharge>,
    val nextDate: LocalDate,
    val anchorDay: Int,
) {
    val cycle: Cycle get() = Cycle(1, CycleUnit.MONTH)

    /** What the user saw when tapping Add, including evidence and prefill fields. */
    val revision: String
        get() = "$name|$categoryId|$nextDate|$anchorDay|" +
            charges.joinToString(",") { "${it.transactionId}:${it.date}" }
}

/** Thresholds of [RecurringDetector], in one place so tests can name them. */
data class DetectionRules(
    /** Charges in consecutive months before a pattern is suggested. */
    val minCharges: Int = 3,
    /**
     * Days a charge may land away from its expected day: a debit due on a Saturday posts on
     * Monday, a holiday adds one more.
     */
    val driftDays: Int = 4,
    /** How far back a scan reads the journal: a year of monthly charges and the month before it. */
    val lookbackMonths: Long = 13,
    /**
     * Days past the expected next charge after which the pattern is over (the user cancelled it):
     * the drift, plus a week for a charge the user has not logged yet.
     */
    val staleAfterDays: Int = 11,
)

/**
 * Finds monthly payments in the journal that no recurring plan covers yet (pure). Only expenses
 * count: transfers and refunds (income linked with `refundOf`) never form a pattern, and charges a
 * plan already logged ([Transaction.recurringId]) belong to that plan. Merchant identity uses
 * the statement descriptors and normalization from [DuplicateMatcher].
 */
object RecurringDetector {
    /** The first day a scan on [today] needs to read. */
    fun lookbackStart(today: LocalDate, rules: DetectionRules = DetectionRules()): LocalDate =
        today.minusMonths(rules.lookbackMonths)

    fun detect(
        expenses: List<Transaction>,
        plans: List<Recurring>,
        today: LocalDate,
        rules: DetectionRules = DetectionRules(),
    ): List<RecurringCandidate> {
        val from = lookbackStart(today, rules)
        val buckets = expenses.asSequence()
            .filter { eligible(it, from, today) }
            .mapNotNull { tx -> DuplicateMatcher.recurringIdentity(tx.merchant)?.let { it to tx } }
            .groupBy({ (merchant, tx) -> Triple(merchant, tx.accountId, tx.amount) }, { it.second })
        return buckets.values
            .mapNotNull { candidateOf(it, today, rules) }
            .filterNot { hasMatchingPlan(it, plans, today) }
            .sortedWith(compareByDescending<RecurringCandidate> { it.charges.last().date }.thenBy { it.key })
    }

    private fun eligible(tx: Transaction, from: LocalDate, today: LocalDate): Boolean =
        tx.kind == TransactionKind.EXPENSE && tx.toAccountId == null && tx.refundOf == null &&
            tx.recurringId == null && tx.amount.minor > 0L && tx.occurredAt.toLocalDate() in from..today

    private fun identityKey(key: String): String {
        val merchant = key.substringBefore('|')
        val suffix = key.substringAfter('|', "")
        return "${DuplicateMatcher.recurringIdentity(merchant) ?: merchant}|$suffix"
    }

    fun visible(
        candidates: List<RecurringCandidate>,
        plans: List<Recurring>,
        dismissed: Set<String>,
        today: LocalDate,
    ): List<RecurringCandidate> {
        val identities = dismissed.mapTo(hashSetOf(), ::identityKey)
        return candidates.filter {
            identityKey(it.key) !in identities && !hasMatchingPlan(it, plans, today)
        }
    }

    /** An accountless plan can cover this amount on any account. */
    private fun hasMatchingPlan(candidate: RecurringCandidate, plans: List<Recurring>, today: LocalDate): Boolean =
        plans.any { plan ->
            plan.type != RecurringType.INCOME &&
                RecurringLifecycle.settle(plan, today).status != RecurringStatus.CANCELLED &&
                plan.amount == candidate.amount && plan.cycle == candidate.cycle &&
                (plan.accountId == null || plan.accountId == candidate.accountId) &&
                DuplicateMatcher.recurringIdentity(plan.name) == DuplicateMatcher.recurringIdentity(candidate.name)
        }

    fun merchantIdentity(candidate: RecurringCandidate): String? = DuplicateMatcher.recurringIdentity(candidate.name)

    fun keyOf(merchant: String, accountId: Long, amount: Money): String =
        "${DuplicateMatcher.normalizeMerchant(merchant)}|$accountId|${amount.minor}|${amount.currency.value}"

    /** Verify only the rows the cache cited, keeping their original billing assignment. */
    fun revalidate(
        candidate: RecurringCandidate,
        rows: Map<Long, Transaction>,
        today: LocalDate,
        rules: DetectionRules = DetectionRules(),
    ): RecurringCandidate? {
        if (candidate.charges.size < rules.minCharges) return null
        val anchor = candidate.anchorDay
        val from = lookbackStart(today, rules)
        val identity = DuplicateMatcher.recurringIdentity(candidate.name)
        val transactions = candidate.charges.map { charge ->
            val row = rows[charge.transactionId] ?: return null
            if (!eligible(row, from, today) || row.amount != candidate.amount ||
                row.accountId != candidate.accountId || row.occurredAt.toLocalDate() != charge.date ||
                DuplicateMatcher.recurringIdentity(row.merchant) != identity
            ) return null
            row
        }
        val months = candidate.charges.map { billingMonth(it.date, anchor, rules) ?: return null }
        if (!months.zipWithNext().all { (a, b) -> a.plusMonths(1) == b }) return null
        val next = nextDate(months.last(), anchor, today, rules) ?: return null
        return candidate.copy(nextDate = next, categoryId = mostCommon(transactions.mapNotNull { it.categoryId }))
    }

    private data class Run(val rows: List<Transaction>, val lastMonth: YearMonth, val anchor: Int, val drift: Long)

    private fun candidateOf(cluster: List<Transaction>, today: LocalDate, rules: DetectionRules): RecurringCandidate? {
        if (cluster.size < rules.minCharges) return null
        val run = bestRun(cluster, rules) ?: return null
        val next = nextDate(run.lastMonth, run.anchor, today, rules) ?: return null
        val latest = run.rows.last()
        val name = cluster.map { it to DuplicateMatcher.normalizeMerchant(it.merchant.orEmpty()) }
            .minWith(compareBy<Pair<Transaction, String>> { it.second.length }
                .thenBy { it.second }.thenByDescending { it.first.occurredAt }.thenByDescending { it.first.id })
            .first.merchant.orEmpty().trim()
        return RecurringCandidate(
            key = keyOf(name, latest.accountId, latest.amount),
            name = name,
            amount = latest.amount,
            accountId = latest.accountId,
            categoryId = mostCommon(run.rows.mapNotNull { it.categoryId }),
            charges = run.rows.map { CandidateCharge(it.id, it.occurredAt.toLocalDate()) },
            nextDate = next,
            anchorDay = run.anchor,
        )
    }

    private fun nextDate(lastMonth: YearMonth, anchor: Int, today: LocalDate, rules: DetectionRules): LocalDate? {
        val month = lastMonth.plusMonths(1)
        val expected = onAnchor(month, anchor)
        if (ChronoUnit.DAYS.between(expected, today) > rules.staleAfterDays) return null
        val currentMonth = maxOf(month, YearMonth.from(today))
        val next = onAnchor(currentMonth, anchor)
        return if (next < today) onAnchor(currentMonth.plusMonths(1), anchor) else next
    }

    private fun billingMonth(date: LocalDate, anchor: Int, rules: DetectionRules): YearMonth? {
        val month = YearMonth.from(date)
        return listOf(month.minusMonths(1), month, month.plusMonths(1))
            .minBy { distance(it, anchor, date) }
            .takeIf { distance(it, anchor, date) <= rules.driftDays }
    }

    private fun distance(month: YearMonth, anchor: Int, date: LocalDate): Long =
        abs(ChronoUnit.DAYS.between(onAnchor(month, anchor), date))

    private fun bestRun(cluster: List<Transaction>, rules: DetectionRules): Run? {
        val priority = compareBy<Run> { it.rows.last().occurredAt }
            .thenBy { it.rows.size }
            // With the same evidence, prefer a run starting in its first charge's own month
            // over one that assigns that charge to the following month.
            .thenBy { run ->
                val firstMonth = run.lastMonth.minusMonths(run.rows.lastIndex.toLong())
                firstMonth == YearMonth.from(run.rows.first().occurredAt)
            }
            .thenByDescending { it.drift }
            .thenBy { it.anchor }
        var best: Run? = null
        for (anchor in 1..31) {
            val byMonth = cluster.mapNotNull { row ->
                billingMonth(row.occurredAt.toLocalDate(), anchor, rules)?.let { it to row }
            }.groupBy({ it.first }, { it.second }).toSortedMap()
            val rows = mutableListOf<Transaction>()
            var previous: YearMonth? = null
            var drift = 0L
            var exact = false
            for ((month, charges) in byMonth) {
                if (previous?.plusMonths(1) != month) {
                    rows.clear()
                    drift = 0
                    exact = false
                }
                previous = month
                val charge = charges.minWith(compareBy<Transaction> {
                    distance(month, anchor, it.occurredAt.toLocalDate())
                }.thenByDescending { it.occurredAt }.thenByDescending { it.id })
                val offset = distance(month, anchor, charge.occurredAt.toLocalDate())
                rows += charge
                drift += offset
                // Require at least one payment on its scheduled day. An invented midpoint
                // between two punctual charges and one week-off purchase is weak evidence.
                exact = exact || offset == 0L
                if (rows.size >= rules.minCharges && exact) {
                    val run = Run(rows.toList(), month, anchor, drift)
                    if (best?.let { priority.compare(run, it) > 0 } != false) best = run
                }
            }
        }
        return best
    }

    private fun onAnchor(month: YearMonth, anchor: Int): LocalDate = month.atDay(min(anchor, month.lengthOfMonth()))

    /** The most frequent value, the latest one on a tie; null for none. */
    private fun mostCommon(values: List<Long>): Long? {
        if (values.isEmpty()) return null
        val counts = values.groupingBy { it }.eachCount()
        val top = counts.values.max()
        return values.last { counts[it] == top }
    }
}
