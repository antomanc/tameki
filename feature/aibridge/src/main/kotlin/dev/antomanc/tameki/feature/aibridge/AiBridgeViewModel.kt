package dev.antomanc.tameki.feature.aibridge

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
import dev.antomanc.tameki.core.model.entity.Transaction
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
    private val clock: Clock,
    private val appContext: Context,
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
            // Problems the parser found inside an item (a bad date, an unknown cycle) belong to
            // that item's row, so the user sees them before importing a defaulted value.
            fun itemProblems(prefix: String) = result.problems.filter {
                it.path == prefix || it.path.startsWith("$prefix.") || it.path.startsWith("$prefix[")
            }
            resolvedTx = result.transactions.mapIndexed { index, draft ->
                val resolved = AiDraftMapper.resolveTransaction(draft, cats, accs, memory, "transactions[$index]")
                resolved.copy(problems = (resolved.problems + itemProblems("transactions[$index]")).distinct())
            }
            resolvedSubs = result.subscriptions.mapIndexed { index, draft ->
                val resolved = AiDraftMapper.resolveSubscription(draft, cats, "subscriptions[$index]")
                resolved.copy(problems = (resolved.problems + itemProblems("subscriptions[$index]")).distinct())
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
            it[idx] = old.copy(accountId = accountId, problems = kept + transfer)
        }
        rebuildRows()
    }

    fun importAll() {
        viewModelScope.launch {
            _state.update { it.copy(importing = true) }
            var count = 0
            // File-local ids of the rows written, so a refund can point at its expense. The
            // parser already dropped links that break the refund rule.
            val storedByRef = mutableMapOf<String, Long>()
            val refunds = mutableListOf<Triple<Long, Transaction, String>>()
            for (r in resolvedTx) {
                val tx = AiDraftMapper.toTransaction(r, clock, TransactionSource.AI_IMPORT) ?: continue
                val id = transactions.upsert(tx)
                r.draft.ref?.let { storedByRef[it] = id }
                r.draft.refundOfRef?.let { refunds += Triple(id, tx, it) }
                val merchant = tx.merchant
                val categoryId = tx.categoryId
                if (!merchant.isNullOrBlank() && categoryId != null) {
                    categories.rememberMerchantCategory(merchant, categoryId)
                }
                count++
            }
            // A refund whose expense was not imported (a row left out) stays plain income.
            for ((id, tx, ref) in refunds) {
                val expenseId = storedByRef[ref] ?: continue
                transactions.upsert(tx.copy(id = id, refundOf = expenseId))
            }
            for (r in resolvedSubs) {
                val recurring = AiDraftMapper.toRecurring(r, clock) ?: continue
                recurrings.upsert(recurring)
                count++
            }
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
        val rows = buildList {
            resolvedTx.forEachIndexed { i, r ->
                val category = cats.firstOrNull { it.id == r.categoryId }
                val account = accs.firstOrNull { it.id == r.accountId }
                val problems = r.problems + if (i == 0) globalProblems else emptyList()
                add(
                    DraftRowUi(
                        id = "tx-$i",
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
        val month = YearMonth.from(LocalDate.now(clock))
        // The whole journal: a refund this month may give back an expense from an earlier one,
        // and the builder keeps only this month's rows.
        val txs = transactions.observe(TransactionFilter()).first()
        val cats = categories.observeAll().first()
        val recs = recurrings.observeAll().first()
        val summary = MonthSummaryBuilder.build(month, base, txs, cats, recs)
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
    }
}
