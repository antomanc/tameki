package dev.antomanc.tameki.feature.subscriptions

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.antomanc.tameki.core.ui.format.rememberMoneyFormatter
import dev.antomanc.tameki.core.ui.theme.spacing
import java.time.format.DateTimeFormatter

/** How many of a suggestion's charges the card lists: the latest ones, enough to see the rhythm. */
private const val ShownCharges = 3

/**
 * «Possible recurring»: monthly payments the journal shows and no plan covers yet. Each one says
 * what and how much, the charges behind it, and offers Add (opens the form prefilled; nothing is
 * saved before the user confirms it) or Ignore.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SuggestionsCard(
    suggestions: List<SuggestionUi>,
    onAdd: (String, String) -> Unit,
    onDismiss: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = MaterialTheme.spacing
    val formatter = rememberMoneyFormatter()
    val locale = rememberLocale()
    val shortDate = remember(locale) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMM"), locale)
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(start = spacing.group, end = spacing.group, top = spacing.between, bottom = 4.dp)) {
            Text(
                text = stringResource(R.string.subs_suggestions_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { heading() },
            )
            suggestions.forEachIndexed { index, suggestion ->
                if (index > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
                Spacer(Modifier.height(spacing.between))
                // At 200% text the amount moves under the name instead of squeezing it.
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = suggestion.name,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                    Text(
                        text = stringResource(R.string.subs_suggestion_monthly, formatter.format(suggestion.amount)),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        softWrap = false,
                    )
                }
                val dates = suggestion.charges.takeLast(ShownCharges).joinToString(" · ") { shortDate.format(it) }
                suggestion.accountName?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    text = stringResource(R.string.subs_suggestion_latest, dates),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = { onAdd(suggestion.key, suggestion.revision) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        val target = suggestion.accountName?.let {
                            stringResource(R.string.subs_suggestion_target_account, suggestion.name, it)
                        } ?: suggestion.name
                        val label = stringResource(R.string.subs_suggestion_add_target, target)
                        Text(
                            stringResource(R.string.subs_suggestion_add),
                            modifier = Modifier.clearAndSetSemantics { contentDescription = label },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { onDismiss(suggestion.key) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        val target = suggestion.accountName?.let {
                            stringResource(R.string.subs_suggestion_target_account, suggestion.name, it)
                        } ?: suggestion.name
                        val label = stringResource(R.string.subs_suggestion_dismiss_target, target)
                        Text(
                            stringResource(R.string.subs_suggestion_dismiss),
                            modifier = Modifier.clearAndSetSemantics { contentDescription = label },
                        )
                    }
                }
            }
        }
    }
}
