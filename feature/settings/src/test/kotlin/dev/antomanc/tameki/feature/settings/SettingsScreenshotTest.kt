package dev.antomanc.tameki.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.repository.CsvImportPreview
import dev.antomanc.tameki.core.model.repository.CsvParsedRow
import dev.antomanc.tameki.core.model.repository.CsvProblem
import dev.antomanc.tameki.core.model.repository.CsvProblemKind
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun rootLight() = capture(SettingsSection.ROOT, "settings_root_light", false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun rootDark() = capture(SettingsSection.ROOT, "settings_root_dark", true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun rootFont200() = capture(SettingsSection.ROOT, "settings_root_font200", false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun backupLight() = capture(SettingsSection.BACKUP, "settings_backup_light", false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun backupDark() = capture(SettingsSection.BACKUP, "settings_backup_dark", true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun backupFont200() = capture(SettingsSection.BACKUP, "settings_backup_font200", false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun csvLight() = capture(SettingsSection.CSV_IMPORT, "settings_csv_light", false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun csvDark() = capture(SettingsSection.CSV_IMPORT, "settings_csv_dark", true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun csvFont200() = capture(SettingsSection.CSV_IMPORT, "settings_csv_font200", false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun categoriesLight() = capture(SettingsSection.CATEGORIES, "settings_accounts_light", false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun categoriesDark() = capture(SettingsSection.CATEGORIES, "settings_accounts_dark", true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun categoriesFont200() = capture(SettingsSection.CATEGORIES, "settings_accounts_font200", false, 2f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun accountDialogLight() = captureAccountDialog("settings_account_dialog_light", false, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun accountDialogDark() = captureAccountDialog("settings_account_dialog_dark", true, 1f)

    @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    @Test fun accountDialogFont200() = captureAccountDialog("settings_account_dialog_font200", false, 2f)

    /** The edit form of a savings account left out of the accounts total on Today. */
    private fun captureAccountDialog(name: String, dark: Boolean, fontScale: Float) {
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    // The dialog's own surface and ink, as AlertDialog gives its body.
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        AccountForm(
                            modifier = Modifier.padding(24.dp),
                            name = "Risparmi",
                            onName = {},
                            type = AccountType.SAVINGS,
                            onType = {},
                            includeInTotal = false,
                            onIncludeInTotal = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Conta nel totale").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun capture(section: SettingsSection, name: String, dark: Boolean, fontScale: Float) {
        val state = sampleSettingsState().copy(
            section = section,
            accounts = listOf(Account(id = 1, name = "Carta", currency = CurrencyCode("EUR"), type = AccountType.CARD)),
            csvHeaders = listOf("date", "amount", "note"),
            csvMapping = mapOf("date" to "date", "amount" to "amount"),
            csvPreview = CsvImportPreview(
                rows = listOf(
                    CsvParsedRow(2, LocalDate.of(2026, 11, 1), null, null, "X", null, null, null),
                ),
                problems = listOf(CsvProblem(2, CsvProblemKind.MISSING_AMOUNT)),
            ),
            versionName = "0.1.0",
            baseCurrency = CurrencyCode("EUR"),
        )
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        SettingsScreen(
                            state = state,
                            onOpen = {},
                            onCheckBalance = {},
                            onBackRoot = {},
                            onSetBaseCurrency = {},
                            onSetTheme = {},
                            onSetDynamicColor = {},
                            onSetLock = {},
                            onSetReminders = {},
                            onSetDefaultRemindDays = {},
                            onSetCaptureEnabled = {},
                            onOpenCaptureGrant = {},
                            onRefreshCapture = {},
                            onSetAllowlistNone = {},
                            onSetAllowlistDefault = {},
                            onToggleBanking = { _, _ -> },
                            onDownloadNano = {},
                            onExportBackup = { _, _, _ -> true },
                            onRequestRestore = {},
                            onDismissRestore = {},
                            onRestore = { _, _ -> },
                            onScheduleAutoBackup = { _, _, _ -> },
                            onCancelAutoBackup = {},
                            onExportCsv = { _, _ -> true },
                            onExportJson = { _, _ -> true },
                            onLoadCsv = { _, _ -> },
                            onSetCsvMapping = { _, _ -> },
                            onPreviewCsv = {},
                            onImportCsv = {},
                            onSetManualRate = { _, _, _ -> },
                            onSetSilent = {},
                            onOpenAutomationDocs = {},
                            onOpenDebugGallery = {},
                            onClearSnackbar = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
}
