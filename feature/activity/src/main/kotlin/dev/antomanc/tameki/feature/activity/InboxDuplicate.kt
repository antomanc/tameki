package dev.antomanc.tameki.feature.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.capture.PendingBooking
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.ui.R as UiR
import dev.antomanc.tameki.core.ui.components.AmountText
import dev.antomanc.tameki.core.ui.format.TimeOfDay
import dev.antomanc.tameki.core.ui.format.rememberMoneyFormatter
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

/** One of the two movements the duplicate question compares. */
data class DuplicateSide(
    val title: String,
    val amount: Money,
    /** Day and time, e.g. "Yesterday · 19:30". */
    val whenLabel: String,
    val chargedAmount: Money? = null,
    val income: Boolean = false,
)

/**
 * "Same payment?": an inbox item about to be booked looks like [recorded], which is already in
 * the journal. [matchId] is that movement's id, tied to the item when the user says it is.
 */
data class DuplicatePrompt(
    val inboxItemId: Long,
    val matchId: Long,
    val captured: DuplicateSide,
    val recorded: DuplicateSide,
) {
    companion object {
        fun of(
            inboxItemId: Long,
            booking: PendingBooking,
            match: Transaction,
            today: LocalDate,
            locale: Locale = Locale.getDefault(),
        ): DuplicatePrompt {
            val income = booking.kind == TransactionKind.INCOME
            fun side(merchant: String?, amount: Money, at: LocalDateTime, charge: Money?) = DuplicateSide(
                title = merchant.orEmpty(),
                amount = amount,
                whenLabel = ActivityViewModel.dayLabel(at.toLocalDate(), today, locale) +
                    " · " + TimeOfDay.short(at, locale),
                chargedAmount = charge,
                income = income,
            )
            return DuplicatePrompt(
                inboxItemId = inboxItemId,
                matchId = match.id,
                captured = side(booking.merchant, booking.amount, booking.occurredAt, booking.chargedAmount),
                recorded = side(match.merchant, match.amount, match.occurredAt, match.chargedAmount),
            )
        }
    }
}

/**
 * The two movements side by side, with the likely answer first. Dismissing the dialog answers
 * nothing: the capture keeps waiting in the inbox.
 */
@Composable
internal fun DuplicateDialog(
    prompt: DuplicatePrompt,
    onAlreadyRecorded: () -> Unit,
    onRecordAnyway: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.activity_duplicate_title)) },
        text = { DuplicateComparison(prompt) },
        confirmButton = {
            Button(onClick = onAlreadyRecorded) { Text(stringResource(R.string.activity_duplicate_already)) }
        },
        dismissButton = {
            TextButton(onClick = onRecordAnyway) { Text(stringResource(R.string.activity_duplicate_record_anyway)) }
        },
    )
}

@Composable
internal fun DuplicateComparison(prompt: DuplicatePrompt, modifier: Modifier = Modifier) {
    val captured = stringResource(R.string.activity_duplicate_captured)
    val recorded = stringResource(R.string.activity_duplicate_recorded)
    val amountStyle = MaterialTheme.typography.titleMedium
    val formatter = rememberMoneyFormatter()
    val measurer = rememberTextMeasurer()
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier) {
        // Two columns only while both amounts fit whole in theirs: a narrow window or a long
        // amount (1.234.567,89 €) stacks the cards, like large text does, so no figure is cut.
        val titleStyle = MaterialTheme.typography.bodyLarge
        // The widest thing a column must hold unbroken: an amount, or one word of a name (a
        // word split mid-letter reads as two shops).
        val widest = remember(prompt, formatter, amountStyle, titleStyle, fontScale) {
            fun width(text: String, style: TextStyle) =
                measurer.measure(text = text, style = style, maxLines = 1, softWrap = false).size.width
            val amounts = listOfNotNull(
                prompt.captured.amount, prompt.captured.chargedAmount,
                prompt.recorded.amount, prompt.recorded.chargedAmount,
            ).map {
                width(formatter.parts(it).text, amountStyle.copy(fontFeatureSettings = "tnum"))
            }
            val words = listOf(prompt.captured.title, prompt.recorded.title)
                .flatMap { it.split(' ') }
                .filter { it.isNotBlank() }
                .map { width(it, titleStyle) }
            (amounts + words).max()
        }
        val density = LocalDensity.current
        val columnPx = with(density) { ((maxWidth - CARD_GAP) / 2 - CARD_PADDING * 2).toPx() }
        val stacked = fontScale >= STACK_FONT_SCALE || widest > columnPx
        val scroll = Modifier.verticalScroll(rememberScrollState())
        if (stacked) {
            Column(scroll, verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                DuplicateCard(captured, prompt.captured, Modifier.fillMaxWidth())
                DuplicateCard(recorded, prompt.recorded, Modifier.fillMaxWidth())
            }
        } else {
            Row(scroll, horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                DuplicateCard(captured, prompt.captured, Modifier.weight(1f))
                DuplicateCard(recorded, prompt.recorded, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DuplicateCard(label: String, side: DuplicateSide, modifier: Modifier = Modifier) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier,
    ) {
        Column(Modifier.padding(CARD_PADDING), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = side.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            AmountText(
                amount = side.amount,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                animateChanges = false,
            )
            side.chargedAmount?.let { charge ->
                val labelId = if (side.income) UiR.string.ui_amount_credited else UiR.string.ui_amount_charged
                Text(
                    text = stringResource(labelId, rememberMoneyFormatter().format(charge)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = side.whenLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val STACK_FONT_SCALE = 1.5f
private val CARD_GAP = 8.dp
private val CARD_PADDING = 12.dp
