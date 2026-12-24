package app.frank.nutritionui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.health.HealthProfile
import app.frank.nutrition.BodyIndexes
import app.frank.nutrition.DailyValue
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MeasurementStats
import app.frank.nutrition.MetricKind
import app.frank.nutrition.MetricSpec
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.TrendSmoothStrength
import app.frank.nutrition.TrendSmoothing
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.WeightStats
import app.frank.nutrition.ZoneAnalysis
import app.frank.nutrition.ZoneStrip
import app.frank.nutrition.dayKeyOrNull
import app.frank.nutrition.enabledMetricKinds
import app.frank.nutrition.estimateCanonical
import app.frank.nutrition.maxByLoggedAt
import app.frank.nutrition.shiftLocalDate
import app.frank.nutrition.todayFlow
import app.frank.nutrition.todayInTz
import app.frank.progressphotos.MAX_PHOTOS_PER_WEIGHT
import app.frank.progressphotos.ProgressPhotoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import timber.log.Timber
import java.time.LocalDate

/** One-shot events the shell renders outside the state. */
sealed interface MeasurementsEffect {
    /** Entry deleted; the snackbar's undo restores it. */
    @Immutable
    data class WeightDeleted(val entry: WeightEntry) : MeasurementsEffect

    @Immutable
    data class BodyDeleted(val entry: MeasurementEntry) : MeasurementsEffect

    /** A weight-logging streak milestone was just reached (days). */
    @Immutable
    data class Milestone(val days: Int) : MeasurementsEffect

    /** A picked photo could not be decoded/written — the ingest failed silently
     *  otherwise. */
    @Immutable
    data object PhotoAddFailed : MeasurementsEffect

    @Immutable
    data object PhotoDeleteFailed : MeasurementsEffect
}

/** Everything one body-metric pane renders, derived for its [MetricKind]. */
@Immutable
data class BodyMetricPane(
    val spec: MetricSpec,
    val entries: List<MeasurementEntry>,
    val points: List<DailyValue>,
    val latest: MeasurementEntry?,
    val change: Double?,
    val average: Double?,
    val stats: MeasurementStats.Summary,
    val zoneStrip: ZoneStrip?,
)

/** One open weight-log editor: [entry] is null while adding a new entry. */
data class WeightEditor(val entry: WeightEntry? = null)

/** One open body-metric editor: [entry] is null while adding a new entry for [kind]. */
data class BodyEditor(val kind: MetricKind, val entry: MeasurementEntry? = null)

data class MeasurementsDialogs(
    val weightEditor: WeightEditor? = null,
    val bodyEditor: BodyEditor? = null,
    val metricsPickerOpen: Boolean = false,
    val infoOpen: Boolean = false,
    val zoneOpen: Boolean = false,
)

/** One immutable render state for the measurements screen; every weight- and
 *  selected-metric-derived value is computed here so the content only renders. */
@Immutable
data class MeasurementsUiState(
    val selected: MetricKind,
    val enabledSet: Set<MetricKind>,
    val enabledKinds: List<MetricKind>,
    val zone: java.time.ZoneId,
    val today: String,
    val todayEpochDay: Long,
    val weightUnit: String?,
    val lengthUnit: String?,
    val weightPrecision: Double?,
    val heightPrecision: Double?,
    val dateFormat: String?,
    val trendStrength: TrendSmoothStrength,
    val weight: List<WeightEntry>,
    val measurements: List<MeasurementEntry>,
    val profile: HealthProfile,
    val goals: NutritionGoals,
    val target: Double?,
    val wTrendPoints: List<DailyValue>,
    val startDate: String,
    val wLatest: WeightEntry?,
    val wAvg7: Double?,
    val wChange: Double?,
    val wStats: WeightStats.Summary,
    val wRamp: Pair<DailyValue, DailyValue>?,
    val weightZoneStrip: ZoneStrip?,
    /** Everything each body-metric pane renders, derived per kind — the pager
     *  keeps the neighbor panes composed and a swipe shows them mid-gesture, so
     *  a pane's data cannot depend on which kind is selected. */
    val panes: Map<MetricKind, BodyMetricPane> = emptyMap(),
    /** Raw 7-day delta of the selected metric (unsmoothed, the same definition
     *  the Analytics zone sheet uses — the smoothing preference must not change
     *  what the zone analysis claims). */
    val zoneWeekDelta: Double? = null,
    /** Device-local progress photos, newest first. */
    val photos: List<ProgressPhotoStore.ProgressPhoto> = emptyList(),
    val photosLoaded: Boolean = false,
    /** Photo ids selected in the open weight editor (staged until Save). */
    val weightEditorPhotoIds: List<String> = emptyList(),
    /** Rows the history shows before its expander, and whether it is expanded. */
    val historyExpanded: Boolean = false,
    val dialogs: MeasurementsDialogs = MeasurementsDialogs(),
    val writeFailed: Boolean = false,
    /** The body editor's starting value per metric kind: the metric's latest
     *  reading, or a body-proportion estimate while it has none. Derived with the
     *  panes, so the renderer only looks the kind up. */
    val initialCanonical: Map<MetricKind, Double> = emptyMap(),
)

class MeasurementsViewModel(
    private val deps: MeasurementsScreenDeps,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val repo = deps.repo
    private val profileRepo = deps.profileRepo

    private val photos = MutableStateFlow<List<ProgressPhotoStore.ProgressPhoto>>(emptyList())
    private val photosLoaded = MutableStateFlow(false)

    // The open weight editor's photo selection. It is staged in this session and
    // written onto the weight entry only on Save; dismiss deletes newly added files.
    private val initialWeightDialogKey = savedState.get<String>(KEY_WEIGHT_DIALOG)
    private val restoredWeightPhotoIds =
        savedState.get<ArrayList<String>>(KEY_WEIGHT_PHOTOS)?.toList()
    private val restoredAddedPhotoIds =
        savedState.get<ArrayList<String>>(KEY_WEIGHT_ADDED_PHOTOS)?.toList().orEmpty()
    private fun attachedPhotoIds(key: String?): List<String> = when {
        key == null || key == WEIGHT_ADD -> emptyList()
        else -> repo.weight.value.firstOrNull { it.id == key }?.photoIds.orEmpty()
    }
    private var weightPhotoInitial: List<String> = attachedPhotoIds(initialWeightDialogKey)
    private val weightPhotoDraft = MutableStateFlow(
        if (initialWeightDialogKey != null && restoredWeightPhotoIds != null) {
            restoredWeightPhotoIds
        } else {
            weightPhotoInitial
        }
    )
    private val weightAddedPhotoIds = restoredAddedPhotoIds.toMutableSet()

    init {
        viewModelScope.launch { refreshPhotos() }
        enableDeepLinkedMetric()
    }

    /** A deep link (a route argument) may name a metric the picker has
     *  disabled; arriving with the intent to view it enables it — otherwise
     *  the tab silently falls back to Weight and the link is a no-op. Runs once
     *  at construction, so it is a navigation side effect, not a live guard. */
    private fun enableDeepLinkedMetric() {
        val kind = savedState.get<String>(KEY_SELECTED)
            ?.let { runCatching { MetricKind.valueOf(it) }.getOrNull() }
            ?: return
        if (kind != MetricKind.WEIGHT && kind !in repo.settings.value.enabledMetricKinds()) {
            repo.setMetricEnabled(kind, true)
        }
    }

    private suspend fun refreshPhotos() {
        photos.value = withContext(Dispatchers.IO) { deps.photoStore.list() }
        photosLoaded.value = true
    }

    private val selectedKind = MutableStateFlow(
        savedState.get<String>(KEY_SELECTED)
            ?.let { runCatching { MetricKind.valueOf(it) }.getOrNull() }
            ?: MetricKind.WEIGHT,
    )

    // Each editor is ONE saved key, so a mutator writes the session once: absent =
    // closed, the add marker = adding a new entry, an entry id = editing it. The ids
    // are resolved against the same store snapshot the screen renders.
    private val weightDialogKey = savedState.getStateFlow<String?>(KEY_WEIGHT_DIALOG, null)
    private val bodyDialogKey = savedState.getStateFlow<String?>(KEY_BODY_DIALOG, null)

    private val metricsPickerOpen = MutableStateFlow(false)
    private val infoOpen = MutableStateFlow(false)
    private val zoneOpen = MutableStateFlow(false)

    /** The saved editor sessions; the ids still have to be resolved to entries. */
    private data class DialogKeys(
        val weightKey: String?,
        val bodyKey: String?,
        val pickerOpen: Boolean,
        val infoSheetOpen: Boolean,
        val zoneSheetOpen: Boolean,
    )

    private val dialogKeys: Flow<DialogKeys> = combine(
        weightDialogKey,
        bodyDialogKey,
        metricsPickerOpen,
        infoOpen,
        zoneOpen,
    ) { weight, body, picker, info, zone ->
        DialogKeys(weight, body, picker, info, zone)
    }

    /** Synchronous snapshot of [dialogKeys]; it reads no store. */
    private fun currentDialogKeys(): DialogKeys = DialogKeys(
        weightKey = weightDialogKey.value,
        bodyKey = bodyDialogKey.value,
        pickerOpen = metricsPickerOpen.value,
        infoSheetOpen = infoOpen.value,
        zoneSheetOpen = zoneOpen.value,
    )

    private fun DialogKeys.toDialogs(
        weight: List<WeightEntry>,
        measurements: List<MeasurementEntry>,
    ): MeasurementsDialogs = MeasurementsDialogs(
        weightEditor = resolveWeightEditor(weightKey, weight),
        bodyEditor = resolveBodyEditor(bodyKey, measurements),
        metricsPickerOpen = pickerOpen,
        infoOpen = infoSheetOpen,
        zoneOpen = zoneSheetOpen,
    )

    private fun resolveWeightEditor(key: String?, weight: List<WeightEntry>): WeightEditor? =
        when {
            key == null -> null
            key == WEIGHT_ADD -> WeightEditor()
            else -> weight.firstOrNull { it.id == key }?.let(::WeightEditor)
        }

    private fun resolveBodyEditor(
        key: String?,
        measurements: List<MeasurementEntry>,
    ): BodyEditor? {
        if (key == null) return null
        if (key.startsWith(BODY_ADD_PREFIX)) {
            val kind = runCatching { MetricKind.valueOf(key.removePrefix(BODY_ADD_PREFIX)) }
                .getOrNull()
            return kind?.let(::BodyEditor)
        }
        return measurements.firstOrNull { it.id == key }?.let { BodyEditor(it.metric, it) }
    }

    private val historyExpanded = MutableStateFlow(false)

    private val today: StateFlow<String> = repo.todayFlow(viewModelScope)

    /** Data pipeline: pure aggregation over the store flows. Runs OFF the main thread
     *  ([flowOn]) and fully decoupled from [dialogKeys] — opening/closing a dialog must
     *  not re-run the trend smoothing and stats over the full history. */
    private val data: StateFlow<MeasurementsUiState> = combine(
        combine(repo.weight, repo.measurements, repo.goals, repo.settings, ::Raw),
        profileRepo.profile,
        combine(today, selectedKind) { t, k -> t to k },
    ) { raw, profile, (today, selectedKind) ->
        computeData(raw, profile, today, selectedKind)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), computeInitial())

    /** The initial value is COMPUTED, not a placeholder: the first frame (and every
     *  Robolectric screen test's waitForIdle) must show real derived data, while
     *  RE-computations run off the main thread via [data]'s flowOn. */
    private fun computeInitial(): MeasurementsUiState = computeData(
        Raw(repo.weight.value, repo.measurements.value, repo.goals.value, repo.settings.value),
        profileRepo.profile.value,
        todayInTz(repo.zone()),
        selectedKind.value,
    )

    private fun computeData(
        raw: Raw,
        profile: HealthProfile,
        today: String,
        selectedKind: MetricKind,
    ): MeasurementsUiState {
        val zone = repo.zone()
        val todayEpochDay = LocalDate.parse(today).toEpochDay()
        val strength = TrendSmoothStrength.fromSetting(raw.settings.trendSmoothing)
        val target = raw.goals.targetWeightG?.takeIf { it > 0 }
        val enabledSet = raw.settings.enabledMetricKinds()
        val enabledKinds = MeasurementCatalog.all.map { it.kind }.filter { it in enabledSet }
        val selected = if (selectedKind in enabledKinds) selectedKind else MetricKind.WEIGHT

        val wTrendPoints = TrendSmoothing.weightDailyAverages(raw.weight, zone)
        val startDate = wTrendPoints.minOfOrNull { it.day }
            ?.let { LocalDate.ofEpochDay(it).toString() }
            ?: today
        val wDaily = dailyWeightAverages(raw.weight, startDate, today, zone)
        val wLatest = raw.weight.maxByLoggedAt { it.loggedAtIso }
        // An average over one logged day is just that day's weight, not a 7-day
        // average: the summary already shows it as the hero figure.
        val wAvg7 = dailyWeightAverages(raw.weight, shiftLocalDate(today, -6L), today, zone)
            .takeIf { it.size >= 2 }
            ?.let { days -> days.sumOf { it.second } / days.size }
        val wChange = if (wDaily.size >= 2) wDaily.last().second - wDaily.first().second else null
        val wStats = WeightStats.summary(
            points = wTrendPoints,
            strength = strength,
            todayEpochDay = todayEpochDay,
            latest = wLatest,
            targetGrams = target,
            heightCm = profile.heightCm?.toDouble(),
            zone = zone,
        )
        val wRamp = run {
            val targetDay = raw.goals.targetDateIso?.let {
                runCatching {
                    LocalDate.parse(it).toEpochDay()
                }.getOrNull()
            }
            val setDay = raw.goals.targetSetDateIso?.let {
                runCatching {
                    LocalDate.parse(it).toEpochDay()
                }.getOrNull()
            }
            if (target != null && targetDay != null && setDay != null && wTrendPoints.isNotEmpty()) {
                val startValue =
                    TrendSmoothing.pointAt(wTrendPoints, strength, setDay.toDouble())?.value
                        ?: wTrendPoints.first().value
                DailyValue(setDay, startValue) to DailyValue(targetDay, target)
            } else {
                null
            }
        }
        val weightZoneStrip = BodyIndexes.weightStrip(
            heightCm = profile.heightCm?.toDouble(),
            latestGrams = wLatest?.weightG,
            recentGrams = wTrendPoints.takeLast(ZONE_STRIP_POINTS).map { it.value },
        )

        // One derived pane per enabled body metric; the waist reading feeds the
        // hip strip's waist-to-hip axis wherever that pane needs it.
        val waistLatest = if (MetricKind.WAIST in enabledSet) {
            raw.measurements.filter { it.metric == MetricKind.WAIST }
                .maxByLoggedAt { it.loggedAtIso }?.value
        } else {
            null
        }
        val panes = enabledKinds
            .filter { it != MetricKind.WEIGHT }
            .associate { kind ->
                val spec = MeasurementCatalog.spec(kind)
                val entries = raw.measurements.filter { it.metric == kind }
                val allDaily = dailyMeasurementAverages(entries, "0001-01-01", "9999-12-31", zone)
                val points =
                    allDaily.map { DailyValue(LocalDate.parse(it.first).toEpochDay(), it.second) }
                val latest = entries.maxByLoggedAt { it.loggedAtIso }
                kind to BodyMetricPane(
                    spec = spec,
                    entries = entries,
                    points = points,
                    latest = latest,
                    change = if (allDaily.size >= 2) {
                        allDaily.last().second - allDaily.first().second
                    } else {
                        null
                    },
                    average = allDaily.takeIf { it.isNotEmpty() }
                        ?.let { days -> days.sumOf { it.second } / days.size },
                    stats = MeasurementStats.summary(
                        points = points,
                        strength = strength,
                        todayEpochDay = todayEpochDay,
                        latest = latest,
                        zone = zone,
                    ),
                    zoneStrip = zoneStripFor(
                        kind = kind,
                        spec = spec,
                        heightCm = profile.heightCm?.toDouble(),
                        sex = profile.sex,
                        latestValue = latest?.value,
                        recentValues = points.takeLast(ZONE_STRIP_POINTS).map { it.value },
                        waistValue = waistLatest,
                    ),
                )
            }
        val selectedPoints = if (selected == MetricKind.WEIGHT) wTrendPoints else {
            panes[selected]?.points.orEmpty()
        }
        val zoneWeekDelta = ZoneAnalysis.weekDelta(
            selectedPoints.map { LocalDate.ofEpochDay(it.day).toString() to it.value }
        )

        // The body editor's starting point, derived beside the panes instead of
        // read from the repo per dialog open: the enabled metrics plus any kind
        // that still holds history (weight has its own editor, so it is skipped).
        val latestCanonical = raw.measurements
            .groupBy { it.metric }
            .mapNotNull { (kind, entries) ->
                entries.maxByLoggedAt { it.loggedAtIso }?.let { kind to it.value }
            }
            .toMap()
        val initialCanonical: Map<MetricKind, Double> = (panes.keys + latestCanonical.keys)
            .filter { it != MetricKind.WEIGHT }
            .mapNotNull { kind ->
                (latestCanonical[kind] ?: estimateCanonical(kind, profile.heightCm))
                    ?.let { kind to it }
            }
            .toMap()

        return MeasurementsUiState(
            selected = selected,
            enabledSet = enabledSet,
            enabledKinds = enabledKinds,
            zone = zone,
            today = today,
            todayEpochDay = todayEpochDay,
            weightUnit = raw.settings.weightUnit,
            lengthUnit = raw.settings.lengthUnit,
            weightPrecision = raw.settings.weightPrecision,
            heightPrecision = raw.settings.heightPrecision,
            dateFormat = raw.settings.dateFormat,
            trendStrength = strength,
            weight = raw.weight,
            measurements = raw.measurements,
            profile = profile,
            goals = raw.goals,
            target = target,
            wTrendPoints = wTrendPoints,
            startDate = startDate,
            wLatest = wLatest,
            wAvg7 = wAvg7,
            wChange = wChange,
            wStats = wStats,
            wRamp = wRamp,
            weightZoneStrip = weightZoneStrip,
            panes = panes,
            zoneWeekDelta = zoneWeekDelta,
            dialogs = MeasurementsDialogs(),
            initialCanonical = initialCanonical,
        )
    }

    /** Cheap merge of the (already computed) data snapshot with dialog-only state. The
     *  editor ids resolve against that same snapshot, so an open editor can never show
     *  an entry the list does not have. */
    private data class PhotoUiState(
        val photos: List<ProgressPhotoStore.ProgressPhoto>,
        val loaded: Boolean,
        val weightEditorPhotoIds: List<String>,
    )

    private val photoState = combine(photos, photosLoaded, weightPhotoDraft) {
            list, loaded, draftIds ->
        PhotoUiState(list, loaded, draftIds)
    }

    private val screenState = combine(data, dialogKeys, historyExpanded, photoState) {
            d, keys, expanded, photoUi ->
        d.copy(
            dialogs = keys.toDialogs(d.weight, d.measurements),
            historyExpanded = expanded,
            photos = photoUi.photos,
            photosLoaded = photoUi.loaded,
            weightEditorPhotoIds = photoUi.weightEditorPhotoIds,
        )
    }

    val state: StateFlow<MeasurementsUiState> =
        combine(screenState, repo.lastWriteFailed) { current, writeFailed ->
            current.copy(writeFailed = writeFailed)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            run {
                val initial = computeInitial()
                initial.copy(
                    dialogs = currentDialogKeys().toDialogs(initial.weight, initial.measurements),
                    writeFailed = repo.lastWriteFailed.value,
                    weightEditorPhotoIds = weightPhotoDraft.value,
                )
            },
        )

    fun retryWrite() {
        viewModelScope.launch { repo.retryWrite() }
    }

    private val _effects = Channel<MeasurementsEffect>(Channel.BUFFERED)

    /** One-shot events; collect with Turbine in tests, `rememberEffectSnackbarHost` in the shell. */
    val effects: Flow<MeasurementsEffect> = _effects.receiveAsFlow()

    fun select(kind: MetricKind) {
        selectedKind.value = kind
        // A new metric starts collapsed: the expander belongs to the list it grew.
        historyExpanded.value = false
        // Persist the selection: it is the screen's one piece of state that must
        // survive process death (KEY_SELECTED seeds it back at construction).
        savedState[KEY_SELECTED] = kind.name
    }

    fun toggleHistoryExpanded() {
        historyExpanded.value = !historyExpanded.value
    }

    fun setWeightAddOpen(open: Boolean) {
        // Closing consumes the session: a dismissed dialog must not resurrect after
        // process death. Keeping it open still survives.
        if (!open) {
            dismissWeightDialog()
            return
        }
        savedState[KEY_WEIGHT_DIALOG] = WEIGHT_ADD
        startWeightPhotoSession(emptyList())
    }

    fun editWeight(entry: WeightEntry?) {
        if (entry == null) {
            dismissWeightDialog()
            return
        }
        savedState[KEY_WEIGHT_DIALOG] = entry.id
        startWeightPhotoSession(entry.photoIds)
    }

    fun setBodyAddKind(kind: MetricKind?) {
        savedState[KEY_BODY_DIALOG] = kind?.let { BODY_ADD_PREFIX + it.name }
    }

    fun editBody(entry: MeasurementEntry?) {
        savedState[KEY_BODY_DIALOG] = entry?.id
    }

    fun setMetricsPickerOpen(open: Boolean) {
        metricsPickerOpen.value = open
    }

    fun setInfoOpen(open: Boolean) {
        infoOpen.value = open
    }

    fun setZoneOpen(open: Boolean) {
        zoneOpen.value = open
    }

    fun dismissWeightDialog() {
        val abandoned = weightAddedPhotoIds.toList()
        clearWeightEditorSession()
        deleteWeightPhotos(abandoned)
    }

    private fun startWeightPhotoSession(initial: List<String>) {
        weightPhotoInitial = initial
        weightAddedPhotoIds.clear()
        savedState[KEY_WEIGHT_ADDED_PHOTOS] = ArrayList<String>()
        updateWeightPhotoDraft(initial)
    }

    private fun updateWeightPhotoDraft(ids: List<String>) {
        val distinct = ids.distinct()
        weightPhotoDraft.value = distinct
        savedState[KEY_WEIGHT_PHOTOS] = ArrayList(distinct)
    }

    private fun clearWeightEditorSession() {
        savedState[KEY_WEIGHT_DIALOG] = null
        savedState.remove<ArrayList<String>>(KEY_WEIGHT_PHOTOS)
        savedState.remove<ArrayList<String>>(KEY_WEIGHT_ADDED_PHOTOS)
        weightPhotoDraft.value = emptyList()
        weightPhotoInitial = emptyList()
        weightAddedPhotoIds.clear()
    }

    /** Deletes files whose ids left the entry; a failed delete surfaces as an
     *  effect instead of leaving the failure silent. */
    private fun deleteWeightPhotos(ids: Collection<String>) {
        val targets = ids.distinct()
        if (targets.isEmpty()) return
        viewModelScope.launch {
            val failed = withContext(Dispatchers.IO) {
                targets.count { !deps.photoStore.delete(it) }
            }
            refreshPhotos()
            if (failed > 0) _effects.send(MeasurementsEffect.PhotoDeleteFailed)
        }
    }

    fun dismissBodyDialog() {
        savedState[KEY_BODY_DIALOG] = null
    }

    /** Adds or updates the weight entry currently held in the dialog state and
     *  emits a streak-milestone effect when a new milestone was crossed. */
    fun saveWeight(grams: Double, loggedAtIso: String) {
        // Read the session key directly: a save must not race the derived state's
        // emission. An add session holds the marker, not an id.
        val editingId = savedState.get<String>(KEY_WEIGHT_DIALOG)?.takeIf { it != WEIGHT_ADD }
        val finalPhotos = weightPhotoDraft.value
        val removedPhotos = (weightPhotoInitial + weightAddedPhotoIds)
            .filterNot { it in finalPhotos }
        if (editingId != null) {
            repo.updateWeight(editingId, grams, loggedAtIso, finalPhotos)
        } else {
            val zone = repo.zone()
            fun streakOf(entries: List<WeightEntry>, refDay: Long): Int =
                WeightStats.currentStreakDays(
                    entries.mapNotNull { e ->
                        dayKeyOrNull(e.loggedAtIso, zone)?.let { d ->
                            LocalDate.parse(d).toEpochDay()
                        }
                    },
                    refDay,
                )

            val refDay =
                dayKeyOrNull(loggedAtIso, zone)?.let { d -> LocalDate.parse(d).toEpochDay() }
                    ?: LocalDate.parse(state.value.today).toEpochDay()
            val before = streakOf(repo.weight.value, refDay)
            repo.logWeight(grams, loggedAtIso, photoIds = finalPhotos)
            val after = streakOf(repo.weight.value, refDay)
            WeightStats.milestoneReached(before, after)?.let { milestone ->
                _effects.trySend(MeasurementsEffect.Milestone(milestone))
            }
        }
        clearWeightEditorSession()
        deleteWeightPhotos(removedPhotos)
    }

    fun saveMeasurement(kind: MetricKind, canonical: Double, loggedAtIso: String) {
        // Same synchronous read as saveWeight: an add session holds the marker, not an id.
        val editingId = savedState.get<String>(KEY_BODY_DIALOG)
            ?.takeIf { !it.startsWith(BODY_ADD_PREFIX) }
        if (editingId != null) repo.updateMeasurement(editingId, canonical, loggedAtIso)
        else repo.logMeasurement(kind, canonical, loggedAtIso)
        dismissBodyDialog()
    }

    fun toggleMetric(kind: MetricKind, on: Boolean) {
        repo.setMetricEnabled(kind, on)
        if (!on && selectedKind.value == kind) selectedKind.value = MetricKind.WEIGHT
    }

    fun deleteWeight(entry: WeightEntry) {
        repo.deleteWeight(entry.id)
        _effects.trySend(MeasurementsEffect.WeightDeleted(entry))
    }

    fun undoDeleteWeight(entry: WeightEntry) {
        repo.restoreWeight(entry)
    }

    fun deleteBody(entry: MeasurementEntry) {
        repo.deleteMeasurement(entry.id)
        _effects.trySend(MeasurementsEffect.BodyDeleted(entry))
    }

    fun undoDeleteBody(entry: MeasurementEntry) {
        repo.restoreMeasurement(entry)
    }

    /** Adds picked photos to the open weight editor. Each producer runs on the IO
     *  dispatcher and returns EXIF-normalized, downscaled JPEG bytes (the shell
     *  builds it from `ImageEncoder`, keeping the Context-dependent encoder out of
     *  the VM); the store write itself is atomic. A failed ingest surfaces as an
     *  effect instead of vanishing into the log. */
    fun addWeightPhotos(produceJpegs: List<() -> ByteArray?>) {
        if (produceJpegs.isEmpty()) return
        val sessionKey = savedState.get<String>(KEY_WEIGHT_DIALOG) ?: return
        viewModelScope.launch {
            val slots = (MAX_PHOTOS_PER_WEIGHT - weightPhotoDraft.value.size).coerceAtLeast(0)
            if (slots == 0) {
                _effects.send(MeasurementsEffect.PhotoAddFailed)
                return@launch
            }
            val batch = produceJpegs.take(slots)
            var failed = produceJpegs.size > batch.size
            val added = withContext(Dispatchers.IO) {
                batch.mapNotNull { produceJpeg ->
                    try {
                        val jpeg = produceJpeg()
                        val photo = jpeg?.let { deps.photoStore.add(it) }
                        if (photo == null) failed = true
                        photo
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Timber.w(t, "Weight photo ingest failed")
                        failed = true
                        null
                    }
                }
            }
            suspend fun discardAddedIfSessionChanged(): Boolean {
                if (savedState.get<String>(KEY_WEIGHT_DIALOG) == sessionKey) return false
                // The editor closed or switched while the picker/encode was in flight:
                // do not leave freshly written files behind or attach them to the new
                // entry's session.
                if (added.isNotEmpty()) {
                    withContext(Dispatchers.IO) { added.forEach { deps.photoStore.delete(it.id) } }
                    refreshPhotos()
                }
                return true
            }
            if (discardAddedIfSessionChanged()) return@launch
            if (added.isEmpty()) {
                _effects.send(MeasurementsEffect.PhotoAddFailed)
                return@launch
            }
            val refreshed = withContext(Dispatchers.IO) { deps.photoStore.list() }
            if (discardAddedIfSessionChanged()) return@launch
            photos.value = refreshed
            weightAddedPhotoIds += added.map { it.id }
            savedState[KEY_WEIGHT_ADDED_PHOTOS] = ArrayList(weightAddedPhotoIds)
            updateWeightPhotoDraft(weightPhotoDraft.value + added.map { it.id })
            if (failed) _effects.send(MeasurementsEffect.PhotoAddFailed)
        }
    }

    fun removeWeightPhoto(id: String) {
        updateWeightPhotoDraft(weightPhotoDraft.value.filterNot { it == id })
    }

    private data class Raw(
        val weight: List<WeightEntry>,
        val measurements: List<MeasurementEntry>,
        val goals: NutritionGoals,
        val settings: NutritionSettings,
    )

    companion object {
        const val KEY_SELECTED = "measurements.selected"

        /** The weight editor's session: absent = closed, [WEIGHT_ADD] = a new entry,
         *  else the id of the entry being edited. */
        const val KEY_WEIGHT_DIALOG = "measurements.weightDialog"
        const val WEIGHT_ADD = "add"

        /** Photo ids staged in the open weight editor, saved with the dialog session. */
        const val KEY_WEIGHT_PHOTOS = "measurements.weightDialogPhotos"

        /** Ids added during this dialog session (deleted on dismiss/cancel). */
        const val KEY_WEIGHT_ADDED_PHOTOS = "measurements.weightDialogAddedPhotos"

        /** The body-metric editor's session: absent = closed, `add:<KIND>` = a new
         *  entry of that metric, else the id of the entry being edited. */
        const val KEY_BODY_DIALOG = "measurements.bodyDialog"
        private const val BODY_ADD_PREFIX = "add:"
    }
}
