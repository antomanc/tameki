package dev.antomanc.tameki.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.ui.R
import dev.antomanc.tameki.core.ui.format.MoneyFormatter
import dev.antomanc.tameki.core.ui.theme.spacing

/**
 * Says a total leaves out amounts with no known rate, names them, and offers to fetch the rates.
 * Renders nothing when every amount converted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PartialTotalNotice(
    unconverted: List<Money>,
    formatter: MoneyFormatter,
    onRefreshRates: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (unconverted.isEmpty()) return
    FlowRow(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = pluralStringResource(
                R.plurals.ui_partial_total,
                unconverted.size,
                unconverted.joinToString(", ") { formatter.format(it) },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // No leading inset: the label lines up with the sentence it belongs to.
        TextButton(
            onClick = onRefreshRates,
            contentPadding = PaddingValues(start = 0.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            modifier = Modifier.heightIn(min = MaterialTheme.spacing.touchTarget),
        ) {
            Text(stringResource(R.string.ui_refresh_rates))
        }
    }
}
