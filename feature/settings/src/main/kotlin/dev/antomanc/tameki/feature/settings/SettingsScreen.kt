package dev.antomanc.tameki.feature.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.ui.components.SectionHeader
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import dev.antomanc.tameki.core.ui.theme.spacing
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Currency
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingsScreen(
    onOpenAutomationDocs: () -> Unit = {},
    onOpenPrivacyPolicy: () -> Unit = {},
    onOpenLink: (url: String) -> Unit = {},
    onOpenDebugGallery: () -> Unit = {},
    onOpenAi: () -> Unit = {},
    onCheckBalance: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreen(
        state = state,
        onOpen = viewModel::open,
        onBackRoot = {
            if (state.section == SettingsSection.ROOT) onBack?.invoke()
            else viewModel.backToRoot()
        },
        onSetBaseCurrency = viewModel::setBaseCurrency,
        onSetTheme = viewModel::setTheme,
        onSetDynamicColor = viewModel::setDynamicColor,
        onSetLock = viewModel::setLock,
        onSetHideBalances = viewModel::setHideBalances,
        onSetReminders = viewModel::setReminders,
        onSetDefaultRemindDays = viewModel::setDefaultRemindDays,
        onSetCaptureEnabled = viewModel::setCaptureEnabled,
        onOpenCaptureGrant = viewModel::openCaptureGrant,
        onRefreshCapture = viewModel::refreshCaptureGranted,
        onSetAllowlistNone = viewModel::setAllowlistNone,
        onSetAllowlistDefault = viewModel::setAllowlistDefault,
        onToggleBanking = viewModel::toggleBankingApp,
        onAddCustomCaptureApp = viewModel::addCustomCaptureApp,
        onRemoveCustomCaptureApp = viewModel::removeCustomCaptureApp,
        onDownloadNano = viewModel::downloadNano,
        onExportBackup = viewModel::exportBackup,
        onRequestRestore = viewModel::requestRestoreConfirm,
        onDismissRestore = viewModel::dismissRestoreConfirm,
        onRestore = viewModel::restoreBackup,
        onScheduleAutoBackup = viewModel::scheduleAutoBackup,
        onCancelAutoBackup = viewModel::cancelAutoBackup,
        onExportCsv = viewModel::exportCsv,
        onExportJson = viewModel::exportJson,
        onLoadCsv = viewModel::loadCsvForMapping,
        onSetCsvMapping = viewModel::setCsvMapping,
        onPreviewCsv = viewModel::previewCsv,
        onImportCsv = viewModel::importCsv,
        onSetManualRate = viewModel::setManualRate,
        onSetSilent = viewModel::setSilentAutomation,
        onUpsertAccount = viewModel::upsertAccount,
        onArchiveAccount = viewModel::archiveAccount,
        onUpsertCategory = viewModel::upsertCategory,
        onArchiveCategory = viewModel::archiveCategory,
        onOpenAutomationDocs = onOpenAutomationDocs,
        onOpenPrivacyPolicy = onOpenPrivacyPolicy,
        onOpenLink = onOpenLink,
        onOpenDebugGallery = onOpenDebugGallery,
        onOpenAi = onOpenAi,
        onCheckBalance = onCheckBalance,
        onClearSnackbar = viewModel::clearSnackbar,
        onRescheduleAutoBackup = viewModel::rescheduleAutoBackup,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onOpen: (SettingsSection) -> Unit,
    onBackRoot: () -> Unit,
    onSetBaseCurrency: (String) -> Unit,
    onSetTheme: (String) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onSetLock: (Boolean) -> Unit,
    onSetHideBalances: (Boolean) -> Unit = {},
    onSetReminders: (Boolean) -> Unit,
    onSetDefaultRemindDays: (Int) -> Unit,
    onSetCaptureEnabled: (Boolean) -> Unit,
    onOpenCaptureGrant: () -> Unit,
    onRefreshCapture: () -> Unit,
    onSetAllowlistNone: () -> Unit,
    onSetAllowlistDefault: () -> Unit,
    onToggleBanking: (String, Boolean) -> Unit,
    onAddCustomCaptureApp: (String) -> Unit = {},
    onRemoveCustomCaptureApp: (String) -> Unit = {},
    onDownloadNano: () -> Unit,
    /** Suspends until the file is complete; the caller copies it only after a true result. */
    onExportBackup: suspend (File, CharArray, suspend (File) -> Boolean) -> Boolean,
    onRequestRestore: () -> Unit,
    onDismissRestore: () -> Unit,
    onRestore: (File, CharArray) -> Unit,
    onScheduleAutoBackup: (String, CharArray, Int) -> Unit,
    onCancelAutoBackup: () -> Unit,
    onExportCsv: suspend (File, suspend (File) -> Boolean) -> Boolean,
    onExportJson: suspend (File, suspend (File) -> Boolean) -> Boolean,
    onLoadCsv: (File, List<String>) -> Unit,
    onSetCsvMapping: (String, String?) -> Unit,
    onPreviewCsv: () -> Unit,
    onImportCsv: () -> Unit,
    onSetManualRate: (String, String, String) -> Unit,
    onSetSilent: (Boolean) -> Unit,
    onRescheduleAutoBackup: (Int) -> Unit = {},
    onUpsertAccount: (dev.antomanc.tameki.core.model.entity.Account) -> Unit = {},
    onArchiveAccount: (Long, Boolean) -> Unit = { _, _ -> },
    onUpsertCategory: (dev.antomanc.tameki.core.model.entity.Category) -> Unit = {},
    onArchiveCategory: (Long, Boolean) -> Unit = { _, _ -> },
    onOpenAutomationDocs: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit = {},
    onOpenLink: (url: String) -> Unit = {},
    onOpenDebugGallery: () -> Unit,
    onOpenAi: () -> Unit = {},
    onCheckBalance: (() -> Unit)? = null,
    onClearSnackbar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbar = remember { SnackbarHostState() }
    val snackbarMessage = when (state.snackbar) {
        SettingsSnackbarMessage.BACKUP_EXPORTED -> stringResource(R.string.settings_backup_exported)
        SettingsSnackbarMessage.BACKUP_RESTORED -> stringResource(R.string.settings_backup_restored)
        SettingsSnackbarMessage.BACKUP_FAILED -> stringResource(R.string.settings_backup_failed)
        SettingsSnackbarMessage.AUTO_BACKUP_ON -> stringResource(R.string.settings_auto_backup_on)
        SettingsSnackbarMessage.CSV_EXPORTED -> stringResource(R.string.settings_csv_exported)
        SettingsSnackbarMessage.JSON_EXPORTED -> stringResource(R.string.settings_json_exported)
        SettingsSnackbarMessage.EXPORT_FAILED -> stringResource(R.string.settings_export_failed)
        SettingsSnackbarMessage.CSV_IMPORTED -> stringResource(R.string.settings_csv_imported)
        SettingsSnackbarMessage.CSV_IMPORTED_UNLINKED -> pluralStringResource(
            R.plurals.settings_csv_imported_unlinked,
            state.csvUnlinkedRefunds,
            state.csvUnlinkedRefunds,
        )
        SettingsSnackbarMessage.CSV_FAILED -> stringResource(R.string.settings_csv_failed)
        SettingsSnackbarMessage.RATE_SAVED -> stringResource(R.string.settings_rate_saved)
        SettingsSnackbarMessage.RATE_INVALID -> stringResource(R.string.settings_rate_invalid)
        SettingsSnackbarMessage.CAPTURE_APP_ADDED -> stringResource(R.string.settings_capture_app_added)
        SettingsSnackbarMessage.CAPTURE_APP_INVALID -> stringResource(R.string.settings_capture_app_invalid)
        null -> null
    }
    LaunchedEffect(state.snackbar) {
        val msg = snackbarMessage ?: return@LaunchedEffect
        snackbar.showSnackbar(msg)
        onClearSnackbar()
    }

    // Each section is an internal sub-page, not a navigation destination. System and predictive
    // back must go up one level exactly like the top-bar arrow, never leave Settings entirely.
    BackHandler(enabled = state.section != SettingsSection.ROOT) { onBackRoot() }

    val title = when (state.section) {
        SettingsSection.ROOT -> stringResource(R.string.settings_title)
        SettingsSection.GENERAL -> stringResource(R.string.settings_general)
        SettingsSection.SECURITY -> stringResource(R.string.settings_security)
        SettingsSection.NOTIFICATIONS -> stringResource(R.string.settings_notifications)
        SettingsSection.RECEIPTS -> stringResource(R.string.settings_receipts)
        SettingsSection.BACKUP -> stringResource(R.string.settings_backup)
        SettingsSection.DATA -> stringResource(R.string.settings_data)
        SettingsSection.CSV_IMPORT -> stringResource(R.string.settings_csv_import)
        SettingsSection.CATEGORIES -> stringResource(R.string.settings_categories_accounts)
        SettingsSection.AUTOMATION -> stringResource(R.string.settings_automation)
        SettingsSection.ABOUT -> stringResource(R.string.settings_about)
        SettingsSection.EXCHANGE -> stringResource(R.string.settings_exchange)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackRoot) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.settings_navigate_up),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // Sub-pages move along the shared X axis: deeper pages enter from the end, Back returns
        // from the start, like every other pushed screen in the app.
        val slide = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
        val fadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val twoPane = maxWidth >= 720.dp
            val renderSection: @Composable (SettingsSection, PaddingValues) -> Unit = { section, sectionPadding ->
                when (section) {
                    SettingsSection.ROOT -> RootList(
                        padding = sectionPadding,
                        state = state,
                        selectedSection = null,
                        onOpen = onOpen,
                        onSetLock = onSetLock,
                        onSetHideBalances = onSetHideBalances,
                        onOpenAi = onOpenAi,
        onCheckBalance = onCheckBalance,
                    )
                    SettingsSection.GENERAL -> GeneralSection(
                        sectionPadding, state, onSetBaseCurrency, onSetTheme, onSetDynamicColor,
                    )
                    SettingsSection.SECURITY -> SecuritySection(sectionPadding, state, onSetLock, onSetHideBalances)
                    SettingsSection.NOTIFICATIONS -> NotificationsSection(
                        sectionPadding, state, onSetReminders, onSetDefaultRemindDays, onSetCaptureEnabled,
                        onOpenCaptureGrant, onRefreshCapture, onSetAllowlistNone, onSetAllowlistDefault,
                        onToggleBanking, onAddCustomCaptureApp, onRemoveCustomCaptureApp,
                    )
                    SettingsSection.RECEIPTS -> ReceiptsSection(sectionPadding, state, onDownloadNano)
                    SettingsSection.BACKUP -> BackupSection(
                        sectionPadding, state, onExportBackup, onRequestRestore, onDismissRestore, onRestore,
                        onScheduleAutoBackup, onCancelAutoBackup, onRescheduleAutoBackup,
                    )
                    SettingsSection.DATA -> DataSection(
                        sectionPadding, onExportCsv, onExportJson, onLoadCsv,
                        onOpenExchange = { onOpen(SettingsSection.EXCHANGE) },
                    )
                    SettingsSection.CSV_IMPORT -> CsvImportSection(
                        sectionPadding, state, onSetCsvMapping, onPreviewCsv, onImportCsv,
                    )
                    SettingsSection.CATEGORIES -> CategoriesAccountsEditor(
                        padding = sectionPadding,
                        state = state,
                        onUpsertAccount = onUpsertAccount,
                        onCheckBalance = onCheckBalance,
                        onArchiveAccount = onArchiveAccount,
                        onUpsertCategory = onUpsertCategory,
                        onArchiveCategory = onArchiveCategory,
                    )
                    SettingsSection.AUTOMATION -> AutomationSection(
                        sectionPadding, state, onSetSilent, onOpenAutomationDocs,
                    )
                    SettingsSection.ABOUT -> AboutSection(sectionPadding, state, onOpenDebugGallery, onOpenPrivacyPolicy, onOpenLink)
                    SettingsSection.EXCHANGE -> ExchangeSection(sectionPadding, state, onSetManualRate)
                }
            }

            if (twoPane) {
                val activeDetail = if (state.section == SettingsSection.ROOT) {
                    SettingsSection.GENERAL
                } else {
                    state.section
                }
                val highlightedRoot = activeDetail.parent?.takeIf { it != SettingsSection.ROOT } ?: activeDetail
                Row(Modifier.fillMaxSize().padding(padding)) {
                    Box(Modifier.width(320.dp).fillMaxHeight()) {
                        RootList(
                            padding = PaddingValues(0.dp),
                            state = state,
                            selectedSection = highlightedRoot,
                            onOpen = onOpen,
                            onSetLock = onSetLock,
                            onSetHideBalances = onSetHideBalances,
                            onOpenAi = onOpenAi,
        onCheckBalance = onCheckBalance,
                        )
                    }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        AnimatedContent(
                            targetState = activeDetail,
                            transitionSpec = { fadeIn(fadeSpec).togetherWith(fadeOut(fadeSpec)) },
                            label = "settings-detail-pane",
                        ) { detail ->
                            renderSection(detail, PaddingValues(0.dp))
                        }
                    }
                }
            } else {
                AnimatedContent(
                    targetState = state.section,
                    transitionSpec = {
                        val forward = targetState.depth > initialState.depth
                        (slideInHorizontally(slide) { w -> if (forward) w / 6 else -w / 6 } + fadeIn(fadeSpec))
                            .togetherWith(slideOutHorizontally(slide) { w -> if (forward) -w / 10 else w / 10 } + fadeOut(fadeSpec))
                    },
                    label = "settings-section",
                ) { section ->
                    renderSection(section, padding)
                }
            }
        }
    }
}

@Composable
internal fun RootList(
    padding: PaddingValues,
    state: SettingsUiState,
    selectedSection: SettingsSection? = null,
    onOpen: (SettingsSection) -> Unit,
    onSetLock: (Boolean) -> Unit,
    onSetHideBalances: (Boolean) -> Unit = {},
    onOpenAi: () -> Unit = {},
    onCheckBalance: (() -> Unit)? = null,
) {
    val spacing = MaterialTheme.spacing
    val lockAvailable = rememberLockAvailable()
    val lockSupporting = when {
        state.lockEnabled -> stringResource(R.string.settings_active)
        !lockAvailable -> stringResource(R.string.settings_biometric_unavailable)
        else -> stringResource(R.string.settings_inactive)
    }
    val currencyLabel = currencyDisplayName(state.baseCurrency)
    val themeLabel = when (state.theme) {
        "light" -> stringResource(R.string.settings_theme_light)
        "dark" -> stringResource(R.string.settings_theme_dark)
        else -> stringResource(R.string.settings_theme_system)
    }
    val captureSupporting = when {
        !state.captureEnabled || state.allowlistNone -> stringResource(R.string.settings_capture_none_value)
        else -> {
            val n = if (state.allowlist.isEmpty()) state.bankingApps.size else state.allowlist.size
            stringResource(R.string.settings_capture_apps, n.coerceAtLeast(0))
        }
    }
    val nanoLabel = when (state.nanoStatus) {
        NanoStatusUi.AVAILABLE -> stringResource(R.string.settings_nano_available)
        NanoStatusUi.DOWNLOADABLE -> stringResource(R.string.settings_nano_downloadable)
        NanoStatusUi.DOWNLOADING -> stringResource(R.string.settings_nano_downloading)
        NanoStatusUi.UNSUPPORTED -> stringResource(R.string.settings_nano_unsupported)
    }
    val backupSupporting = when {
        state.autoBackupUri == null -> stringResource(R.string.settings_backup_auto_off)
        state.autoBackupLastSuccess != null -> stringResource(
            R.string.settings_backup_auto_last,
            formatRelativeBackup(state.autoBackupLastSuccess, state.now),
        )
        else -> stringResource(R.string.settings_active)
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(top = spacing.tight, bottom = spacing.section),
    ) {
        item {
            Box(Modifier.padding(horizontal = spacing.gutter)) {
                SettingsNavItem(
                    icon = Icons.Default.Settings,
                    title = stringResource(R.string.settings_general),
                    supporting = "$currencyLabel · $themeLabel",
                    selected = selectedSection == SettingsSection.GENERAL,
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 1),
                    onClick = { onOpen(SettingsSection.GENERAL) },
                )
            }
        }
        item {
            SectionHeader(
                title = stringResource(R.string.settings_security_privacy),
                modifier = Modifier.padding(horizontal = spacing.gutter),
            )
        }
        item {
            Column(
                modifier = Modifier.padding(horizontal = spacing.gutter),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                SettingsSwitchItem(
                    icon = Icons.Default.Fingerprint,
                    title = stringResource(R.string.settings_biometric_lock),
                    supporting = lockSupporting,
                    checked = state.lockEnabled,
                    onChecked = onSetLock,
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
                    // Without an enrolled fingerprint/PIN the lock would protect nothing: never let
                    // the user turn on a lock that cannot ask for authentication. Turning it off
                    // stays available if the credential was removed later.
                    enabled = state.lockEnabled || lockAvailable,
                )
                SettingsSwitchItem(
                    icon = Icons.Default.VisibilityOff,
                    title = stringResource(R.string.settings_hide_balances),
                    supporting = stringResource(
                        if (state.hideBalancesOnOpen) R.string.settings_active else R.string.settings_inactive,
                    ),
                    checked = state.hideBalancesOnOpen,
                    onChecked = onSetHideBalances,
                    shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
                )
            }
        }
        item {
            SectionHeader(
                title = stringResource(R.string.settings_notifications),
                modifier = Modifier.padding(horizontal = spacing.gutter),
            )
        }
        item {
            Box(Modifier.padding(horizontal = spacing.gutter)) {
                SettingsNavItem(
                    icon = Icons.Default.Payments,
                    title = stringResource(R.string.settings_capture_enable),
                    supporting = captureSupporting,
                    selected = selectedSection == SettingsSection.NOTIFICATIONS,
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 1),
                    onClick = { onOpen(SettingsSection.NOTIFICATIONS) },
                )
            }
        }
        item {
            SectionHeader(
                title = stringResource(R.string.settings_receipts_ai),
                modifier = Modifier.padding(horizontal = spacing.gutter),
            )
        }
        item {
            Column(
                modifier = Modifier.padding(horizontal = spacing.gutter),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                SettingsNavItem(
                    icon = Icons.AutoMirrored.Filled.ReceiptLong,
                    title = stringResource(R.string.settings_receipts),
                    supporting = nanoLabel,
                    selected = selectedSection == SettingsSection.RECEIPTS,
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
                    onClick = { onOpen(SettingsSection.RECEIPTS) },
                )
                SettingsNavItem(
                    icon = Icons.Outlined.AutoAwesome,
                    title = stringResource(R.string.settings_ai),
                    supporting = null,
                    shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
                    onClick = onOpenAi,
                )
            }
        }
        item {
            SectionHeader(
                title = stringResource(R.string.settings_data),
                modifier = Modifier.padding(horizontal = spacing.gutter),
            )
        }
        item {
            Column(
                modifier = Modifier.padding(horizontal = spacing.gutter),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                SettingsNavItem(
                    icon = Icons.Default.Backup,
                    title = stringResource(R.string.settings_auto_backup),
                    supporting = backupSupporting,
                    selected = selectedSection == SettingsSection.BACKUP,
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 3),
                    onClick = { onOpen(SettingsSection.BACKUP) },
                )
                SettingsNavItem(
                    icon = Icons.Default.Upload,
                    title = stringResource(R.string.settings_data),
                    supporting = stringResource(R.string.settings_data_value),
                    selected = selectedSection == SettingsSection.DATA,
                    shapes = ListItemDefaults.segmentedShapes(index = 1, count = 3),
                    onClick = { onOpen(SettingsSection.DATA) },
                )
                SettingsNavItem(
                    icon = Icons.Default.Category,
                    title = stringResource(R.string.settings_categories_accounts),
                    supporting = null,
                    selected = selectedSection == SettingsSection.CATEGORIES,
                    shapes = ListItemDefaults.segmentedShapes(index = 2, count = 3),
                    onClick = { onOpen(SettingsSection.CATEGORIES) },
                )
            }
        }
        item {
            SectionHeader(
                title = stringResource(R.string.settings_other),
                modifier = Modifier.padding(horizontal = spacing.gutter),
            )
        }
        item {
            Column(
                modifier = Modifier.padding(horizontal = spacing.gutter),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                SettingsNavItem(
                    icon = Icons.AutoMirrored.Filled.HelpOutline,
                    title = stringResource(R.string.settings_automation),
                    supporting = null,
                    selected = selectedSection == SettingsSection.AUTOMATION,
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
                    onClick = { onOpen(SettingsSection.AUTOMATION) },
                )
                SettingsNavItem(
                    icon = Icons.Default.Info,
                    title = stringResource(R.string.settings_about),
                    supporting = "v${state.versionName}",
                    selected = selectedSection == SettingsSection.ABOUT,
                    shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
                    onClick = { onOpen(SettingsSection.ABOUT) },
                )
            }
        }
    }
}

@Composable
internal fun SettingsNavItem(
    icon: ImageVector,
    title: String,
    supporting: String?,
    onClick: () -> Unit,
    selected: Boolean = false,
    shapes: ListItemShapes = ListItemDefaults.shapes(),
) {
    SegmentedListItem(
        onClick = onClick,
        shapes = shapes,
        supportingContent = supporting?.let { { Text(it) } },
        leadingContent = { Icon(icon, contentDescription = null) },
        colors = ListItemDefaults.segmentedColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
        modifier = Modifier.heightIn(min = MaterialTheme.spacing.touchTarget),
    ) {
        Text(title)
    }
}

@Composable
internal fun SettingsSwitchItem(
    icon: ImageVector,
    title: String,
    supporting: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    enabled: Boolean = true,
    shapes: ListItemShapes = ListItemDefaults.shapes(),
) {
    SegmentedListItem(
        checked = checked,
        onCheckedChange = onChecked,
        shapes = shapes,
        enabled = enabled,
        supportingContent = { Text(supporting) },
        leadingContent = { Icon(icon, contentDescription = null) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .heightIn(min = MaterialTheme.spacing.touchTarget)
            .semantics { role = Role.Switch },
    ) {
        Text(title)
    }
}

@Composable
internal fun currencyDisplayName(code: CurrencyCode): String {
    if (code.value == "EUR") return stringResource(R.string.settings_currency_eur)
    return runCatchingCancellable {
        val cur = Currency.getInstance(code.value)
        "${cur.displayName} (${cur.symbol})"
    }.getOrElse { code.value }
}

@Composable
internal fun formatRelativeBackup(instant: Instant, now: Instant): String {
    val zone = ZoneId.systemDefault()
    val local = instant.atZone(zone)
    val today = now.atZone(zone)
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(local)
    val days = ChronoUnit.DAYS.between(local.toLocalDate(), today.toLocalDate())
    return when (days) {
        0L -> stringResource(R.string.settings_backup_relative_today, time)
        1L -> stringResource(R.string.settings_backup_relative_yesterday, time)
        else -> DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).format(local)
    }
}

@Composable
internal fun SwitchRow(
    label: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    supporting: String? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = MaterialTheme.spacing.touchTarget)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onChecked,
            )
            .padding(vertical = MaterialTheme.spacing.tight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) {
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFF2F0EA)
@Composable
internal fun SettingsRootPreview() {
    TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
        SettingsScreen(
            state = sampleSettingsState(),
            onOpen = {},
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

internal fun sampleSettingsState() = SettingsUiState(
    now = Instant.parse("2026-11-18T10:00:00Z"),
    baseCurrency = CurrencyCode("EUR"),
    versionName = "0.1.0",
    theme = "system",
    lockEnabled = true,
    captureEnabled = true,
    bankingApps = listOf(
        BankingAppUi("Bank A", "bank.a"),
        BankingAppUi("Bank B", "bank.b"),
        BankingAppUi("Bank C", "bank.c"),
    ),
    nanoStatus = NanoStatusUi.AVAILABLE,
    autoBackupUri = "content://tree/primary%3ATameki",
    autoBackupLastSuccess = Instant.parse("2026-11-17T21:10:00Z"),
)
