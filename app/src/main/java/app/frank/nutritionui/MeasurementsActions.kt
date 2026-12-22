package app.frank.nutritionui

import androidx.compose.runtime.Immutable
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MetricKind
import app.frank.nutrition.WeightEntry

/** Every action the measurements renderer can raise, in one value: a new action changes
 *  one interface, and a test fakes one object instead of eighteen lambdas.
 *
 *  A plain [Immutable] class, not a data class: equals/hashCode over lambdas are
 *  meaningless, and the callbacks keep the names and signatures they carry on
 *  [MeasurementsContent]'s callers, so a reader can follow one action from the VM
 *  call to the tap that fires it. */
@Immutable
internal class MeasurementsActions(
    /** Leaves the screen. */
    val onBack: () -> Unit,
    /** Selects a metric (pager page, pill, deep link). */
    val onSelect: (MetricKind) -> Unit,
    /** Opens the weight editor on a new entry. */
    val onSetWeightAddOpen: (Boolean) -> Unit,
    /** Opens the weight editor on [WeightEntry] (null = close). */
    val onEditWeight: (WeightEntry?) -> Unit,
    val onDeleteWeight: (WeightEntry) -> Unit,
    /** Opens the body-metric editor for a new entry of the kind (null = close). */
    val onSetBodyAddKind: (MetricKind?) -> Unit,
    /** Opens the body-metric editor on [MeasurementEntry] (null = close). */
    val onEditBody: (MeasurementEntry?) -> Unit,
    val onDeleteBody: (MeasurementEntry) -> Unit,
    val onSetMetricsPickerOpen: (Boolean) -> Unit,
    /** Opens the metric info sheet. */
    val onSetInfoOpen: (Boolean) -> Unit,
    /** Opens the zone-analysis sheet. */
    val onSetZoneOpen: (Boolean) -> Unit,
    val onSaveWeight: (Double, String) -> Unit,
    val onSaveMeasurement: (MetricKind, Double, String) -> Unit,
    val onToggleMetric: (MetricKind, Boolean) -> Unit,
    /** Expands or collapses the history list under the panes. */
    val onToggleHistory: () -> Unit,
    val onDismissWeightDialog: () -> Unit,
    val onDismissBodyDialog: () -> Unit,
    /** Retries the failed write behind the banner. */
    val onRetryWrite: () -> Unit,
    /** Picks and ingests one or more photos for the open weight entry. */
    val onAddPhoto: () -> Unit,
    /** Removes a photo from the open weight entry's staged selection. */
    val onRemoveWeightPhoto: (String) -> Unit,
)
