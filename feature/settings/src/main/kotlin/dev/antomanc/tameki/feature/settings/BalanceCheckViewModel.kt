package dev.antomanc.tameki.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.account.AccountBalanceCalculator
import dev.antomanc.tameki.core.model.account.BalanceAtDate
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import dev.antomanc.tameki.core.ui.navigation.ActivityRoute
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

internal data class BalanceCheckUiState(
    val date: LocalDate,
    val today: LocalDate,
    val accounts: List<Account> = emptyList(),
    val account: Account? = null,
    val actual: Money? = null,
    val calculated: BalanceAtDate? = null,
    val difference: Money? = null,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val movements: ActivityRoute? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class BalanceCheckViewModel(
    accounts: AccountRepository,
    transactions: TransactionRepository,
    clock: Clock,
    rates: ExchangeRates,
) : ViewModel() {
    private data class Selection(val date: LocalDate, val accountId: Long? = null)
    private data class Entry(val accountId: Long, val date: LocalDate, val amount: Money)

    private val today = LocalDate.now(clock)
    private val selection = MutableStateFlow(Selection(today))
    private val actual = MutableStateFlow<Entry?>(null)
    private val retry = MutableStateFlow(0)

    internal val uiState: StateFlow<BalanceCheckUiState> = retry.flatMapLatest {
        combine(accounts.observeAll(includeArchived = true), selection) { options, selected ->
            BalanceCheckUiState(
                date = selected.date,
                today = today,
                accounts = options,
                account = options.firstOrNull { it.id == selected.accountId } ?: options.firstOrNull { !it.archived } ?: options.firstOrNull(),
            )
        }.distinctUntilChanged().flatMapLatest { state ->
            val account = state.account
            if (account == null) {
                flowOf(state.copy(loading = false))
            } else {
                // Rates arriving re-run the check: a movement waiting for its rate joins the balance.
                combine(transactions.observe(TransactionFilter(to = state.date, accountId = account.id)), rates.updates) { movements, _ -> movements }
                    .map { movements ->
                        state.copy(
                            calculated = AccountBalanceCalculator.atDate(account, movements, state.date, rates),
                            loading = false,
                            movements = ActivityRoute(accountId = account.id, statementEpochDay = state.date.toEpochDay()),
                        )
                    }
                    .onStart { emit(state) }
                    .catch { error ->
                        if (error is CancellationException) throw error
                        emit(state.copy(loading = false, failed = true))
                    }
            }
        }.catch { error ->
            if (error is CancellationException) throw error
            emit(BalanceCheckUiState(selection.value.date, today, loading = false, failed = true))
        }
    }.combine(actual) { state, entry ->
        val amount = entry?.amount?.takeIf {
            entry.accountId == state.account?.id && entry.date == state.date && it.currency == state.account.currency
        }
        state.copy(actual = amount, difference = amount?.let { state.calculated?.takeIf { it.recordedMovements > 0 }?.difference(it) })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BalanceCheckUiState(today, today))

    fun selectAccount(id: Long) {
        actual.value = null
        selection.update { it.copy(accountId = id) }
    }

    fun selectDate(date: LocalDate) {
        if (date > today || date == selection.value.date) return
        actual.value = null
        selection.update { it.copy(date = date) }
    }

    fun enterAmount(accountId: Long, date: LocalDate, amount: Money?) {
        val selected = selection.value
        if (date != selected.date || (selected.accountId != null && selected.accountId != accountId)) return
        actual.value = amount?.let { Entry(accountId, date, it) }
    }

    fun retry() {
        retry.update { it + 1 }
    }
}
