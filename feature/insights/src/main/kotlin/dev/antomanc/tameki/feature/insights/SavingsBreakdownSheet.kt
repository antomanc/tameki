package dev.antomanc.tameki.feature.insights

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.insight.SavingsCalculation
import dev.antomanc.tameki.core.ui.components.AmountText
import dev.antomanc.tameki.core.ui.components.PartialTotalNotice
import dev.antomanc.tameki.core.ui.format.MoneyFormatter
import dev.antomanc.tameki.core.ui.format.rememberMoneyFormatter
import dev.antomanc.tameki.core.ui.theme.TamekiType
import dev.antomanc.tameki.core.ui.theme.spacing
import dev.antomanc.tameki.core.ui.theme.tamekiColors
import java.math.BigDecimal
import java.text.NumberFormat

/** Opened from the hero: every action behind the yearly total, with its calculation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavingsBreakdownSheet(
    savings: SavingsBreakdownUi,
    onDismiss: () -> Unit,
    onRefreshRates: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        SavingsBreakdownContent(savings = savings, onRefreshRates = onRefreshRates)
    }
}

/** The sheet's body, apart from the sheet so screenshots can render it on its own. */
@Composable
internal fun SavingsBreakdownContent(
    savings: SavingsBreakdownUi,
    onRefreshRates: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = MaterialTheme.spacing
    val formatter = rememberMoneyFormatter(baseCurrency = savings.total.currency)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = spacing.gutter)
            .padding(bottom = spacing.section),
    ) {
        Text(
            text = stringResource(R.string.insights_hero_label),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        AmountText(
            amount = savings.total,
            style = TamekiType.hero,
            color = MaterialTheme.tamekiColors.leaf,
            dimMinorUnits = true,
            omitZeroMinorUnits = true,
        )
        PartialTotalNotice(
            unconverted = savings.unconverted,
            formatter = formatter,
            onRefreshRates = onRefreshRates,
        )
        savings.counted.forEach { line ->
            BreakdownLine(line = line, formatter = formatter)
        }
        val left = savings.notCounted
        if (left.isNotEmpty()) {
            Text(
                text = stringResource(R.string.insights_breakdown_not_counted),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .padding(top = spacing.section)
                    .semantics { heading() },
            )
            left.forEach { line ->
                BreakdownLine(line = line, formatter = formatter)
            }
        }
    }
}

@Composable
private fun BreakdownLine(line: SavingsLineUi, formatter: MoneyFormatter) {
    val spacing = MaterialTheme.spacing
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val saving = line.saving?.let { formatter.format(it) }
    val (amountText, amountColor) = when (line.status) {
        SavingsLineStatusUi.Counted -> saving to MaterialTheme.tamekiColors.leafInk
        SavingsLineStatusUi.WarningOnly ->
            saving?.let { stringResource(R.string.insights_breakdown_increase, it) } to
                MaterialTheme.tamekiColors.amberInk
        is SavingsLineStatusUi.Overlapped,
        is SavingsLineStatusUi.OverlapEnded,
        SavingsLineStatusUi.NoRate,
        -> saving to muted
    }
    val tabular = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
    Column(Modifier.padding(top = spacing.group)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = actionTitle(line.action),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            // An overlap across currencies has no figure to show until a rate arrives.
            if (amountText != null) {
                Spacer(Modifier.width(spacing.between))
                Text(
                    text = amountText,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = amountColor,
                    softWrap = false,
                )
            }
        }
        line.calculation?.let { calculation ->
            val text = calculationText(calculation, formatter)
            Text(
                text = if (line.estimate) stringResource(R.string.insights_breakdown_estimate, text) else text,
                style = tabular,
                color = muted,
            )
        }
        reasonText(line.status)?.let { reason ->
            Spacer(Modifier.height(2.dp))
            Text(text = reason, style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

@Composable
private fun actionTitle(action: SavingsActionUi): String = when (action) {
    is SavingsActionUi.Cancel -> stringResource(R.string.insights_breakdown_cancel, action.name)
    is SavingsActionUi.StopTrial -> stringResource(R.string.insights_breakdown_trial, action.name)
    is SavingsActionUi.SwitchAnnual -> stringResource(R.string.insights_breakdown_annual, action.name)
    is SavingsActionUi.DropOverlap -> action.name
        ?.let { stringResource(R.string.insights_breakdown_overlap, it) }
        ?: stringResource(R.string.insights_breakdown_overlap_unnamed)
    is SavingsActionUi.PriceRise -> stringResource(R.string.insights_card_price, action.name)
    is SavingsActionUi.Habit -> stringResource(
        R.string.insights_breakdown_habit,
        action.label ?: stringResource(R.string.insights_uncategorized),
    )
}

@Composable
private fun reasonText(status: SavingsLineStatusUi): String? = when (status) {
    SavingsLineStatusUi.Counted -> null
    SavingsLineStatusUi.WarningOnly -> stringResource(R.string.insights_breakdown_reason_warning)
    SavingsLineStatusUi.NoRate -> stringResource(R.string.insights_breakdown_reason_rate)
    is SavingsLineStatusUi.Overlapped -> stringResource(
        if (status.sameAmount) R.string.insights_breakdown_reason_same else R.string.insights_breakdown_reason_larger,
        actionTitle(status.countedBy),
    )
    is SavingsLineStatusUi.OverlapEnded ->
        stringResource(R.string.insights_breakdown_reason_ended, actionTitle(status.countedBy))
}

/**
 * «12 × €9,99 − €99 = €20,88»: the operands the saving was computed from, in the UI locale. A
 * shared plan shows its share already rounded («12 × €8 = €96» for €15,99 split by two), so the
 * printed line adds up; a factor with more decimals than shown carries «≈».
 */
@Composable
internal fun calculationText(calculation: SavingsCalculation, formatter: MoneyFormatter): String {
    val locale = LocalConfiguration.current.locales[0]

    @Composable
    fun times(value: BigDecimal): String {
        val shown = NumberFormat.getNumberInstance(locale).apply {
            maximumFractionDigits = FactorDigits
        }.format(value)
        val exact = value.stripTrailingZeros().scale() <= FactorDigits
        return if (exact) shown else stringResource(R.string.insights_calc_approx, shown)
    }
    fun money(value: Money) = formatter.format(value, omitZeroFraction = true)

    @Composable
    fun yearly(cost: SavingsCalculation.YearlyCost): String {
        val once = cost.timesPerYear.compareTo(BigDecimal.ONE) == 0
        return when {
            once && cost.sharedWith > 1 -> stringResource(R.string.insights_calc_shared, money(cost.price), cost.sharedWith)
            once -> money(cost.price)
            else -> stringResource(R.string.insights_calc_times, times(cost.timesPerYear), money(cost.share))
        }
    }

    val expression = when (calculation) {
        is SavingsCalculation.YearlyCost -> yearly(calculation)
        is SavingsCalculation.AnnualSwitch -> stringResource(
            R.string.insights_calc_minus,
            yearly(calculation.current),
            money(calculation.annualShare),
        )
        is SavingsCalculation.PriceRise -> if (calculation.sharedWith > 1) {
            stringResource(R.string.insights_calc_times, times(calculation.timesPerYear), money(calculation.share))
        } else {
            stringResource(
                R.string.insights_calc_rise,
                times(calculation.timesPerYear),
                money(calculation.new),
                money(calculation.old),
            )
        }
        is SavingsCalculation.Habit -> stringResource(
            R.string.insights_calc_habit,
            money(calculation.monthly),
            calculation.percent,
        )
    }
    // A yearly price alone already is the figure: «€99» needs no «= €99».
    if (expression == money(calculation.result)) return expression
    return stringResource(R.string.insights_calc_equals, expression, money(calculation.result))
}

/** Decimals a renewal factor shows: 52,1785 for a week. */
private const val FactorDigits = 4
