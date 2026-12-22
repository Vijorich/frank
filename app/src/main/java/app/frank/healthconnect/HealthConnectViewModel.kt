package app.frank.healthconnect

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.health.allowsCycleTracking
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.todayFlow
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

/** One-shot results; the shell renders the localized snackbar text. */
sealed interface HealthConnectEffect {
    data class SyncDone(val imported: Int, val updated: Int, val removed: Int, val exported: Int) :
        HealthConnectEffect

    data object SyncUpToDate : HealthConnectEffect
    data class SyncFailed(val permissionRevoked: Boolean) : HealthConnectEffect
    data object ExportDenied : HealthConnectEffect
    data object CycleDenied : HealthConnectEffect
    data object DataRemoved : HealthConnectEffect
}

@Immutable
data class HealthConnectScreenState(
    val availability: HealthConnectUiState = HealthConnectUiState.Loading,
    val syncing: Boolean = false,
    val autoSync: Boolean = false,
    val exportEnabled: Boolean = false,
    val cycleEnabled: Boolean = false,
    /** False for a male profile: the cycle context is a women's feature. */
    val cycleVisible: Boolean = true,
    val writeFailed: Boolean = false,
)

/** Read-model inputs for the parameter rows, combined off the screen shell. */
@Immutable
data class HealthConnectDisplayState(
    val measurements: ImmutableList<MeasurementEntry> = emptyList<MeasurementEntry>().toImmutableList(),
    val weight: ImmutableList<WeightEntry> = emptyList<WeightEntry>().toImmutableList(),
    val today: String = "",
    val settings: NutritionSettings = NutritionSettings(),
)

/**
 * Orchestrates the Health Connect screen: availability probing, sync lifecycle,
 * the auto-sync preference and the export opt-in. The sync runs in
 * [viewModelScope], so leaving the composition (config change, navigation within
 * the entry) no longer cuts a partially-applied import short; it only dies with
 * the VM itself.
 *
 * Permission sheets are Activity-result contracts, so they stay in the screen:
 * the shell launches them and reports back through [onPermissionsResult] — there
 * is deliberately no launcher reference held beyond the composition.
 */
class HealthConnectViewModel(
    private val deps: HealthConnectScreenDeps,
) : ViewModel() {

    private val controller = deps.controller

    /** Set when the user asked for a permission whose sheet the shell must
     *  launch (the export, the cycle context) and cleared by the result: an
     *  activity-result callback carries no request identity of its own, so only
     *  the sheet that was actually shown for this request may consume it. One
     *  slot — the requests are separate toggles/actions, and a second request
     *  replaces an unanswered one. */
    private var pendingSheet: PermissionSheet? = null

    /** A sync was requested while one was already running (e.g. the cycle toggle
     *  flipping mid-sync) and runs right after the current pass finishes. */
    private var pendingResync = false

    private val _state = MutableStateFlow(
        HealthConnectScreenState(
            autoSync = controller.prefs.autoSync,
            exportEnabled = controller.prefs.exportEnabled,
            cycleEnabled = controller.cycle.enabled,
            // Defensive like AppGraph's CycleContext gate: the readiness-gated
            // profile flow's .value can throw before the store's first load.
            cycleVisible = deps.profileRepo?.let {
                runCatching { it.profile.value.sex.allowsCycleTracking() }.getOrDefault(true)
            } ?: true,
            writeFailed = controller.prefs.lastWriteFailed.value,
        ),
    )
    val state: StateFlow<HealthConnectScreenState> = _state

    init {
        viewModelScope.launch {
            controller.prefs.lastWriteFailed.collect { failed ->
                _state.update { it.copy(writeFailed = failed) }
            }
        }
        deps.profileRepo?.let { profileRepo ->
            viewModelScope.launch {
                profileRepo.profile.collect { profile ->
                    val visible = profile.sex.allowsCycleTracking()
                    if (!visible && controller.cycle.enabled) {
                        controller.cycle.enabled = false
                    }
                    _state.update {
                        it.copy(cycleVisible = visible, cycleEnabled = controller.cycle.enabled)
                    }
                }
            }
        }
    }

    fun retryPersist() = controller.prefs.retryPersist()

    private val today = deps.repo.todayFlow(viewModelScope)

    /** The screen used to collect four repository flows itself; keeping the read
     *  model here gives the shell one state and keeps store access out of composition. */
    val display: StateFlow<HealthConnectDisplayState> = combine(
        deps.repo.measurements,
        deps.repo.weight,
        deps.repo.settings,
        today,
    ) { measurements, weight, settings, today ->
        HealthConnectDisplayState(
            measurements = measurements.toImmutableList(),
            weight = weight.toImmutableList(),
            today = today,
            settings = settings,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        HealthConnectDisplayState(
            measurements = deps.repo.measurements.value.toImmutableList(),
            weight = deps.repo.weight.value.toImmutableList(),
            today = today.value,
            settings = deps.repo.settings.value,
        ),
    )

    private val _effects = Channel<HealthConnectEffect>(Channel.BUFFERED)

    /** One-shot events; collect with Turbine in tests, `rememberEffectSnackbarHost` in the shell. */
    val effects: Flow<HealthConnectEffect> = _effects.receiveAsFlow()

    /** Probes availability + permissions; called on attach and after every sync/permission result. */
    fun refreshAvailability() {
        viewModelScope.launch {
            val next = runCatching { computeAvailability() }.getOrNull() ?: return@launch
            _state.update { it.copy(availability = next) }
        }
    }

    fun syncNow() {
        if (_state.value.syncing) {
            pendingResync = true
            return
        }
        runPass(
            onDone = {
                if (pendingResync) {
                    pendingResync = false
                    syncNow()
                }
            },
        ) {
            runCatching { controller.syncNow() }.fold(
                onSuccess = { r ->
                    when {
                        // An incomplete pass (a read or the change consumption
                        // failed somewhere) must never read as "up to date" —
                        // it replays on the next sync.
                        !r.complete -> HealthConnectEffect.SyncFailed(permissionRevoked = false)
                        r.changed -> HealthConnectEffect.SyncDone(
                            r.imported,
                            r.updated,
                            r.removed,
                            r.exported
                        )

                        else -> HealthConnectEffect.SyncUpToDate
                    }
                },
                onFailure = { HealthConnectEffect.SyncFailed(permissionRevoked = it is SecurityException) },
            )
        }
    }

    /** Shared body of a user-visible pass: the busy state, the availability
     *  re-probe, the one-shot effect, then [onDone]. */
    private fun runPass(
        onDone: () -> Unit = {},
        pass: suspend () -> HealthConnectEffect,
    ) {
        _state.update { it.copy(syncing = true) }
        viewModelScope.launch {
            val effect = pass()
            // A revoked menstruation permission opts the cycle context out
            // inside the sync — the toggle must not stay stuck on.
            _state.update { it.copy(syncing = false, cycleEnabled = controller.cycle.enabled) }
            runCatching { computeAvailability() }
                .getOrNull()
                ?.let { fresh -> _state.update { it.copy(availability = fresh) } }
            _effects.send(effect)
            onDone()
        }
    }

    /** Which permission sheet the shell last launched — the activity-result
     *  callback carries no request identity of its own, so the shell reports
     *  it back and a pending export/cycle request can only be consumed by the
     *  sheet that was actually shown for it. */
    enum class PermissionSheet { READ, EXPORT, CYCLE }

    /** The permission sheet returned [granted]. Only the sheet the VM is waiting
     *  on is consumed: a pending export enables when the write permissions
     *  landed, a pending cycle context when the menstruation read landed. A
     *  foreign sheet result leaves the pending request alone, then the
     *  connection re-probes and syncs right away. */
    fun onPermissionsResult(granted: Set<String>, sheet: PermissionSheet) {
        viewModelScope.launch {
            if (pendingSheet == sheet) {
                pendingSheet = null
                when (sheet) {
                    PermissionSheet.EXPORT ->
                        if (HealthConnectTypes.write.all { it in granted }) {
                            controller.prefs.exportEnabled = true
                            _state.update { it.copy(exportEnabled = true) }
                        } else {
                            _effects.send(HealthConnectEffect.ExportDenied)
                        }

                    PermissionSheet.CYCLE ->
                        if (HealthConnectTypes.MENSTRUATION_READ in granted &&
                            _state.value.cycleVisible
                        ) {
                            controller.cycle.enabled = true
                            _state.update { it.copy(cycleEnabled = true) }
                        } else if (_state.value.cycleVisible) {
                            _effects.send(HealthConnectEffect.CycleDenied)
                        }

                    PermissionSheet.READ -> Unit
                }
            }
            val fresh = runCatching { computeAvailability() }.getOrNull()
            if (fresh != null) _state.update { it.copy(availability = fresh) }
            if (_state.value.availability is HealthConnectUiState.Ready) syncNow()
        }
    }

    fun setAutoSync(on: Boolean) {
        controller.prefs.autoSync = on
        _state.update { it.copy(autoSync = on) }
    }

    /** The cycle context is strictly opt-in and off by default, and so is its
     *  permission: enabling asks the shell for the menstruation read sheet and
     *  [onPermissionsResult] flips the toggle only when it was granted (with a
     *  denial snackbar otherwise). Turning it off wipes the stored period dates
     *  via the port and is local-only. */
    fun setCycleEnabled(on: Boolean) {
        if (!_state.value.cycleVisible) {
            controller.cycle.enabled = false
            _state.update { it.copy(cycleEnabled = false) }
            return
        }
        if (on) {
            pendingSheet = PermissionSheet.CYCLE
        } else {
            controller.cycle.enabled = false
            _state.update { it.copy(cycleEnabled = false) }
        }
    }

    /** Turning the export on requires the write permissions: the shell launches
     *  the sheet (after calling this), the result lands in [onPermissionsResult].
     *  Turning it off is local-only. */
    fun setExportEnabled(on: Boolean) {
        if (on) {
            pendingSheet = PermissionSheet.EXPORT
        } else {
            controller.prefs.exportEnabled = false
            _state.update { it.copy(exportEnabled = false) }
        }
    }

    /** Deletes every entry the import created (idempotency keys prefixed "hc:"):
     *  measurements, weights and the per-day external-water entries; manually
     *  logged entries are untouched. One store operation across both tables, so
     *  the removal cannot die half-way and still report success. Auto-sync turns
     *  off with them — otherwise the next foreground pass would re-import
     *  everything just deleted; the user re-enables it deliberately. */
    fun removeImportedData() {
        viewModelScope.launch {
            // Removal and the sync-state reset run together under the sync
            // mutex: an in-flight pass cannot overwrite the cleared tokens or
            // re-insert rows after the delete, and the next sync bootstraps a
            // full authoritative window pass instead of an empty change stream.
            controller.removeImportedEntries {
                deps.repo.removeEntriesWhere(::isHealthConnectEntry)
            }
            _state.update { it.copy(autoSync = false) }
            Timber.d("Health Connect imported data removed; auto-sync off, sync state reset")
            _effects.send(HealthConnectEffect.DataRemoved)
        }
    }

    private suspend fun computeAvailability(): HealthConnectUiState =
        when (controller.availability()) {
            HealthConnectAvailability.UNAVAILABLE -> HealthConnectUiState.Unavailable
            HealthConnectAvailability.UPDATE_REQUIRED -> HealthConnectUiState.NeedsUpdate
            HealthConnectAvailability.AVAILABLE -> {
                // An unknown permission set reads as NoPermission, matching the
                // pre-existing behaviour of a failed check returning empty.
                val granted = controller.grantedPermissions().orEmpty()
                if (HealthConnectTypes.read.none { it in granted }) {
                    HealthConnectUiState.NoPermission
                } else {
                    // Partial grants are a working state: everything permitted syncs.
                    HealthConnectUiState.Ready(
                        missingRead = HealthConnectTypes.read.any { it !in granted },
                        missingWrite = !HealthConnectTypes.write.all { it in granted },
                        missingKinds = (HealthConnectTypes.day + HealthConnectTypes.samples)
                            .filterValues { it !in granted }
                            .keys,
                    )
                }
            }
        }
}
