package dev.antomanc.tameki.feature.aibridge

import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.ai.Problem
import dev.antomanc.tameki.core.model.ai.ProblemCode
import dev.antomanc.tameki.core.model.ai.SubscriptionDraft
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.CategoryMatcher
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringStatus
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.TransferProblem
import dev.antomanc.tameki.core.model.entity.TransferRules
import dev.antomanc.tameki.core.model.entity.validChargeFor
import dev.antomanc.tameki.core.model.recurring.RecurringLifecycle
import dev.antomanc.tameki.core.model.refund.ImportLinks
import dev.antomanc.tameki.core.model.refund.ImportRefundLinks
import dev.antomanc.tameki.core.model.refund.ImportRow
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Resolves AI drafts against local categories/accounts for preview and import. */
object AiDraftMapper {
    data class ResolvedTransaction(
        val draft: TransactionDraft,
        val categoryId: Long?,
        val accountId: Long?,
        val problems: List<Problem>,
        /** TRANSFER only: the destination resolved from `to_account`, never guessed. */
        val toAccountId: Long? = null,
        val accountCurrency: CurrencyCode? = null,
    )

    data class ResolvedSubscription(
        val draft: SubscriptionDraft,
        val categoryId: Long?,
        val problems: List<Problem>,
    )

    fun resolveTransaction(
        draft: TransactionDraft,
        categories: List<Category>,
        accounts: List<Account>,
        merchantMemory: Map<String, Long> = emptyMap(),
        path: String = "transaction",
    ): ResolvedTransaction {
        val problems = mutableListOf<Problem>()
        val amount = draft.amount
        if (amount == null || amount.minor <= 0) {
            problems += Problem(path, "Missing amount", ProblemCode.MISSING_AMOUNT)
        }
        val categoryId = draft.categoryHint?.let { hint ->
            CategoryMatcher.match(hint, categories, merchantMemory, draft.merchant)
        }
        if (draft.categoryHint != null && categoryId == null) {
            problems += Problem(
                path,
                "Unknown category “${draft.categoryHint}”",
                ProblemCode.UNKNOWN_CATEGORY,
                draft.categoryHint,
            )
        }
        val transfer = draft.kind == TransactionKind.TRANSFER
        val accountId = draft.accountHint?.let { hint ->
            accounts.firstOrNull { it.name.equals(hint, ignoreCase = true) }?.id
        } ?: if (transfer) {
            // A transfer never borrows the first account as its source: without a named source
            // the row carries NO_ACCOUNT and is skipped until the user picks one.
            null
        } else {
            accounts.firstOrNull()?.id
        }
        if (draft.accountHint != null && accounts.none { it.name.equals(draft.accountHint, ignoreCase = true) }) {
            problems += Problem(
                path,
                "Unknown account “${draft.accountHint}”",
                ProblemCode.UNKNOWN_ACCOUNT,
                draft.accountHint,
            )
        }
        if (accountId == null) {
            problems += Problem(path, "No account", ProblemCode.NO_ACCOUNT)
        }
        val toAccountId = if (transfer) {
            TransferRules.accountByHint(draft.toAccountHint, accounts)?.id
        } else {
            null
        }
        problems += transferProblems(draft, accountId, toAccountId, accounts, path)
        return ResolvedTransaction(
            draft, categoryId, accountId, problems, toAccountId,
            accounts.firstOrNull { it.id == accountId }?.currency,
        )
    }

    /** Problem codes owned by the transfer rule; recomputed whenever the row's accounts change. */
    val transferCodes: Set<ProblemCode> = setOf(
        ProblemCode.TRANSFER_NO_DESTINATION,
        ProblemCode.TRANSFER_SAME_ACCOUNT,
        ProblemCode.TRANSFER_CURRENCY_MISMATCH,
    )

    /**
     * The transfer rule applied to one AI row: a transfer with no valid destination is reported
     * (and so skipped by the import) instead of being booked on one side only. Without a source
     * account the row already carries [ProblemCode.NO_ACCOUNT], so nothing more is said here.
     */
    fun transferProblems(
        draft: TransactionDraft,
        accountId: Long?,
        toAccountId: Long?,
        accounts: List<Account>,
        path: String,
    ): List<Problem> {
        if (draft.kind != TransactionKind.TRANSFER || accountId == null) return emptyList()
        val problem = TransferRules.check(accountId, toAccountId, draft.amount?.currency, accounts)
            ?: return emptyList()
        return listOf(
            when (problem) {
                // Hints resolve to active accounts only, so an archived name reads as unknown.
                TransferProblem.NoDestination, TransferProblem.ArchivedDestination -> Problem(
                    "$path.to_account",
                    "No destination account",
                    ProblemCode.TRANSFER_NO_DESTINATION,
                    draft.toAccountHint?.trim()?.takeIf { it.isNotEmpty() },
                )
                // Only reachable with a source id outside [accounts]; NO_ACCOUNT names it.
                TransferProblem.NoSource -> Problem(path, "No account", ProblemCode.NO_ACCOUNT)
                TransferProblem.SameAccount -> Problem(
                    "$path.to_account",
                    "Same source and destination account",
                    ProblemCode.TRANSFER_SAME_ACCOUNT,
                )
                is TransferProblem.AccountCurrenciesDiffer -> Problem(
                    "$path.to_account",
                    "Accounts use different currencies",
                    ProblemCode.TRANSFER_CURRENCY_MISMATCH,
                    "${problem.from.value} → ${problem.to.value}",
                )
                is TransferProblem.AmountCurrencyDiffers -> Problem(
                    "$path.currency",
                    "Amount currency differs from the accounts'",
                    ProblemCode.TRANSFER_CURRENCY_MISMATCH,
                    "${problem.amount.value} → ${problem.accounts.value}",
                )
            },
        )
    }

    fun resolveSubscription(
        draft: SubscriptionDraft,
        categories: List<Category>,
        path: String = "subscription",
    ): ResolvedSubscription {
        val problems = mutableListOf<Problem>()
        if (draft.name.isBlank()) {
            problems += Problem(path, "Missing name", ProblemCode.MISSING_NAME)
        }
        val amount = draft.amount
        if (amount == null || amount.minor <= 0) {
            problems += Problem(path, "Missing amount", ProblemCode.MISSING_AMOUNT)
        }
        val categoryId = draft.categoryHint?.let { CategoryMatcher.match(it, categories, emptyMap(), null) }
        if (draft.categoryHint != null && categoryId == null) {
            problems += Problem(
                path,
                "Unknown category “${draft.categoryHint}”",
                ProblemCode.UNKNOWN_CATEGORY,
                draft.categoryHint,
            )
        }
        return ResolvedSubscription(draft, categoryId, problems)
    }

    fun chargedAmount(resolved: ResolvedTransaction): Money? {
        val draft = resolved.draft
        val original = draft.amount ?: return null
        return draft.chargedAmount?.takeIf { it.validChargeFor(draft.kind, original.currency, resolved.accountCurrency) }
    }

    fun toTransaction(
        resolved: ResolvedTransaction,
        clock: Clock,
        source: TransactionSource = TransactionSource.AI_IMPORT,
    ): Transaction? {
        val amount = resolved.draft.amount ?: return null
        val accountId = resolved.accountId ?: return null
        if (amount.minor <= 0) return null
        if (resolved.problems.any { it.code.blocking }) return null
        val transfer = resolved.draft.kind == TransactionKind.TRANSFER
        // Belt and braces: a transfer without a distinct destination is never written one-sided.
        if (transfer && (resolved.toAccountId == null || resolved.toAccountId == accountId)) return null
        val occurred = resolved.draft.occurredAt
            ?: LocalDateTime.of(LocalDate.now(clock), LocalTime.NOON)
        return Transaction(
            kind = resolved.draft.kind,
            amount = amount,
            chargedAmount = chargedAmount(resolved),
            accountId = accountId,
            toAccountId = if (transfer) resolved.toAccountId else null,
            categoryId = if (transfer) null else resolved.categoryId,
            merchant = resolved.draft.merchant,
            note = resolved.draft.note,
            occurredAt = occurred,
            source = source,
        )
    }

    /**
     * What an import of [resolved] writes: each row's transaction (null = skipped), the refund
     * links among the rows actually written ([ImportRefundLinks.resolveSaved], on their final
     * dates), and the refund rows whose link is dropped because their expense will not be
     * written, by row index with the `refund_of` they named. The preview warns with the same plan
     * the import writes.
     */
    data class ImportPlan(
        val rows: List<Transaction?>,
        val links: ImportLinks,
        val droppedLinks: Map<Int, String>,
    )

    fun importPlan(resolved: List<ResolvedTransaction>, clock: Clock): ImportPlan {
        val rows = resolved.map { toTransaction(it, clock) }
        val saved = rows.indices.filter { rows[it] != null }.toSet()
        val importRows = resolved.mapIndexed { index, r ->
            ImportRow(
                ref = r.draft.ref,
                refundOfRef = r.draft.refundOfRef,
                kind = r.draft.kind,
                amount = r.draft.amount,
                on = rows[index]?.occurredAt?.toLocalDate(),
            )
        }
        val links = ImportRefundLinks.resolveSaved(importRows, saved)
        val dropped = links.issues.keys.mapNotNull { index ->
            resolved[index].draft.refundOfRef?.let { index to it }
        }.toMap()
        return ImportPlan(rows, links, dropped)
    }

    fun toRecurring(
        resolved: ResolvedSubscription,
        clock: Clock,
        defaultRemindDays: Int = 2,
    ): Recurring? {
        if (resolved.problems.any { it.code.blocking }) return null
        val amount = resolved.draft.amount ?: return null
        if (resolved.draft.name.isBlank() || amount.minor <= 0) return null
        val today = LocalDate.now(clock)
        val next = resolved.draft.nextDate ?: today.plusMonths(1)
        val draft = Recurring(
            type = RecurringType.SUBSCRIPTION,
            name = resolved.draft.name,
            amount = amount,
            cycle = resolved.draft.cycle,
            // The first charge is not known; today, or the next charge when the model gave one in
            // the past, so the next charge never comes before the first.
            startDate = minOf(today, next),
            nextDate = next,
            trialEndsOn = resolved.draft.trialEndsOn,
            status = RecurringStatus.ACTIVE,
            categoryId = resolved.categoryId,
            cancelUrl = resolved.draft.cancelUrl,
            remindDaysBefore = defaultRemindDays,
            // The billing day is the next charge's day: today's day says nothing about it.
            anchorDay = next.dayOfMonth,
        )
        // Same rules as a plan saved from the form: a past next date rolls forward on its day,
        // and the status is TRIAL exactly while the trial runs.
        return RecurringLifecycle.edit(previous = null, draft = draft, today = today)
    }
}

/** Whether a problem blocks import until the user fixes it. */
internal val ProblemCode.blocking: Boolean
    get() = when (this) {
        ProblemCode.MISSING_AMOUNT,
        ProblemCode.CANNOT_PARSE_AMOUNT,
        ProblemCode.AMBIGUOUS_AMOUNT,
        ProblemCode.AMOUNT_TOO_PRECISE,
        ProblemCode.AMOUNT_TOO_LARGE,
        ProblemCode.AMOUNT_TYPE,
        ProblemCode.UNKNOWN_CATEGORY,
        ProblemCode.UNKNOWN_ACCOUNT,
        ProblemCode.NO_ACCOUNT,
        ProblemCode.TRANSFER_NO_DESTINATION,
        ProblemCode.TRANSFER_SAME_ACCOUNT,
        ProblemCode.TRANSFER_CURRENCY_MISMATCH,
        ProblemCode.MISSING_NAME,
        ProblemCode.NO_JSON,
        ProblemCode.INVALID_JSON,
        ProblemCode.MISSING_VERSION,
        ProblemCode.VERSION_NOT_NUMBER,
        ProblemCode.UNSUPPORTED_VERSION,
        -> true
        else -> false
    }
