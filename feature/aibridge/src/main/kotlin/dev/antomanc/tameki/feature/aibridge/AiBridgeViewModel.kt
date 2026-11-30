package dev.antomanc.tameki.feature.aibridge

import dev.antomanc.tameki.core.model.recurring.RecurringSuggestionScans
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import android.content.Context
import android.content.pm.PackageManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.ai.AiExchangeFormat
import dev.antomanc.tameki.core.model.ai.AiPrompts
import dev.antomanc.tameki.core.model.ai.Problem
import dev.antomanc.tameki.core.model.ai.ProblemCode
import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.repository.SettingsRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AiBridgeViewModel(
    private val transactions: TransactionRepository,
    private val recurrings: RecurringRepository,
    private val accounts: AccountRepository,
    private val categories: CategoryRepository,
    private val settings: SettingsRepository,
    private val exchangeRates: ExchangeRates,
    private val clock: Clock,
    private val appContext: Context,
    private val suggestionScans: RecurringSuggestionScans,
) : ViewModel() {

    private val _state = MutableStateFlow(AiBridgeUiState())
    val uiState: StateFlow<AiBridgeUiState> = _state.asStateFlow()

    private var resolvedTx: List<AiDraftMapper.ResolvedTransaction> = emptyList()
    private var resolvedSubs: List<AiDraftMapper.ResolvedSubscription> = emptyList()
    private var globalProblems: List<Problem> = emptyList()

    init {
        viewModelScope.launch {
            combine(
                accounts.observeAll(),
                categories.observeAll(),
                settings.observeBaseCurrency(),
            ) { accountList, categoryList, base ->
                Triple(accountList, categoryList, base)
            }.collect { (accountList, categoryList, base) ->
                val prompts = buildPrompts(categoryList.map { it.name }, accountList.map { it.name }, base)
                _state.update {
                    it.copy(
                        prompts = prompts,
                        categories = categoryList,
                        accounts = accountList,
                        installedChatbots = ChatbotApps.installed(installedPackages()),
                    )
                }
            }
        }
    }

    fun refreshChatbots() {
        _state.update { it.copy(installedChatbots = ChatbotApps.installed(installedPackages())) }
    }

    fun onPromptCopied() {
        _state.update { it.copy(snackbar = "copied") }
    }

    fun clearSnackbar() {
        _state.update { it.copy(snackbar = null) }
    }

    private var parseJob: Job? = null

    /**
     * Every edit re-reads the text, 300 ms after the last key: the preview can never show rows
     * from an earlier paste, and Import can never write them. Until the read lands the old rows
     * are cleared, so there is nothing stale to import.
     */
    fun setPasteText(text: String) {
        _state.update { it.copy(pasteText = text, parsed = false, draftRows = emptyList()) }
        resolvedTx = emptyList()
        resolvedSubs = emptyList()
        globalProblems = emptyList()
        parseJob?.cancel()
        if (text.isBlank()) return
        parseJob = viewModelScope.launch {
            delay(PARSE_DEBOUNCE_MS)
            parse()
        }
    }

    fun parsePaste() {
        parseJob?.cancel()
        parseJob = viewModelScope.launch { parse() }
    }

    private suspend fun parse() {
        run {
            val base = settings.observeBaseCurrency().first()
            val result = AiExchangeFormat.parse(_state.value.pasteText, base, clock)
            val cats = categories.observeAll().first()
            val accs = accounts.observeAll().first()
            val memory = categories.observeMerchantCategoryMemory().first()
            // Problems the parser found inside an item (a bad date, an unknown cycle, an amount it
            // refused) belong to that item's row, found by the item's position in the pasted array,
            // never by its place among the rows that survived: a skipped entry must not hand its
            // problem to the next one.
            fun itemProblems(prefix: String) = result.problems.filter {
                it.path == prefix || it.path.startsWith("$prefix.") || it.path.startsWith("$prefix[")
            }
            // The parser already said why the amount is unusable; the mapper's "missing amount" on
            // top of it would only repeat that.
            fun merged(resolved: List<Problem>, prefix: String): List<Problem> {
                val parsed = itemProblems(prefix)
                val amountSaid = parsed.any { it.path == "$prefix.amount" && it.code in AMOUNT_CODES }
                val own = if (amountSaid) resolved.filterNot { it.code == ProblemCode.MISSING_AMOUNT } else resolved
                return (own + parsed).distinct()
            }
            resolvedTx = result.transactions.mapIndexed { index, draft ->
                val at = result.transactionIndices.getOrElse(index) { index }
                val path = "transactions[$at]"
                val resolved = AiDraftMapper.resolveTransaction(draft, cats, accs, memory, path)
                resolved.copy(problems = merged(resolved.problems, path))
            }
            resolvedSubs = result.subscriptions.mapIndexed { index, draft ->
                val at = result.subscriptionIndices.getOrElse(index) { index }
                val path = "subscriptions[$at]"
                val resolved = AiDraftMapper.resolveSubscription(draft, cats, path)
                resolved.copy(problems = merged(resolved.problems, path))
            }
            globalProblems = result.problems.filter { problem ->
                problem.path == "$" || problem.path == "tameki" ||
                    (!problem.path.startsWith("transactions[") && !problem.path.startsWith("subscriptions["))
            }
            _state.update { it.copy(categories = cats, accounts = accs, parsed = true) }
            rebuildRows()
        }
    }

    fun setRowCategory(rowId: String, categoryId: Long?) {
        val idx = rowId.removePrefix("tx-").toIntOrNull()
        if (idx != null && idx in resolvedTx.indices) {
            val old = resolvedTx[idx]
            resolvedTx = resolvedTx.toMutableList().also {
                it[idx] = old.copy(
                    categoryId = categoryId,
                    draft = old.draft.copy(
                        categoryHint = categoryId?.let { id ->
                            _state.value.categories.firstOrNull { c -> c.id == id }?.name
                        },
                    ),
                    problems = old.problems.filterNot { it.code == ProblemCode.UNKNOWN_CATEGORY },
                )
            }
        }
        val subIdx = rowId.removePrefix("sub-").toIntOrNull()
        if (subIdx != null && subIdx in resolvedSubs.indices) {
            val old = resolvedSubs[subIdx]
            resolvedSubs = resolvedSubs.toMutableList().also {
                it[subIdx] = old.copy(
                    categoryId = categoryId,
                    problems = old.problems.filterNot { p -> p.code == ProblemCode.UNKNOWN_CATEGORY },
                )
            }
        }
        rebuildRows()
    }

    fun setRowAccount(rowId: String, accountId: Long?) {
        val idx = rowId.removePrefix("tx-").toIntOrNull() ?: return
        if (idx !in resolvedTx.indices) return
        val old = resolvedTx[idx]
        // A new source account can make a transfer valid or invalid (same account, another
        // currency), so the transfer rule runs again instead of keeping the old verdict.
        val kept = old.problems.filterNot {
            it.code == ProblemCode.NO_ACCOUNT ||
                it.code == ProblemCode.UNKNOWN_ACCOUNT ||
                it.code in AiDraftMapper.transferCodes
        }
        val transfer = AiDraftMapper.transferProblems(
            draft = old.draft,
            accountId = accountId,
            toAccountId = old.toAccountId,
            accounts = _state.value.accounts,
            path = "transactions[$idx]",
        )
        resolvedTx = resolvedTx.toMutableList().also {
            it[idx] = old.copy(
                accountId = accountId,
                accountCurrency = _state.value.accounts.firstOrNull { account -> account.id == accountId }?.currency,
                problems = kept + transfer,
            )
        }
        rebuildRows()
    }

    /**
     * Writes every row that can be imported, with the refund links that survive among exactly
     * those rows ([AiDraftMapper.importPlan], the same plan the preview warned with), in one
     * repository transaction: an interrupted import leaves nothing half linked.
     */
    fun importAll() {
        viewModelScope.launch {
            _state.update { it.copy(importing = true) }
            val plan = AiDraftMapper.importPlan(resolvedTx, clock)
            val saved = plan.rows.filterNotNull()
            val position = plan.rows.indices.filter { plan.rows[it] != null }
            val byRow = position.withIndex().associate { (at, row) -> row to at }
            val targets = plan.links.targets.entries.mapNotNull { (refund, expense) ->
                val from = byRow[refund] ?: return@mapNotNull null
                val to = byRow[expense] ?: return@mapNotNull null
                from to to
            }.toMap()
            val written = runCatchingCancellable { transactions.importLinked(saved, targets) }
            if (written.isFailure) {
                // Nothing was written: the rows stay for another try.
                _state.update { it.copy(importing = false, snackbar = "import_failed") }
                return@launch
            }
            var count = saved.size
            for (tx in saved) {
                val merchant = tx.merchant
                val categoryId = tx.categoryId
                if (!merchant.isNullOrBlank() && categoryId != null) {
                    categories.rememberMerchantCategory(merchant, categoryId)
                }
            }
            for (r in resolvedSubs) {
                val recurring = AiDraftMapper.toRecurring(r, clock) ?: continue
                recurrings.upsert(recurring)
                count++
            }
            // New movements may complete a monthly pattern: Recurring shows it without waiting a week.
            if (saved.isNotEmpty()) suggestionScans.onJournalImported()
            resolvedTx = emptyList()
            resolvedSubs = emptyList()
            globalProblems = emptyList()
            _state.update {
                it.copy(
                    importing = false,
                    draftRows = emptyList(),
                    pasteText = "",
                    parsed = false,
                    importedCount = count,
                    snackbar = "imported",
                )
            }
        }
    }

    fun prefillPaste(text: String) {
        _state.update { it.copy(pasteText = text) }
        if (text.isNotBlank()) parsePaste()
    }

    private fun rebuildRows() {
        val cats = _state.value.categories
        val accs = _state.value.accounts
        // A refund whose expense row will be skipped loses its link: said on the refund's row now,
        // not discovered after the import.
        val dropped = AiDraftMapper.importPlan(resolvedTx, clock).droppedLinks
        val rows = buildList {
            resolvedTx.forEachIndexed { i, r ->
                val category = cats.firstOrNull { it.id == r.categoryId }
                val account = accs.firstOrNull { it.id == r.accountId }
                val linkProblem = dropped[i]?.let {
                    listOf(Problem("transactions[$i].refund_of", "Refund link ignored", ProblemCode.REFUND_LINK_IGNORED, it))
                }.orEmpty()
                val charge = AiDraftMapper.chargedAmount(r)
                val chargeProblem = if (r.draft.chargedAmount != null && charge == null) {
                    listOf(Problem("transactions[$i].charged_amount", "Actual amount ignored", ProblemCode.CHARGED_AMOUNT_IGNORED))
                } else {
                    emptyList()
                }
                val problems = r.problems + linkProblem + chargeProblem + if (i == 0) globalProblems else emptyList()
                add(
                    DraftRowUi(
                        id = "tx-$i",
                        chargedAmount = charge,
                        title = r.draft.merchant ?: r.draft.note ?: "Transaction",
                        amount = r.draft.amount,
                        categoryId = r.categoryId,
                        categoryKey = category?.icon ?: "other",
                        categoryName = category?.name,
                        accountId = r.accountId,
                        accountName = account?.name,
                        date = r.draft.occurredAt?.toLocalDate(),
                        problems = problems,
                        isSubscription = false,
                    ),
                )
            }
            resolvedSubs.forEachIndexed { i, r ->
                val category = cats.firstOrNull { it.id == r.categoryId }
                add(
                    DraftRowUi(
                        id = "sub-$i",
                        title = r.draft.name,
                        amount = r.draft.amount,
                        categoryId = r.categoryId,
                        categoryKey = category?.icon ?: "streaming",
                        categoryName = category?.name,
                        accountId = null,
                        accountName = null,
                        date = r.draft.nextDate,
                        problems = r.problems,
                        isSubscription = true,
                    ),
                )
            }
        }
        _state.update { it.copy(draftRows = rows) }
    }

    private suspend fun buildPrompts(
        categoryNames: List<String>,
        accountNames: List<String>,
        base: CurrencyCode,
    ): List<PromptCardUi> {
        val locale = appContext.resources.configuration.locales[0] ?: Locale.getDefault()
        val receipt = AiPrompts.receiptExtraction(locale, categoryNames, accountNames)
        val natural = AiPrompts.naturalLanguageEntry(locale, categoryNames, accountNames)
        val subs = AiPrompts.subscriptionDiscovery(locale, categoryNames)
        val today = LocalDate.now(clock)
        val month = YearMonth.from(today)
        // Converted like Today: a foreign expense and a foreign refund count, in the base currency.
        val input = MonthReviewInput.load(transactions, exchangeRates, base, today)
        val cats = categories.observeAll().first()
        val recs = recurrings.observeAll().first()
        val summary = MonthSummaryBuilder.build(month, base, input.transactions, cats, recs, refunds = input.refunds)
        val review = AiPrompts.monthReview(locale, summary)
        return listOf(
            PromptCardUi(AiPromptKind.RECEIPT, receipt),
            PromptCardUi(AiPromptKind.NATURAL_LANGUAGE, natural),
            PromptCardUi(AiPromptKind.SUBSCRIPTIONS, subs),
            PromptCardUi(AiPromptKind.MONTH_REVIEW, review),
        )
    }

    private fun installedPackages(): Set<String> {
        val pm = appContext.packageManager
        return ChatbotApps.all.mapNotNull { bot ->
            try {
                pm.getApplicationInfo(bot.packageName, 0)
                bot.packageName
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }.toSet()
    }

    private companion object {
        const val PARSE_DEBOUNCE_MS = 300L
        val AMOUNT_CODES = setOf(
            ProblemCode.MISSING_AMOUNT,
            ProblemCode.AMOUNT_TYPE,
            ProblemCode.CANNOT_PARSE_AMOUNT,
            ProblemCode.AMBIGUOUS_AMOUNT,
            ProblemCode.AMOUNT_TOO_PRECISE,
            ProblemCode.AMOUNT_TOO_LARGE,
        )
    }
}
