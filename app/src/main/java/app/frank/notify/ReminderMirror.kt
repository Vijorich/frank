package app.frank.notify

import app.frank.di.runCatchingNotCancelling
import app.frank.nutrition.NutritionSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Keeps the reminder snapshots that notification receivers read ([ReminderSettings.diaryTimeZone],
 * [ReminderSettings.waterTrackingOn]) in step with the diary settings, from one place: every
 * writer of either field reaches the receivers through this binder, so a new writer cannot
 * bypass the snapshot by forgetting a collector.
 *
 * The collected flow is the change signal, not the value: [ReminderSettingsStore.rememberDiaryZone]
 * and [ReminderSettingsStore.rememberWaterTracking] re-read their own providers (the graph wires
 * them to the same settings source), so an emission that already fell behind an even newer write
 * is harmless — the next emission re-checks both fields.
 */
class ReminderMirror(
    private val store: ReminderSettingsStore,
    private val diarySettings: Flow<NutritionSettings>,
    private val onError: (Throwable, String) -> Unit = { t, msg -> Timber.w(t, msg) },
) {
    /** Starts the single mirroring collector. One job for both fields on purpose: two
     *  independent collectors is how the water and zone snapshots drifted apart when a
     *  writer forgot one of them. */
    fun start(scope: CoroutineScope): Job = scope.launch {
        diarySettings
            // Only the two snapshotted fields matter: goals, units and metrics change far
            // more often than the diary clock or the water toggle, and each change re-arms.
            .map { it.waterTrackingEnabled to it.timezone }
            .distinctUntilChanged()
            .collect {
                // Guarded separately. A re-arm that throws (the scheduler is the failure
                // point) must neither cancel this collector — which would silently stop
                // every later sync — nor skip the sibling field's write.
                runCatchingNotCancelling { store.rememberWaterTracking() }
                    .onFailure { onError(it, "water-tracking reminder re-arm failed") }
                runCatchingNotCancelling { store.rememberDiaryZone() }
                    .onFailure { onError(it, "diary-zone reminder sync failed") }
            }
    }
}
