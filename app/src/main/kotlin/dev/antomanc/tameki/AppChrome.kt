package dev.antomanc.tameki

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.antomanc.tameki.core.ui.theme.rememberMotionEnabled
import dev.antomanc.tameki.core.ui.theme.spacing

@Composable
internal fun AppNavigationBar(
    selected: AppTab?,
    onSelect: (AppTab) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    NavigationBar {
        AppTab.entries.forEach { tab ->
            val isSelected = selected == tab
            NavigationBarItem(
                selected = isSelected,
                onClick = {
                    if (!isSelected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onSelect(tab)
                },
                icon = {
                    Icon(
                        if (isSelected) tab.selectedIcon else tab.icon,
                        contentDescription = null,
                    )
                },
                label = { Text(stringResource(tab.label)) },
                colors = NavigationBarItemDefaults.colors(
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            )
        }
    }
}

/**
 * The same four destinations as a side rail, for an unfolded Fold or a tablet: a bottom bar
 * stretched across 2000 px puts every label far from the thumb and wastes the height.
 */
@Composable
internal fun AppNavigationRail(
    selected: AppTab?,
    onSelect: (AppTab) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
        Spacer(Modifier.weight(1f))
        AppTab.entries.forEach { tab ->
            val isSelected = selected == tab
            NavigationRailItem(
                selected = isSelected,
                onClick = {
                    if (!isSelected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onSelect(tab)
                },
                icon = { Icon(if (isSelected) tab.selectedIcon else tab.icon, contentDescription = null) },
                label = { Text(stringResource(tab.label)) },
                colors = NavigationRailItemDefaults.colors(
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            )
        }
        Spacer(Modifier.weight(1f))
    }
}

/** What the add control creates. The primary tap creates [primary]; the menu holds the rest. */
internal enum class AddAction { QuickAdd, NewRecurring, ScanReceipt, PasteAi }

/**
 * The FAB creates a movement (or a recurring payment on Ricorrenti) with one tap.
 * The caret and the FAB's long-press both open the menu for the other create actions.
 */
@Composable
internal fun AddFabMenu(
    onRecurringTab: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onAction: (AddAction) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val menuLabel = stringResource(R.string.fab_menu)
    BackHandler(enabled = expanded) { onExpandedChange(false) }
    val primary = if (onRecurringTab) AddAction.NewRecurring else AddAction.QuickAdd
    val extras = buildList {
        add(if (onRecurringTab) AddAction.QuickAdd else AddAction.NewRecurring)
        add(AddAction.ScanReceipt)
        add(AddAction.PasteAi)
    }
    FloatingActionButtonMenu(
        expanded = expanded,
        horizontalAlignment = Alignment.End,
        button = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.tight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!expanded) {
                    FilledTonalIconButton(
                        onClick = { onExpandedChange(true) },
                        modifier = Modifier.size(MaterialTheme.spacing.touchTarget),
                    ) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = menuLabel)
                    }
                }
                AddFab(
                    expanded = expanded,
                    onClick = {
                        if (expanded) onExpandedChange(false) else onAction(primary)
                    },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onExpandedChange(!expanded)
                    },
                    label = if (expanded) menuLabel else stringResource(primary.label()),
                    menuLabel = menuLabel,
                )
            }
        },
    ) {
        extras.forEach { action ->
            FloatingActionButtonMenuItem(
                onClick = {
                    onExpandedChange(false)
                    onAction(action)
                },
                text = { Text(stringResource(action.label())) },
                icon = { Icon(action.icon(), contentDescription = null) },
            )
        }
    }
}

private fun AddAction.label(): Int = when (this) {
    AddAction.QuickAdd -> R.string.fab_quick_add
    AddAction.NewRecurring -> R.string.fab_new_recurring
    AddAction.ScanReceipt -> R.string.fab_scan_receipt
    AddAction.PasteAi -> R.string.fab_paste_ai
}

private fun AddAction.icon() = when (this) {
    AddAction.QuickAdd -> Icons.Outlined.EditNote
    AddAction.NewRecurring -> Icons.Outlined.Repeat
    AddAction.ScanReceipt -> Icons.Outlined.DocumentScanner
    AddAction.PasteAi -> Icons.Outlined.AutoAwesome
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AddFab(
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    label: String,
    menuLabel: String = "",
    expanded: Boolean = false,
) {
    val motion = rememberMotionEnabled()
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 45f else 0f,
        animationSpec = if (motion) MaterialTheme.motionScheme.fastSpatialSpec() else androidx.compose.animation.core.snap(),
        label = "fab-rotate",
    )
    // FloatingActionButton owns its click handler and would swallow taps before a
    // combinedClickable modifier sees them, so the FAB is a Surface with both gestures.
    // primary (not primaryContainer): keeps strong contrast on warm paper in both light and dark.
    Surface(
        shape = FloatingActionButtonDefaults.shape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shadowElevation = 2.dp,
        tonalElevation = 0.dp,
        modifier = Modifier
            .size(56.dp)
            .clip(FloatingActionButtonDefaults.shape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = menuLabel.ifEmpty { null },
                role = Role.Button,
            ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = label,
                modifier = Modifier.rotate(rotation),
            )
        }
    }
}
