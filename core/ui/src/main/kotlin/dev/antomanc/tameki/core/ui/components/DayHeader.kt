package dev.antomanc.tameki.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.ui.R
import dev.antomanc.tameki.core.ui.format.rememberMoneyFormatter
import dev.antomanc.tameki.core.ui.theme.TamekiType
import dev.antomanc.tameki.core.ui.theme.spacing

/**
 * The sticky separator between days in Activity: the day on the left, its net total on the right.
 * The total is ink, not a verdict; the background is the paper colour so rows scroll underneath
 * without bleeding through.
 *
 * The background fills the list width. The text uses the same gutters as the surrounding rows.
 * [unconverted] is shown as muted lines when foreign amounts lack a rate (never dropped silently).
 * A null [total] leaves the amount off, for lists where a day total means nothing.
 */
@Composable
fun DayHeader(
    label: String,
    total: Money?,
    modifier: Modifier = Modifier,
    unconverted: List<Money> = emptyList(),
    baseCurrency: CurrencyCode? = null,
) {
    val formatter = rememberMoneyFormatter(baseCurrency = baseCurrency)
    val spacing = MaterialTheme.spacing
    // A raised sticky surface, plus a hairline at the bottom edge: while rows scroll under it the
    // header keeps enough weight to read as a separator rather than as a floating row.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = spacing.gutter, end = spacing.gutter, top = spacing.between),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.tight),
        ) {
            Text(
                text = label,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (total != null) {
                AmountText(
                    amount = total,
                    style = TamekiType.amountSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    animateChanges = false,
                )
            }
        }
        unconverted.forEach { amount ->
            Text(
                text = stringResource(R.string.ui_unconverted_amount, formatter.format(amount)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.End),
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(top = spacing.tight),
            thickness = 1.dp,
            // `outline`, not `outlineVariant`: a sticky header needs a ≥3:1 edge against the paper
            // (≈3.8:1 light, ≈5.7:1 dark), so rows scrolling underneath have a visible boundary.
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

@Preview(name = "Day header · light", showBackground = true, backgroundColor = 0xFFF2F0EA, widthDp = 380)
@Composable
private fun DayHeaderLightPreview() {
    PreviewSurface {
        Column {
            DayHeader("Today", Money(4820, CurrencyCode("EUR")))
            DayHeader("Yesterday", Money(12750, CurrencyCode("EUR")))
            DayHeader("12 November", Money(-2500, CurrencyCode("EUR")))
        }
    }
}

@Preview(name = "Day header · dark", showBackground = true, backgroundColor = 0xFF141513, widthDp = 380)
@Composable
private fun DayHeaderDarkPreview() {
    PreviewSurface(dark = true) {
        DayHeader("Today", Money(4820, CurrencyCode("EUR")))
    }
}
