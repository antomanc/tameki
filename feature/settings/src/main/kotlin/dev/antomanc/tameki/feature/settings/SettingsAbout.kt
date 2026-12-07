package dev.antomanc.tameki.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.WbCloudy
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import dev.antomanc.tameki.core.ui.components.SectionHeader
import dev.antomanc.tameki.core.ui.theme.spacing

@Composable
internal fun AutomationSection(
    padding: PaddingValues,
    state: SettingsUiState,
    onSetSilent: (Boolean) -> Unit,
    onOpenAutomationDocs: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(MaterialTheme.spacing.gutter),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.group),
    ) {
        SwitchRow(stringResource(R.string.settings_silent_saves), state.silentAutomation, onSetSilent)
        TextButton(onClick = onOpenAutomationDocs) {
            Text(stringResource(R.string.settings_automation_docs))
        }
    }
}

@Composable
internal fun AboutSection(
    padding: PaddingValues,
    state: SettingsUiState,
    onOpenDebugGallery: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit = {},
    onOpenLink: (url: String) -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(MaterialTheme.spacing.gutter),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.group),
    ) {
        Text(stringResource(R.string.settings_version, state.versionName))
        Text(stringResource(R.string.settings_license))
        Text(
            stringResource(R.string.settings_source),
            style = MaterialTheme.typography.bodyMedium,
        )
        // Play policy requires the privacy policy to be reachable inside the app, not only
        // in the store listing.
        TextButton(onClick = onOpenPrivacyPolicy) {
            Text(stringResource(R.string.settings_privacy_policy))
        }
        OtherApps(onOpenLink)
        if (state.isDebug) {
            OutlinedButton(onClick = onOpenDebugGallery, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_debug_gallery))
            }
        }
    }
}

/** An app by the same author. The name is a brand and stays untranslated. */
internal class OtherApp(val name: String, @StringRes val description: Int, val icon: ImageVector, val url: String)

internal val otherApps = listOf(
    OtherApp("Ameki", R.string.settings_other_app_ameki, Icons.Outlined.WbCloudy, "https://github.com/antomanc/ameki"),
    OtherApp("Kateki", R.string.settings_other_app_kateki, Icons.Outlined.Restaurant, "https://github.com/antomanc/kateki"),
)

/** The author's other apps; a tap hands the app's GitHub page to [onOpenLink]. */
@Composable
private fun OtherApps(onOpenLink: (url: String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        SectionHeader(title = stringResource(R.string.settings_other_apps))
        otherApps.forEachIndexed { index, app ->
            SettingsNavItem(
                icon = app.icon,
                title = app.name,
                supporting = stringResource(app.description),
                shapes = ListItemDefaults.segmentedShapes(index = index, count = otherApps.size),
                onClick = { onOpenLink(app.url) },
            )
        }
    }
}
