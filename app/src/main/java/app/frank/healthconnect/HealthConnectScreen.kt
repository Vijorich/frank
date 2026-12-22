package app.frank.healthconnect

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.enabledMetricKinds
import app.frank.nutrition.parseInstantOrNull
import app.frank.nutrition.unitLabels
import app.frank.ui.AppButton
import app.frank.ui.AppButtonSize
import app.frank.ui.AppIconButton
import app.frank.ui.ConfirmDialog
import app.frank.ui.DataPanel
import app.frank.ui.cappedContentColumn
import app.frank.ui.Dimens
import app.frank.ui.heading
import app.frank.ui.EmptyState
import app.frank.ui.ExpressiveLeadingIcon
import app.frank.ui.ExpressiveLeadingPlate
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveListItemModel
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.ExpressiveStackedList
import app.frank.ui.ExpressiveToggleItem
import app.frank.ui.SectionHeader
import app.frank.ui.VerticalDisclosure
import app.frank.ui.WriteFailureBanner
import app.frank.ui.EffectsCrossfade
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.rememberIs24Hour
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentSet
import java.time.ZoneId

class HealthConnectScreenDeps(
    val repo: NutritionRepository,
    val controller: HealthConnectController,
    /** Source of the profile sex: cycle tracking is hidden for men. */
    val profileRepo: HealthProfileRepository? = null,
) {
    companion object {
        fun fromGraph() = HealthConnectScreenDeps(
            App.graph.nutritionRepo,
            App.graph.healthConnectController,
            App.graph.healthProfileRepo,
        )
    }
}

sealed interface HealthConnectUiState {
    data object Loading : HealthConnectUiState
    data object Unavailable : HealthConnectUiState
    data object NeedsUpdate : HealthConnectUiState
    data object NoPermission : HealthConnectUiState

    /** At least one read permission is granted; the flags offer the remaining
     *  affordances (more types, export opt-in). */
    data class Ready(
        val missingRead: Boolean,
        val missingWrite: Boolean,

        /** Metrics whose Health Connect read permission is not granted. */
        val missingKinds: Set<MetricKind> = emptySet(),
    ) : HealthConnectUiState
}

/** Wires the [HealthConnectViewModel] (created against [deps] so tests can inject
 *  their own) and renders [HealthConnectContent] from its state. Permission sheets
 *  are Activity-result contracts, so the launcher lives here for the composition's
 *  lifetime only — nothing outlives the screen. */
@Composable
fun HealthConnectScreen(
    onBack: () -> Unit,
    onOpenMetric: (MetricKind) -> Unit,
    deps: HealthConnectScreenDeps = HealthConnectScreenDeps.fromGraph(),
    vm: HealthConnectViewModel = viewModel(initializer = { HealthConnectViewModel(deps) }),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val display by vm.display.collectAsStateWithLifecycle()

    val syncDoneFormat = stringResource(R.string.hc_sync_done)
    val syncUptodateText = stringResource(R.string.hc_sync_uptodate)
    val syncFailedText = stringResource(R.string.hc_sync_failed)
    val syncFailedPermissionText = stringResource(R.string.hc_sync_failed_permission)
    val exportDeniedText = stringResource(R.string.hc_export_denied)
    val cycleDeniedText = stringResource(R.string.hc_cycle_denied)
    val dataRemovedText = stringResource(R.string.hc_data_removed)

    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        val text = when (effect) {
            is HealthConnectEffect.SyncDone ->
                syncDoneFormat.format(
                    effect.imported,
                    effect.updated,
                    effect.removed,
                    effect.exported
                )

            HealthConnectEffect.SyncUpToDate -> syncUptodateText
            is HealthConnectEffect.SyncFailed ->
                if (effect.permissionRevoked) syncFailedPermissionText else syncFailedText

            HealthConnectEffect.ExportDenied -> exportDeniedText
            HealthConnectEffect.CycleDenied -> cycleDeniedText
            HealthConnectEffect.DataRemoved -> dataRemovedText
        }
        show(text)
    }

    // The result contract carries no request identity, so the shell remembers
    // which sheet it launched and reports it back to the VM.
    var pendingSheet by rememberSaveable {
        mutableStateOf(HealthConnectViewModel.PermissionSheet.READ)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { granted -> vm.onPermissionsResult(granted, pendingSheet) }
    LaunchedEffect(vm) {
        vm.refreshAvailability()
    }

    HealthConnectContent(
        state = state,
        snackbarHostState = snackbar.host,
        lastSyncIso = deps.controller.prefs.lastSyncIso,
        measurements = display.measurements,
        weight = display.weight,
        today = display.today,
        enabledKinds = display.settings.enabledMetricKinds().toPersistentSet(),
        zone = deps.repo.zone(),
        units = DisplayUnits(
            length = display.settings.lengthUnit ?: "cm",
            weight = display.settings.weightUnit ?: "kg",
        ),
        weightUnit = display.settings.weightUnit ?: "kg",
        dateFormat = display.settings.dateFormat,
        weightPrecision = display.settings.weightPrecision,
        onBack = onBack,
        onOpenMetric = onOpenMetric,
        onSyncNow = vm::syncNow,
        onAutoSyncChange = vm::setAutoSync,
        onExportChange = vm::setExportEnabled,
        onCycleChange = vm::setCycleEnabled,
        onRemoveImportedData = vm::removeImportedData,
        onOpenInStore = { deps.controller.openInStore() },
        onRequestReadPermissions = {
            pendingSheet = HealthConnectViewModel.PermissionSheet.READ
            permissionLauncher.launch(HealthConnectTypes.read)
        },
        onRequestExportPermissions = {
            pendingSheet = HealthConnectViewModel.PermissionSheet.EXPORT
            permissionLauncher.launch(HealthConnectTypes.read + HealthConnectTypes.write)
        },
        onRequestCyclePermissions = {
            pendingSheet = HealthConnectViewModel.PermissionSheet.CYCLE
            permissionLauncher.launch(setOf(HealthConnectTypes.MENSTRUATION_READ))
        },
        onRetryPersist = vm::retryPersist,
    )
}

/** Stateless renderer; [buildParameterRows] output is memoized on its data keys
 *  instead of being recomputed on every recomposition. */
@Composable
internal fun HealthConnectContent(
    state: HealthConnectScreenState,
    snackbarHostState: SnackbarHostState,
    lastSyncIso: String?,
    measurements: ImmutableList<MeasurementEntry>,
    weight: ImmutableList<WeightEntry>,
    today: String,
    enabledKinds: ImmutableSet<MetricKind>,
    zone: ZoneId,
    units: DisplayUnits,
    weightUnit: String,
    dateFormat: String?,
    /** The user's weight precision, so the weight row prints `75.0` or `75.05`
     *  exactly like the weight section and the health hub. */
    weightPrecision: Double? = null,
    onBack: () -> Unit = {},
    onOpenMetric: (MetricKind) -> Unit = {},
    onSyncNow: () -> Unit = {},
    onAutoSyncChange: (Boolean) -> Unit = {},
    onExportChange: (Boolean) -> Unit = {},
    onCycleChange: (Boolean) -> Unit = {},
    onRemoveImportedData: () -> Unit = {},
    onOpenInStore: () -> Unit = {},
    onRequestReadPermissions: () -> Unit = {},
    onRequestExportPermissions: () -> Unit = {},
    onRequestCyclePermissions: () -> Unit = {},
    onRetryPersist: () -> Unit = {},
) {
    val locale = uiLocale()
    val is24Hour = rememberIs24Hour()
    val resources = ParameterRowResources(
        walkIcon = ImageVector.vectorResource(R.drawable.ic_walk),
        bedtimeIcon = ImageVector.vectorResource(R.drawable.ic_bedtime),
        timerIcon = ImageVector.vectorResource(R.drawable.ic_timer),
        fireIcon = ImageVector.vectorResource(R.drawable.ic_fire),
        heartIcon = ImageVector.vectorResource(R.drawable.monitor_heart_outline),
        bodyIcon = ImageVector.vectorResource(R.drawable.monitoring),
        noDataText = stringResource(R.string.hc_param_no_data),
        avgFormat = stringResource(R.string.hc_param_avg_7d),
        lastDateFormat = stringResource(R.string.hc_param_last_date),
        kindLabels = healthConnectRowKinds.associateWith { kind ->
            stringResource(MeasurementCatalog.spec(kind).labelRes)
        },
        needsAccessText = stringResource(R.string.hc_param_needs_access),
        unitLabels = unitLabels(),
    )
    val missingKinds = (state.availability as? HealthConnectUiState.Ready)?.missingKinds.orEmpty()
    val rows = remember(
        measurements,
        weight,
        today,
        zone,
        units,
        weightUnit,
        enabledKinds,
        missingKinds,
        locale,
        dateFormat,
        weightPrecision
    ) {
        buildParameterRows(
            measurements,
            weight,
            today,
            zone,
            units,
            weightUnit,
            enabledKinds,
            missingKinds,
            locale,
            dateFormat,
            weightPrecision,
            resources
        )
    }
    val rowsByKind = remember(rows) { rows.associateBy { it.kind } }
    // The section row models below are remembered, so their click closures read the
    // latest callbacks instead of capturing one lambda per recomposition.
    val latestOpenMetric by rememberUpdatedState(onOpenMetric)
    val latestRequestReadPermissions by rememberUpdatedState(onRequestReadPermissions)

    val syncLastFormat = stringResource(R.string.hc_sync_last)
    val syncNeverText = stringResource(R.string.hc_sync_never)
    val lastSyncText =
        remember(lastSyncIso, zone, dateFormat, locale, is24Hour, syncLastFormat, syncNeverText) {
            lastSyncIso
                ?.let { iso ->
                    parseInstantOrNull(iso)?.let {
                        syncLastFormat.format(
                            NutritionFormats.formatDateTime(
                                it,
                                zone,
                                dateFormat,
                                locale,
                                is24Hour,
                            )
                        )
                    }
                }
                ?: syncNeverText
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.hc_title)) },
                navigationIcon = {
                    AppIconButton(onClick = onBack) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .cappedContentColumn()
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
            ) {
                WriteFailureBanner(
                    failed = state.writeFailed,
                    onRetry = onRetryPersist,
                    modifier = Modifier.padding(
                        horizontal = screenGutter(),
                        vertical = Dimens.space8,
                    ),
                )
                EffectsCrossfade(
                    targetState = state.availability,
                    modifier = Modifier.fillMaxSize(),
                    label = "healthConnectAvailability",
                ) { availability ->
                    when (availability) {
                        HealthConnectUiState.Loading -> Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            val loadingLabel = stringResource(R.string.loading_health_connect)
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                AppLoadingIndicator(
                                    modifier = Modifier
                                        .size(Dimens.progressIndicatorSize)
                                        .testTag("hc-loading"),
                                    contentDescription = loadingLabel,
                                )
                                Spacer(Modifier.height(Dimens.space8))
                                Text(loadingLabel, style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        HealthConnectUiState.Unavailable -> CenteredEmptyPane {
                            EmptyState(
                                title = stringResource(R.string.hc_unavailable_title),
                                description = stringResource(R.string.hc_unavailable_desc),
                                icon = ImageVector.vectorResource(R.drawable.monitor_heart_outline),
                                modifier = Modifier.testTag("hc-unavailable"),
                            ) {
                                AppButton(
                                    onClick = onOpenInStore,
                                    modifier = Modifier.testTag("hc-install-button"),
                                ) {
                                    Text(stringResource(R.string.hc_install))
                                }
                            }
                        }

                        HealthConnectUiState.NeedsUpdate -> CenteredEmptyPane {
                            EmptyState(
                                title = stringResource(R.string.hc_update_title),
                                description = stringResource(R.string.hc_update_desc),
                                icon = ImageVector.vectorResource(R.drawable.monitor_heart_outline),
                                modifier = Modifier.testTag("hc-needs-update"),
                            ) {
                                AppButton(
                                    onClick = onOpenInStore,
                                    modifier = Modifier.testTag("hc-update-button"),
                                ) {
                                    Text(stringResource(R.string.hc_update))
                                }
                            }
                        }

                        HealthConnectUiState.NoPermission -> CenteredEmptyPane {
                            EmptyState(
                                title = stringResource(R.string.hc_permission_title),
                                description = stringResource(R.string.hc_permission_desc),
                                icon = ImageVector.vectorResource(R.drawable.monitor_heart_outline),
                                modifier = Modifier.testTag("hc-no-permission"),
                            ) {
                                AppButton(
                                    onClick = onRequestReadPermissions,
                                    modifier = Modifier.testTag("hc-allow-button"),
                                ) {
                                    Text(stringResource(R.string.hc_allow))
                                }
                            }
                        }

                        is HealthConnectUiState.Ready -> {
                            var removeDialogOpen by remember { mutableStateOf(false) }
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                DataPanel(
                                    modifier = Modifier
                                        .testTag("hc-sync-card")
                                        .padding(top = Dimens.space16),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        ExpressiveLeadingPlate(
                                            icon = ImageVector.vectorResource(R.drawable.monitor_heart_outline),
                                        )
                                        Spacer(Modifier.width(Dimens.space16))
                                        Column {
                                            Text(
                                                stringResource(R.string.hc_status_connected),
                                                style = MaterialTheme.typography.titleMediumEmphasized,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.heading(),
                                            )
                                            Text(
                                                lastSyncText,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.testTag("hc-last-sync"),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(Dimens.space16))
                                    AppButton(
                                        // The button owns the busy state: it keeps its
                                        // label and height instead of reserving a progress
                                        // band under itself (§5.3). The VM ignores
                                        // re-entry while syncing.
                                        onClick = { if (!state.syncing) onSyncNow() },
                                        enabled = true,
                                        loading = state.syncing,
                                        // Full-width primary tier: this is the pane's one CTA.
                                        size = AppButtonSize.M,
                                        leadingIcon = ImageVector.vectorResource(R.drawable.refresh),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("hc-sync-button"),
                                    ) {
                                        Text(stringResource(R.string.hc_sync_now))
                                    }
                                }
                                // Only enabled metrics are listed; the metrics
                                // picker is the one place to switch one on. A section
                                // left without rows goes with its header. Built inside
                                // a remember: the models (and their icons) are pure
                                // values of the row map, not per-composition work.
                                val shieldIcon = ImageVector.vectorResource(R.drawable.shield)
                                val chevronIcon =
                                    ImageVector.vectorResource(R.drawable.chevron_right)
                                val sections = remember(rowsByKind, shieldIcon, chevronIcon) {
                                    healthConnectSections.mapNotNull { section ->
                                        val items = section.kinds
                                            .mapNotNull(rowsByKind::get)
                                            .filter { it.enabled }
                                            .map { row ->
                                                ExpressiveListItemModel(
                                                    headline = row.label,
                                                    supportingText = row.supporting,
                                                    leadingIcon = row.icon,
                                                    // Rows navigate to their trends
                                                    // screen except the permission ask,
                                                    // which swaps the chevron for the
                                                    // shield.
                                                    trailingIcon = if (row.needsAccess) {
                                                        shieldIcon
                                                    } else {
                                                        chevronIcon
                                                    },
                                                    onClick = {
                                                        if (row.needsAccess) {
                                                            latestRequestReadPermissions()
                                                        } else {
                                                            latestOpenMetric(row.kind)
                                                        }
                                                    },
                                                    testTag = "hc-row-${row.kind.name}",
                                                )
                                            }
                                            .toImmutableList()
                                        if (items.isEmpty()) null else section to items
                                    }
                                }
                                sections.forEach { (section, items) ->
                                    SectionHeader(
                                        stringResource(section.titleRes),
                                        horizontalPadding = screenGutter(),
                                    )
                                    ExpressiveStackedList(
                                        items = items,
                                        modifier = Modifier
                                            .padding(horizontal = screenGutter())
                                            .testTag(section.testTag),
                                    )
                                }
                                SectionHeader(
                                    stringResource(R.string.hc_section_settings),
                                    horizontalPadding = screenGutter(),
                                )
                                // The cycle toggle is a women's feature: it
                                // disappears for a male profile, along with its
                                // slot in the shared settings stack.
                                val settingsCount = if (state.cycleVisible) 3 else 2
                                ExpressiveStackedGroup(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = screenGutter()),
                                ) {
                                    ExpressiveToggleItem(
                                        title = stringResource(R.string.hc_auto_sync),
                                        checked = state.autoSync,
                                        onCheckedChange = onAutoSyncChange,
                                        modifier = Modifier.testTag("hc-auto-sync"),
                                        position = stackedListItemPosition(0, settingsCount),
                                    )
                                    ExpressiveToggleItem(
                                        title = stringResource(R.string.hc_export),
                                        checked = state.exportEnabled,
                                        onCheckedChange = { on ->
                                            onExportChange(on)
                                            if (on) onRequestExportPermissions()
                                        },
                                        modifier = Modifier.testTag("hc-export"),
                                        position = stackedListItemPosition(1, settingsCount),
                                    )
                                    if (state.cycleVisible) {
                                        ExpressiveToggleItem(
                                            title = stringResource(R.string.hc_cycle),
                                            subtitle = stringResource(R.string.hc_cycle_desc),
                                            checked = state.cycleEnabled,
                                            onCheckedChange = { on ->
                                                onCycleChange(on)
                                                if (on) onRequestCyclePermissions()
                                            },
                                            modifier = Modifier.testTag("hc-cycle"),
                                            position = stackedListItemPosition(2, settingsCount),
                                        )
                                    }
                                }
                                VerticalDisclosure(visible = availability.missingRead) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Spacer(Modifier.height(Dimens.space12))
                                        ExpressiveStackedList(
                                            items = listOf(
                                                ExpressiveListItemModel(
                                                    headline = stringResource(R.string.hc_manage_perms),
                                                    leadingIcon = shieldIcon,
                                                    onClick = onRequestReadPermissions,
                                                    testTag = "hc-manage-perms",
                                                ),
                                            ).toImmutableList(),
                                            modifier = Modifier.padding(horizontal = screenGutter()),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(Dimens.space12))
                                ExpressiveListItem(
                                    headline = stringResource(R.string.hc_remove_data),
                                    supportingText = stringResource(R.string.hc_remove_data_desc),
                                    leading = {
                                        ExpressiveLeadingIcon(
                                            icon = ImageVector.vectorResource(R.drawable.delete),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    onClick = { removeDialogOpen = true },
                                    modifier = Modifier
                                        .padding(horizontal = screenGutter())
                                        .testTag("hc-remove-data"),
                                )
                                Spacer(Modifier.height(Dimens.space24))
                            }

                            if (removeDialogOpen) {
                                ConfirmDialog(
                                    title = stringResource(R.string.hc_remove_data),
                                    text = stringResource(R.string.hc_remove_data_dialog),
                                    onConfirm = {
                                        removeDialogOpen = false
                                        onRemoveImportedData()
                                    },
                                    onDismiss = { removeDialogOpen = false },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The permission/unavailable/update panes are short: centring them matches the
 *  other empty screens instead of leaving the copy clinging to the top. */
@Composable
private fun CenteredEmptyPane(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}
