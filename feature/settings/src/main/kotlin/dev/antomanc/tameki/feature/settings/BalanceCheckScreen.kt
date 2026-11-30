package dev.antomanc.tameki.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.ui.components.AmountText
import dev.antomanc.tameki.core.ui.components.MoneyField
import dev.antomanc.tameki.core.ui.format.MoneySign
import dev.antomanc.tameki.core.ui.navigation.ActivityRoute
import dev.antomanc.tameki.core.ui.seed.displayName
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.koin.androidx.compose.koinViewModel

@Composable
fun BalanceCheckScreen(
    onBack: () -> Unit,
    onViewMovements: (ActivityRoute) -> Unit,
    viewModel: BalanceCheckViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    BalanceCheckContent(
        state, onBack, viewModel::selectAccount, viewModel::selectDate, viewModel::enterAmount,
        onViewMovements, viewModel::retry,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BalanceCheckContent(
    state: BalanceCheckUiState,
    onBack: () -> Unit,
    onAccount: (Long) -> Unit,
    onDate: (LocalDate) -> Unit,
    onAmount: (Long, LocalDate, Money?) -> Unit,
    onViewMovements: (ActivityRoute) -> Unit,
    onRetry: () -> Unit,
) {
    var pickingAccount by remember { mutableStateOf(false) }
    var pickingDate by remember { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val dateFormatter = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Text(stringResource(R.string.settings_balance_check), Modifier.semantics { heading() })
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.settings_navigate_up))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.account?.let { account ->
                Column {
                    val label = stringResource(R.string.settings_balance_account)
                    val name = account.balancePickerName()
                    BalanceLabel(label)
                    Box {
                        OutlinedButton(
                            onClick = { pickingAccount = true },
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$label, $name" },
                        ) {
                            Text(name, modifier = Modifier.weight(1f))
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = pickingAccount, onDismissRequest = { pickingAccount = false }) {
                            state.accounts.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.balancePickerName()) },
                                    onClick = {
                                        pickingAccount = false
                                        if (option.id != account.id) onAccount(option.id)
                                    },
                                )
                            }
                        }
                    }
                }
                Column {
                    val label = stringResource(R.string.settings_balance_date)
                    val selectedDate = state.date.format(dateFormatter)
                    BalanceLabel(label)
                    OutlinedButton(
                        onClick = { pickingDate = true },
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$label, $selectedDate" },
                    ) {
                        Text(selectedDate, modifier = Modifier.fillMaxWidth())
                    }
                }
                key(account.id, account.currency, state.date) {
                    MoneyField(
                        value = state.actual,
                        onValueChange = { onAmount(account.id, state.date, it) },
                        currency = account.currency,
                        label = stringResource(R.string.settings_balance_statement, account.currency.value),
                        changeSignLabel = stringResource(R.string.settings_balance_sign),
                    )
                }
            }

            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.failed) {
                Text(stringResource(R.string.settings_balance_failed))
                TextButton(onClick = onRetry) { Text(stringResource(R.string.settings_balance_retry)) }
            } else if (state.account == null && !state.loading) {
                Text(stringResource(R.string.settings_balance_no_accounts))
            }
            state.calculated?.let { result ->
                HorizontalDivider()
                Column {
                    BalanceLabel(stringResource(R.string.settings_balance_computed))
                    val balance = result.balance
                    when {
                        result.recordedMovements == 0 -> BalanceLabel(stringResource(R.string.settings_balance_no_history))
                        balance == null -> BalanceLabel(stringResource(R.string.settings_balance_overflow))
                        else -> AmountText(balance, style = MaterialTheme.typography.headlineMedium)
                    }
                }
                state.difference?.let { difference ->
                    Column {
                        BalanceLabel(stringResource(R.string.settings_balance_difference))
                        AmountText(difference, style = MaterialTheme.typography.headlineSmall, sign = MoneySign.EXPLICIT)
                    }
                }
                if (result.recordedMovements > 0 && result.balance != null && state.actual != null && state.difference == null) {
                    Text(stringResource(R.string.settings_balance_difference_overflow))
                }
                if (result.estimatedMovements > 0) {
                    BalanceLabel(
                        pluralStringResource(
                            R.plurals.settings_balance_estimated, result.estimatedMovements, result.estimatedMovements,
                        ),
                    )
                }
                if (result.excludesOtherCurrencies) {
                    BalanceLabel(stringResource(R.string.settings_balance_currency_excluded))
                }
            }
            state.movements?.let { route ->
                Button(onClick = { onViewMovements(route) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.settings_balance_movements))
                }
            }
        }
    }

    if (pickingDate) {
        StatementDatePicker(state.date, state.today, { pickingDate = false }, onDate)
    }
}

@Composable
private fun Account.balancePickerName(): String {
    val name = displayName()
    return if (archived) stringResource(R.string.settings_balance_archived_account, name) else name
}

@Composable
private fun BalanceLabel(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatementDatePicker(date: LocalDate, today: LocalDate, onDismiss: () -> Unit, onDate: (LocalDate) -> Unit) {
    val latestDayMillis = today.toEpochDay() * MILLIS_PER_DAY
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = date.toEpochDay() * MILLIS_PER_DAY,
        yearRange = minOf(1900, today.year)..today.year,
        selectableDates = remember(today) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= latestDayMillis
            }
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = picker.selectedDateMillis != null,
                onClick = {
                    picker.selectedDateMillis?.let { onDate(LocalDate.ofEpochDay(it / MILLIS_PER_DAY)) }
                    onDismiss()
                },
            ) { Text(stringResource(R.string.settings_balance_date_set)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) }
        },
    ) { DatePicker(picker) }
}

private const val MILLIS_PER_DAY = 86_400_000L
