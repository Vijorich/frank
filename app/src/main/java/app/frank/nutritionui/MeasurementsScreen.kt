package app.frank.nutritionui

import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.DailyPoint
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MeasurementStats
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.WellnessSignals
import app.frank.nutrition.WeightStats
import app.frank.nutrition.weightRulerStep
import app.frank.capture.ImageEncoder
import app.frank.progressphotos.MAX_PHOTOS_PER_WEIGHT
import app.frank.progressphotos.ProgressPhotoStore
import app.frank.ui.AppFab
import app.frank.ui.AppIconButton
import app.frank.ui.cappedContentColumn
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.WeightEditDialog
import app.frank.ui.WriteFailureBanner
import app.frank.ui.rememberFabExpandState
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.rememberPanePagerStep
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.LocalDate

internal const val ZONE_STRIP_POINTS = 10

class MeasurementsScreenDeps(
    val repo: NutritionRepository,
    val profileRepo: HealthProfileRepository,
    // Preview/test fallback only (production goes through fromGraph): a stable
    // scratch dir instead of the process CWD, so a preview listing never scans
    // an arbitrary directory.
    val photoStore: ProgressPhotoStore = ProgressPhotoStore(
        java.io.File(
            System.getProperty("java.io.tmpdir") ?: System.getProperty("user.home") ?: ".",
            "frank-progress-photos-preview",
        )
    ),
) {
    companion object {
        fun fromGraph() = MeasurementsScreenDeps(
            App.graph.nutritionRepo,
            App.graph.healthProfileRepo,
            App.graph.progressPhotoStore,
        )
    }
}

/** Two-way binding between the metric pager and the selection state. Page
 *  changes publish their metric as the selection; selection changes that did
 *  not come from the pager (pill taps, deep links) land on it via the second
 *  flow, which also re-fires when the kinds list changes: an enabling that
 *  arrives after the selection (DataStore writes are async) must still find
 *  its page. Pager-originated selections are tagged and skipped, so a drag or
 *  programmatic step never becomes a second target. External selections cancel
 *  the in-flight step and retarget immediately. */
@Composable
internal fun MetricPagerSelectionEffect(
    pagerState: PagerState,
    enabledKinds: List<MetricKind>,
    selected: MetricKind,
    onSelect: (MetricKind) -> Unit,
) {
    val kindsRef = rememberUpdatedState(enabledKinds)
    val selectedRef = rememberUpdatedState(selected)
    val onSelectRef = rememberUpdatedState(onSelect)
    // The step object outlives individual compositions and reads the animator
    // scale and the spec through state: a mid-session toggle reaches the
    // in-flight collector.
    val pagerStep = rememberPanePagerStep()
    LaunchedEffect(pagerState) {
        // A programmatic step owns the selection. Mid-flight page changes must
        // not echo back as a new target and reverse the animation. A drag still
        // publishes its closest page, but that same page is not a second target.
        var programmaticStep = false
        var pagerSelection: Int? = null
        launch {
            snapshotFlow { pagerState.currentPage }.collect { page ->
                if (!programmaticStep) {
                    pagerSelection = page
                    kindsRef.value.getOrNull(page)?.let(onSelectRef.value)
                }
            }
        }
        launch {
            snapshotFlow { kindsRef.value.indexOf(selectedRef.value) }
                .collectLatest { target ->
                    if (target == pagerSelection) {
                        pagerSelection = null
                        return@collectLatest
                    }
                    // An external selection cancels the in-flight step and starts
                    // the newest target immediately.
                    if (target >= 0 &&
                        (target != pagerState.targetPage ||
                            pagerState.currentPageOffsetFraction != 0f)
                    ) {
                        programmaticStep = true
                        try {
                            pagerStep.step(pagerState, target)
                        } finally {
                            programmaticStep = false
                        }
                    }
                }
        }
    }
}

@Composable
fun MeasurementsScreen(
    onBack: () -> Unit,
    autoAdd: Boolean = false,
    initialMetric: MetricKind? = null,
    deps: MeasurementsScreenDeps = MeasurementsScreenDeps.fromGraph(),
    vm: MeasurementsViewModel = viewModel(
        initializer = {
            // Seed the registry-bound handle with the launch arguments (deep link /
            // FAB intent) via the default-args extras, the production equivalent of
            // the test-only SavedStateHandle(initialState) constructor.
            val extras = MutableCreationExtras(this).apply {
                set(DEFAULT_ARGS_KEY, Bundle().apply {
                    putString(MeasurementsViewModel.KEY_SELECTED, initialMetric?.name)
                    // The weight card's add action opens the editor once: seed the saved
                    // session, exactly as an add tap would.
                    if (autoAdd) {
                        putString(
                            MeasurementsViewModel.KEY_WEIGHT_DIALOG,
                            MeasurementsViewModel.WEIGHT_ADD,
                        )
                    }
                })
            }
            MeasurementsViewModel(deps, extras.createSavedStateHandle())
        },
    ),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val deletedMessage = stringResource(R.string.weight_deleted)
    val undoLabel = stringResource(R.string.action_undo)
    val photoFailedMessage = stringResource(R.string.photos_add_failed)
    val photoDeleteFailedMessage = stringResource(R.string.photos_delete_failed)
    // Cached: this map feeds the effect handler, and a resource lookup per milestone
    // per recomposition is avoidable work on a screen whose state re-emits often.
    val pluralResources = LocalContext.current.resources
    val labelsLocale = uiLocale()
    val milestoneLabels = remember(pluralResources, labelsLocale) {
        WeightStats.STREAK_MILESTONES.associateWith { milestone ->
            pluralResources.getQuantityString(
                R.plurals.streak_milestone_snack,
                milestone,
                milestone,
            )
        }
    }
    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        when (effect) {
            is MeasurementsEffect.WeightDeleted -> destructiveUndo(
                deletedMessage, undoLabel,
            ) { vm.undoDeleteWeight(effect.entry) }

            is MeasurementsEffect.BodyDeleted -> destructiveUndo(
                deletedMessage, undoLabel,
            ) { vm.undoDeleteBody(effect.entry) }

            is MeasurementsEffect.Milestone -> milestoneLabels[effect.days]?.let { show(it) }
            is MeasurementsEffect.PhotoAddFailed -> show(photoFailedMessage, replace = true)
            is MeasurementsEffect.PhotoDeleteFailed -> show(photoDeleteFailedMessage, replace = true)
        }
    }

    val context = LocalContext.current
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS_PER_WEIGHT),
    ) { uris ->
        if (uris.isNotEmpty()) {
            // The same normalize-and-downscale pass every other picked image
            // takes (EXIF rotation, 1568px, JPEG q85) — raw originals would
            // render rotated and pile up megabytes in filesDir.
            vm.addWeightPhotos(
                uris.map { uri ->
                    { ImageEncoder.encodeWithBytes(context, uri).getOrNull()?.jpegBytes }
                },
            )
        }
    }

    val actions = MeasurementsActions(
        onBack = onBack,
        onSelect = vm::select,
        onSetWeightAddOpen = vm::setWeightAddOpen,
        onEditWeight = vm::editWeight,
        onDeleteWeight = vm::deleteWeight,
        onSetBodyAddKind = vm::setBodyAddKind,
        onEditBody = vm::editBody,
        onDeleteBody = vm::deleteBody,
        onSetMetricsPickerOpen = vm::setMetricsPickerOpen,
        onSetInfoOpen = vm::setInfoOpen,
        onSetZoneOpen = vm::setZoneOpen,
        onSaveWeight = vm::saveWeight,
        onSaveMeasurement = vm::saveMeasurement,
        onToggleMetric = vm::toggleMetric,
        onToggleHistory = vm::toggleHistoryExpanded,
        onDismissWeightDialog = vm::dismissWeightDialog,
        onDismissBodyDialog = vm::dismissBodyDialog,
        onRetryWrite = vm::retryWrite,
        onAddPhoto = {
            photoPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        },
        onRemoveWeightPhoto = vm::removeWeightPhoto,
    )

    MeasurementsContent(
        state = state,
        snackbarHostState = snackbar.host,
        actions = actions,
    )
}

/** Stateless measurements renderer; derivation lives in [MeasurementsViewModel]. */
@Composable
internal fun MeasurementsContent(
    state: MeasurementsUiState,
    snackbarHostState: SnackbarHostState,
    actions: MeasurementsActions,
) {
    val selected = state.selected
    val enabledKinds = state.enabledKinds
    val unit = state.weightUnit ?: DEFAULT_WEIGHT_UNIT
    val locale = uiLocale()
    val units = DisplayUnits(NutritionFormats.lengthUnit(state.lengthUnit, locale), unit)
    val zone = state.zone
    val today = state.today
    val weight = state.weight
    val settingsDateFormat = state.dateFormat
    val weightEditorPhotos = remember(state.weightEditorPhotoIds, state.photos) {
        val byId = state.photos.associateBy { it.id }
        state.weightEditorPhotoIds.mapNotNull { id -> byId[id] }
    }

    val todayEpochDay = state.todayEpochDay
    val strength = state.trendStrength
    val target = state.target
    val weightPrecision = state.weightPrecision

    val wTrendPoints = state.wTrendPoints
    val wLatest = state.wLatest
    val wAvg7 = state.wAvg7
    val wChange = state.wChange
    val wStats = state.wStats
    val wRamp = state.wRamp
    val weightZoneStrip = state.weightZoneStrip
    // The selected pane's derived data: dialogs and the info strip read it, while
    // every pager page reads its own kind's entry from state.panes.
    val selectedPane = state.panes[selected]
    val selectedSpec = selectedPane?.spec ?: MeasurementCatalog.spec(selected)
    val infoStrip = if (selected == MetricKind.WEIGHT) weightZoneStrip else selectedPane?.zoneStrip
    // The strip-tap analysis needs the 7-night window; every other metric is
    // judged by the single latest reading plus the week delta already in stats.
    val sleepAnalysis = if (selected == MetricKind.SLEEP_MINUTES) {
        val sleepEntries = state.panes[MetricKind.SLEEP_MINUTES]?.entries.orEmpty()
        remember(sleepEntries, zone, today) {
            WellnessSignals.sleepStats(
                dailyMeasurementAverages(
                    sleepEntries,
                    LocalDate.parse(today).minusDays(7).toString(),
                    today,
                    zone,
                ).map { DailyPoint(it.first, it.second) }
            )
        }
    } else {
        null
    }
    val dialogs = state.dialogs
    val formatDate: (Long) -> String = remember(settingsDateFormat, locale) {
        { day ->
            NutritionFormats.formatDate(
                LocalDate.ofEpochDay(day).toString(),
                settingsDateFormat,
                locale
            )
        }
    }
    val fab = rememberFabExpandState()
    Scaffold(
        modifier = Modifier.nestedScroll(fab.nestedScrollConnection),
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        MetricSelector(
                            enabled = enabledKinds.toImmutableList(),
                            selected = selected,
                            onSelect = actions.onSelect,
                        )
                    },
                    navigationIcon = {
                        AppIconButton(onClick = actions.onBack) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.arrow_back),
                                contentDescription = stringResource(R.string.cd_back)
                            )
                        }
                    },
                    actions = {
                        AppIconButton(
                            onClick = { actions.onSetMetricsPickerOpen(true) },
                            modifier = Modifier.testTag("metric-add"),
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.category),
                                contentDescription = stringResource(R.string.measurements_manage_metrics),
                            )
                        }
                    },
                )
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    WriteFailureBanner(
                        failed = state.writeFailed,
                        onRetry = actions.onRetryWrite,
                        modifier = Modifier
                            .cappedContentColumn(list = true)
                            .padding(horizontal = Dimens.space16, vertical = Dimens.space8),
                    )
                }
            }
        },
        floatingActionButton = {
            AppFab(
                label = if (selected == MetricKind.WEIGHT) {
                    stringResource(R.string.weight_add)
                } else {
                    stringResource(R.string.measurement_add_format, metricLabel(selected))
                },
                icon = ImageVector.vectorResource(R.drawable.add),
                onClick = {
                    when (selected) {
                        MetricKind.WEIGHT -> actions.onSetWeightAddOpen(true)
                        else -> actions.onSetBodyAddKind(selected)
                    }
                },
                state = fab,
                modifier = Modifier.testTag("measurement-add-fab"),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            // The metric panes are pager pages: the neighbor pane is pre-composed
            // beside the current one and follows the finger, so the flip is
            // seamless and reversible, gated at the first/last metric. Selection
            // tracks the page live (chips, FAB); every pane reads its own data
            // from state.panes. Photos belong to weight entries and open with
            // their weight editor.
            val kindsRef = rememberUpdatedState(enabledKinds)
            val pagerState = rememberPagerState(
                initialPage = enabledKinds.indexOf(selected).coerceAtLeast(0),
            ) { kindsRef.value.size }
            MetricPagerSelectionEffect(pagerState, enabledKinds, selected, actions.onSelect)
            PanePager(
                state = pagerState,
                key = { page -> kindsRef.value.getOrNull(page)?.name ?: page.toString() },
                modifier = Modifier
                    .contentColumn(list = true)
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
            ) { page ->
                val kind = kindsRef.value.getOrNull(page) ?: MetricKind.WEIGHT
                val pane = state.panes[kind]
                // The history lists below walk a pre-derived month grouping: keying
                // the derivation on the history list and zone keeps a recomposition
                // (a dialog toggle re-emits the whole state) from re-sorting the
                // full history inside the LazyColumn scope.
                val weightGroups = if (kind == MetricKind.WEIGHT) {
                    remember(weight, zone) { historyGroups(weight, zone) { it.loggedAtIso } }
                } else {
                    null
                }
                val bodyGroups = if (kind != MetricKind.WEIGHT) {
                    val entries = pane?.entries.orEmpty()
                    remember(entries, zone) { historyGroups(entries, zone) { it.loggedAtIso } }
                } else {
                    null
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        bottom = Dimens.scrollFabClearance,
                    ),
                ) {
                        item(key = "body", contentType = "metricbody") {
                            Column(Modifier.fillMaxWidth()) {
                                when (kind) {
                                    MetricKind.WEIGHT -> WeightBodySection(
                                        weight = weight,
                                        dateFormat = settingsDateFormat,
                                        unit = unit,
                                        weightPrecision = weightPrecision,
                                        locale = locale,
                                        zone = zone,
                                        target = target,
                                        ramp = wRamp,
                                        trendPoints = wTrendPoints,
                                        strength = strength,
                                        formatDate = formatDate,
                                        zoneStrip = weightZoneStrip,
                                        latest = wLatest,
                                        avg7 = wAvg7,
                                        changeGrams = wChange,
                                        stats = wStats,
                                        onInfoClick = { actions.onSetInfoOpen(true) },
                                        onZoneClick = { actions.onSetZoneOpen(true) },
                                    )

                                    else -> BodyMetricBodySection(
                                        kind = kind,
                                        spec = pane?.spec ?: MeasurementCatalog.spec(kind),
                                        entries = pane?.entries.orEmpty(),
                                        latest = pane?.latest,
                                        change = pane?.change,
                                        average = pane?.average,
                                        stats = pane?.stats ?: MeasurementStats.summary(
                                            emptyList(),
                                            strength,
                                            todayEpochDay,
                                            null,
                                            zone,
                                        ),
                                        points = pane?.points.orEmpty(),
                                        strength = strength,
                                        formatDate = formatDate,
                                        zoneStrip = pane?.zoneStrip,
                                        dateFormat = settingsDateFormat,
                                        units = units,
                                        locale = locale,
                                        zone = zone,
                                        onInfo = { actions.onSetInfoOpen(true) },
                                        onZone = { actions.onSetZoneOpen(true) },
                                    )
                                }
                            }
                        }
                        when (kind) {
                            MetricKind.WEIGHT -> {
                                weightGroups?.let { groups ->
                                    weightHistory(
                                        groups = groups,
                                        zone = zone,
                                        unit = unit,
                                        weightPrecision = weightPrecision,
                                        locale = locale,
                                        target = target,
                                        rowsPerPage = HistoryPreviewRows,
                                        expanded = state.historyExpanded,
                                        onToggleExpanded = actions.onToggleHistory,
                                        onEdit = actions.onEditWeight,
                                        onDelete = actions.onDeleteWeight,
                                    )
                                }
                            }

                            else -> bodyGroups?.let { groups ->
                                bodyMetricHistory(
                                    kind = kind,
                                    groups = groups,
                                    zone = zone,
                                    units = units,
                                    locale = locale,
                                    rowsPerPage = HistoryPreviewRows,
                                    expanded = state.historyExpanded,
                                    onToggleExpanded = actions.onToggleHistory,
                                    onEdit = actions.onEditBody,
                                    onDelete = actions.onDeleteBody,
                                )
                            }
                        }
                    }
            }
        }
    }

    dialogs.weightEditor?.let { editor ->
        WeightEditDialog(
            entry = editor.entry,
            initialUnit = unit,
            initialGrams = wLatest?.weightG,
            precision = weightRulerStep(state.weightPrecision),
            zone = zone,
            dateFormat = settingsDateFormat,
            locale = locale,
            photos = weightEditorPhotos,
            onAddPhoto = actions.onAddPhoto,
            onRemovePhoto = actions.onRemoveWeightPhoto,
            onDismiss = actions.onDismissWeightDialog,
            onSave = actions.onSaveWeight,
        )
    }

    dialogs.bodyEditor?.let { editor ->
        MeasurementEditDialog(
            kind = editor.kind,
            entry = editor.entry,
            initialCanonical = state.initialCanonical[editor.kind],
            units = units,
            zone = zone,
            dateFormat = settingsDateFormat,
            locale = locale,
            onDismiss = actions.onDismissBodyDialog,
            onSave = { canonical, iso ->
                actions.onSaveMeasurement(editor.kind, canonical, iso)
            },
        )
    }

    if (dialogs.metricsPickerOpen) {
        MetricPickerDialog(
            enabled = state.enabledSet.toImmutableSet(),
            kinds = MeasurementCatalog.trackableKinds.toImmutableList(),
            onToggle = actions.onToggleMetric,
            onDismiss = { actions.onSetMetricsPickerOpen(false) },
        )
    }

    if (dialogs.infoOpen) {
        if (selected == MetricKind.SLEEP_MINUTES) {
            SleepInfoSheet(
                spec = selectedSpec,
                onDismiss = { actions.onSetInfoOpen(false) },
            )
        } else {
            MeasurementInfoSheet(
                kind = selected,
                spec = selectedSpec,
                strip = infoStrip,
                units = units,
                onDismiss = { actions.onSetInfoOpen(false) },
            )
        }
    }

    if (dialogs.zoneOpen) {
        infoStrip?.let { strip ->
                ZoneAnalysisSheet(
                    kind = selected,
                    spec = selectedSpec,
                strip = strip,
                units = units,
                weekDelta = state.zoneWeekDelta,
                sleepStats = sleepAnalysis,
                onDismiss = { actions.onSetZoneOpen(false) },
            )
        }
    }

}
