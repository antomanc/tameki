package dev.antomanc.tameki.feature.subscriptions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dev.antomanc.tameki.core.ui.format.rememberMoneyFormatter
import dev.antomanc.tameki.core.ui.theme.tamekiColors
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.ui.components.MoneyField
import dev.antomanc.tameki.core.ui.theme.spacing
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Asks whether the user really cancelled, shown when they tap Cancel and still there when they
 * come back from the provider's page. Not yet leaves the plan untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CancelConfirmSheet(
    state: CancelSheetUi,
    onFinalChargeDue: (Boolean) -> Unit,
    onFinalChargeOn: (LocalDate) -> Unit,
    onFinalChargeAmount: (Money?) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        CancelConfirmContent(
            state = state,
            onFinalChargeDue = onFinalChargeDue,
            onFinalChargeOn = onFinalChargeOn,
            onFinalChargeAmount = onFinalChargeAmount,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            modifier = Modifier.navigationBarsPadding().imePadding(),
        )
    }
}

/** The sheet's content, on its own so screenshots can show it without a window. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CancelConfirmContent(
    state: CancelSheetUi,
    onFinalChargeDue: (Boolean) -> Unit,
    onFinalChargeOn: (LocalDate) -> Unit,
    onFinalChargeAmount: (Money?) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = MaterialTheme.spacing
    val dateFormatter = rememberDateFormatter()
    var picking by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = spacing.gutter, end = spacing.gutter, bottom = spacing.gutter),
        verticalArrangement = Arrangement.spacedBy(spacing.group),
    ) {
        Text(
            text = stringResource(R.string.subs_cancel_confirm_title, state.name),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = state.finalChargeDue, onValueChange = onFinalChargeDue, role = Role.Switch),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.subs_cancel_final_charge),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(spacing.tight))
            Switch(checked = state.finalChargeDue, onCheckedChange = null)
        }

        if (state.finalChargeDue) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.tight)) {
                Text(
                    text = stringResource(R.string.subs_cancel_final_charge_on),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val date = dateFormatter.format(state.finalChargeOn)
                val dateDescription = stringResource(R.string.subs_final_charge_on, date)
                OutlinedButton(
                    onClick = { picking = true },
                    // The label above is not part of the button: say what the date is for.
                    modifier = Modifier.semantics { contentDescription = dateDescription },
                ) {
                    Text(date, modifier = Modifier.clearAndSetSemantics {})
                }
                MoneyField(
                    value = state.finalChargeAmount,
                    onValueChange = onFinalChargeAmount,
                    currency = state.currency,
                    label = stringResource(R.string.subs_amount),
                    isError = state.finalChargeAmount == null,
                )
                state.refundedMinimum?.let { refunded ->
                    Text(
                        text = stringResource(R.string.subs_cancel_below_refunds, rememberMoneyFormatter().format(refunded)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.tamekiColors.amberInk,
                    )
                }
            }
        }

        // What happens to the plan, read before the button that does it.
        Text(
            text = if (state.finalChargeDue) {
                stringResource(R.string.subs_cancel_closes_after, dateFormatter.format(state.finalChargeOn))
            } else {
                stringResource(R.string.subs_cancel_closes_now)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Column(verticalArrangement = Arrangement.spacedBy(spacing.tight)) {
            Button(
                onClick = onConfirm,
                enabled = state.canConfirm,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.subs_cancel_confirm))
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.subs_cancel_not_yet))
            }
        }

    }

    if (picking) {
        val earliest = state.today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = state.finalChargeOn.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                // A final charge in the past is history, not a projection.
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis >= earliest
                override fun isSelectableYear(year: Int): Boolean = year >= state.today.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val millis = pickerState.selectedDateMillis
                        picking = false
                        if (millis != null) {
                            onFinalChargeOn(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                        }
                    },
                ) {
                    Text(stringResource(R.string.subs_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { picking = false }) {
                    Text(stringResource(R.string.subs_dialog_cancel))
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

/** Netflix with one more charge on 15 December, for previews and screenshots. */
internal fun sampleCancelSheet(finalChargeDue: Boolean = true): CancelSheetUi {
    val eur = dev.antomanc.tameki.core.model.CurrencyCode("EUR")
    val today = LocalDate.of(2026, 11, 18)
    return CancelSheetUi(
        name = "Netflix",
        currency = eur,
        finalChargeDue = finalChargeDue,
        finalChargeOn = LocalDate.of(2026, 12, 15),
        finalChargeAmount = Money(1399, eur),
        today = today,
        canConfirm = true,
    )
}
