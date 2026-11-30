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
 * plan already logged ([Transaction.recurringId]) belong to that plan. Merchants compare through
 * [DuplicateMatcher], so "NETFLIX.COM" and "Netflix" are one merchant here as in the inbox.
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
        val eligible = expenses.filter { tx ->
            tx.kind == TransactionKind.EXPENSE &&
                tx.toAccountId == null &&
                tx.refundOf == null &&
                tx.recurringId == null &&
                tx.amount.minor > 0L &&
                !tx.occurredAt.toLocalDate().isBefore(from) &&
                !tx.occurredAt.toLocalDate().isAfter(today) &&
                DuplicateMatcher.identifies(tx.merchant)
        }
        val buckets = eligible.groupBy { Triple(it.accountId, it.amount.currency, it.amount.minor) }
        return buckets.values
            .flatMap { bucket -> clusters(bucket) }
            .mapNotNull { cluster -> candidateOf(cluster, today, rules) }
            .filterNot { hasMatchingPlan(it.name, plans, today) }
            .sortedWith(compareByDescending<RecurringCandidate> { it.charges.last().date }.thenBy { it.key })
    }

    /**
     * The candidates the Recurring tab shows: not dismissed, and still without a plan. Plans are
     * read live, so a candidate disappears the moment its plan is saved, before the next scan.
     */
    fun visible(
        candidates: List<RecurringCandidate>,
        plans: List<Recurring>,
        dismissed: Set<String>,
        today: LocalDate,
    ): List<RecurringCandidate> =
        candidates.filter { it.key !in dismissed && !hasMatchingPlan(it.name, plans, today) }

    /**
     * True when a plan already covers [merchant]: a cost plan that is running, paused or ending,
     * whose name is the same merchant. A cancelled plan does not: the payment came back.
     */
    fun hasMatchingPlan(merchant: String, plans: List<Recurring>, today: LocalDate): Boolean =
        plans.any { plan ->
            plan.type != RecurringType.INCOME &&
                RecurringLifecycle.settle(plan, today).status != RecurringStatus.CANCELLED &&
                DuplicateMatcher.merchantsMatch(plan.name, merchant)
        }

    /** The key of a pattern: normalized merchant, account, amount and currency. */
    fun keyOf(merchant: String, accountId: Long, amount: Money): String =
        "${DuplicateMatcher.normalizeMerchant(merchant)}|$accountId|${amount.minor}|${amount.currency.value}"

    /** Groups one bucket (same account and amount) by merchant, matched the way the inbox matches. */
    private fun clusters(bucket: List<Transaction>): List<List<Transaction>> {
        val clusters = mutableListOf<MutableList<Transaction>>()
        for (tx in bucket.sortedWith(compareBy<Transaction> { it.occurredAt }.thenBy { it.id })) {
            val home = clusters.firstOrNull { DuplicateMatcher.merchantsMatch(it.first().merchant, tx.merchant) }
            if (home != null) home += tx else clusters += mutableListOf(tx)
        }
        return clusters
    }

    private fun candidateOf(cluster: List<Transaction>, today: LocalDate, rules: DetectionRules): RecurringCandidate? {
        if (cluster.size < rules.minCharges) return null
        val run = bestRun(cluster, rules) ?: return null
        val dates = run.map { it.occurredAt.toLocalDate() }
        val anchor = anchorOf(dates)
        val startMonth = YearMonth.from(dates.first())
        // The month after the run, counted from its first charge: a charge due on the 31st that
        // posted on the 2nd still belongs to the month before.
        val expected = onAnchor(startMonth.plusMonths(run.size.toLong()), anchor)
        if (ChronoUnit.DAYS.between(expected, today) > rules.staleAfterDays) return null
        var next = expected
        val monthly = Cycle(1, CycleUnit.MONTH)
        while (next.isBefore(today)) next = RecurrenceCalculator.next(next, monthly, anchor)
        val latest = run.last()
        // The shortest spelling names and keys the pattern: "Palestra Fitlab" rather than
        // "SUMUP *PALESTRA FITLAB", and a longer variant next month keeps the key. Among equal
        // spellings the latest one wins, as the user typed it last.
        val shortest = cluster.minOf { DuplicateMatcher.normalizeMerchant(it.merchant.orEmpty()).length }
        val named = cluster
            .filter { DuplicateMatcher.normalizeMerchant(it.merchant.orEmpty()).length == shortest }
            .minWith(compareBy<Transaction> { DuplicateMatcher.normalizeMerchant(it.merchant.orEmpty()) }
                .thenByDescending { it.occurredAt })
        val name = named.merchant.orEmpty().trim()
        return RecurringCandidate(
            key = keyOf(name, latest.accountId, latest.amount),
            name = name,
            amount = latest.amount,
            accountId = latest.accountId,
            categoryId = mostCommon(run.mapNotNull { it.categoryId }),
            charges = run.map { CandidateCharge(it.id, it.occurredAt.toLocalDate()) },
            nextDate = next,
            anchorDay = anchor,
        )
    }

    /**
     * The longest run of monthly charges that ends latest: from each charge, walk month by month
     * and take the charge within [DetectionRules.driftDays] of the expected day; a charge before
     * it (a second purchase that month) is skipped, a charge after it ends the run.
     */
    private fun bestRun(cluster: List<Transaction>, rules: DetectionRules): List<Transaction>? {
        var best: List<Transaction>? = null
        for (start in cluster.indices) {
            val first = cluster[start].occurredAt.toLocalDate()
            val startMonth = YearMonth.from(first)
            // A charge on the last day of a short month may be a month-end plan: 28 Feb, then 31 Mar.
            val anchors = buildSet {
                add(first.dayOfMonth)
                if (first.dayOfMonth == first.lengthOfMonth()) add(31)
            }
            val run = mutableListOf(cluster[start])
            for (index in start + 1 until cluster.size) {
                val date = cluster[index].occurredAt.toLocalDate()
                val month = startMonth.plusMonths(run.size.toLong())
                val expected = anchors.map { onAnchor(month, it) }
                val distance = expected.minOf { abs(ChronoUnit.DAYS.between(it, date)) }
                when {
                    distance <= rules.driftDays -> run += cluster[index]
                    date.isAfter(expected.max()) -> break
                    else -> Unit
                }
            }
            if (run.size < rules.minCharges) continue
            val current = best
            val better = current == null ||
                run.last().occurredAt > current.last().occurredAt ||
                (run.last().occurredAt == current.last().occurredAt && run.size > current.size)
            if (better) best = run.toList()
        }
        return best
    }

    /**
     * The day of month the charges fall on: the day that explains most of them once clamped to
     * each month (31 explains 31 Jan, 28 Feb, 31 Mar). A tie goes to the latest charge's day.
     */
    private fun anchorOf(dates: List<LocalDate>): Int {
        val options = buildSet {
            dates.forEach { add(it.dayOfMonth) }
            if (dates.any { it.dayOfMonth == it.lengthOfMonth() }) add(31)
        }
        val latestDay = dates.last().dayOfMonth
        return options.maxWith(
            compareBy<Int> { anchor -> dates.count { it.dayOfMonth == min(anchor, it.lengthOfMonth()) } }
                .thenBy { if (it == latestDay) 1 else 0 }
                .thenBy { it },
        )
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
