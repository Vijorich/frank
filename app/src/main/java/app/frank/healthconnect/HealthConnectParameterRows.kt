package app.frank.healthconnect

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import app.frank.R
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MeasurementFormat
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.UnitLabels
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.dayKeyOrNull
import app.frank.nutrition.formatWeight
import app.frank.nutrition.maxByLoggedAt
import java.time.ZoneId
import java.util.Locale

/** One titled group of parameter rows on the Health Connect screen. */
internal data class HealthConnectParameterSection(
    @StringRes val titleRes: Int,
    val testTag: String,
    val kinds: List<MetricKind>,
)

/** The parameter groups in display order. Weight is always tracked and leads
 *  the body group, so the always-on value tops its section. */
internal val healthConnectSections: List<HealthConnectParameterSection> = listOf(
    HealthConnectParameterSection(
        titleRes = R.string.hc_section_activity,
        testTag = "hc-section-activity",
        kinds = listOf(
            MetricKind.STEPS,
            MetricKind.DISTANCE,
            MetricKind.FLOORS_CLIMBED,
            MetricKind.SLEEP_MINUTES,
            MetricKind.ACTIVE_MINUTES,
            MetricKind.ACTIVE_CALORIES,
            MetricKind.STRENGTH_MINUTES,
            MetricKind.TOTAL_CALORIES,
            MetricKind.BASAL_METABOLIC_RATE,
        ),
    ),
    HealthConnectParameterSection(
        titleRes = R.string.hc_section_vitals,
        testTag = "hc-section-vitals",
        kinds = listOf(
            MetricKind.RESTING_HR,
            MetricKind.HEART_RATE_AVG,
            MetricKind.HEART_RATE_MAX,
            MetricKind.HEART_RATE_MIN,
            MetricKind.SYSTOLIC_BP,
            MetricKind.DIASTOLIC_BP,
            MetricKind.OXYGEN_SATURATION,
            MetricKind.RESPIRATORY_RATE,
            MetricKind.BODY_TEMPERATURE,
            MetricKind.VO2_MAX,
            MetricKind.HRV_RMSSD,
        ),
    ),
    HealthConnectParameterSection(
        titleRes = R.string.hc_section_body,
        testTag = "hc-section-body",
        kinds = listOf(MetricKind.WEIGHT, MetricKind.BODY_FAT, MetricKind.BLOOD_GLUCOSE),
    ),
)

/** Every metric Health Connect syncs, in screen order. */
internal val healthConnectRowKinds: List<MetricKind> =
    healthConnectSections.flatMap { it.kinds }

internal data class ParameterRowModel(
    val kind: MetricKind,
    val icon: ImageVector,
    val label: String,
    val supporting: String,
    val enabled: Boolean = true,
    val needsAccess: Boolean = false,
)

/** Localized resources for [buildParameterRows]; keeps the row builder pure so
 *  the screen can memoize it with `remember` on data keys. */
internal data class ParameterRowResources(
    val walkIcon: ImageVector,
    val bedtimeIcon: ImageVector,
    val timerIcon: ImageVector,
    val fireIcon: ImageVector,
    val heartIcon: ImageVector,
    val bodyIcon: ImageVector,
    val noDataText: String,
    val avgFormat: String,
    val lastDateFormat: String,
    /** Localized label per Health Connect metric kind (screen order). */
    val kindLabels: Map<MetricKind, String>,
    val needsAccessText: String,
    val unitLabels: UnitLabels,
)

/** One row per Health Connect metric. Enabled and permission-less metrics stay
 *  listed; disabled ones are left out (the metrics picker switches them on). */
internal fun buildParameterRows(
    measurements: List<MeasurementEntry>,
    weight: List<WeightEntry>,
    today: String,
    zone: ZoneId,
    units: DisplayUnits,
    weightUnit: String,
    enabledKinds: Set<MetricKind>,
    missingKinds: Set<MetricKind>,
    locale: Locale,
    /** The user's date-format setting, so a "last" date reads like every other
     *  date in the app instead of the zero-padded system default. */
    dateFormat: String?,
    /** The user's weight precision, so the weight row matches the other weight
     *  surfaces (trailing zeros kept). */
    weightPrecision: Double?,
    res: ParameterRowResources,
): List<ParameterRowModel> {
    fun format(kind: MetricKind, value: Double): String =
        MeasurementFormat.format(
            MeasurementCatalog.spec(kind),
            value,
            units,
            locale,
            res.unitLabels,
        )

    fun dayRow(
        kind: MetricKind,
        icon: ImageVector,
        label: String,
    ): ParameterRowModel {
        val facts = measurementWindowFacts(measurements, kind, today, zone)
        return ParameterRowModel(
            kind = kind,
            icon = icon,
            label = label,
            supporting = when {
                facts.todayValue != null && facts.average != null ->
                    "${format(kind, facts.todayValue)} · ${res.avgFormat.format(format(kind, facts.average))}"

                facts.todayValue != null -> format(kind, facts.todayValue)
                facts.average != null -> res.avgFormat.format(format(kind, facts.average))
                else -> res.noDataText
            },
        )
    }

    fun iconOf(kind: MetricKind): ImageVector = when (kind) {
        MetricKind.STEPS,
        MetricKind.DISTANCE,
        MetricKind.FLOORS_CLIMBED,
        -> res.walkIcon

        MetricKind.SLEEP_MINUTES -> res.bedtimeIcon
        MetricKind.ACTIVE_MINUTES,
        MetricKind.STRENGTH_MINUTES,
        -> res.timerIcon

        MetricKind.ACTIVE_CALORIES,
        MetricKind.TOTAL_CALORIES,
        MetricKind.BASAL_METABOLIC_RATE,
        -> res.fireIcon

        MetricKind.RESTING_HR,
        MetricKind.HEART_RATE_AVG,
        MetricKind.HEART_RATE_MAX,
        MetricKind.HEART_RATE_MIN,
        MetricKind.SYSTOLIC_BP,
        MetricKind.DIASTOLIC_BP,
        MetricKind.OXYGEN_SATURATION,
        MetricKind.RESPIRATORY_RATE,
        MetricKind.BODY_TEMPERATURE,
        MetricKind.VO2_MAX,
        MetricKind.HRV_RMSSD,
        -> res.heartIcon

        else -> res.bodyIcon
    }

    /** Sample metrics (body fat, glucose, blood pressure, oxygen, breathing,
     *  temperature) are occasional point measurements: the latest value and its
     *  date read better than a per-day "today" figure. */
    fun sampleRow(kind: MetricKind): ParameterRowModel {
        val spec = MeasurementCatalog.spec(kind)
        val latest = measurements
            .filter { it.metric == kind }
            .maxByLoggedAt { it.loggedAtIso }
        return ParameterRowModel(
            kind = kind,
            icon = iconOf(kind),
            label = res.kindLabels.getValue(kind),
            supporting = when {
                latest != null ->
                    MeasurementFormat.format(
                        spec,
                        latest.value,
                        units,
                        locale,
                        res.unitLabels,
                    ) + " · " + res.lastDateFormat.format(
                        NutritionFormats.formatDate(
                            dayKeyOrNull(latest.loggedAtIso, zone) ?: today,
                            dateFormat,
                            locale
                        ),
                    )

                else -> res.noDataText
            },
        )
    }

    val weightRow = ParameterRowModel(
        kind = MetricKind.WEIGHT,
        icon = res.bodyIcon,
        label = res.kindLabels.getValue(MetricKind.WEIGHT),
        supporting = run {
            val latest = weight.maxByLoggedAt { it.loggedAtIso }
            if (latest == null) {
                res.noDataText
            } else {
                formatWeight(
                    latest.weightG,
                    weightUnit,
                    locale,
                    res.unitLabels,
                    weightPrecision,
                ) + " · " + res.lastDateFormat.format(
                    NutritionFormats.formatDate(
                        dayKeyOrNull(latest.loggedAtIso, zone) ?: today,
                        dateFormat,
                        locale
                    ),
                )
            }
        },
    )

    return healthConnectRowKinds.map { kind ->
        val row = when {
            kind == MetricKind.WEIGHT -> weightRow
            // Point samples (weight's sibling record types) read as latest
            // values; everything else is a per-day aggregate.
            kind in HealthConnectTypes.samples.keys -> sampleRow(kind)
            else -> dayRow(
                kind,
                iconOf(kind),
                res.kindLabels.getValue(kind),
            )
        }
        val on = kind == MetricKind.WEIGHT || kind in enabledKinds
        val access = kind in missingKinds
        row.copy(
            enabled = on,
            needsAccess = access,
            supporting = if (access) res.needsAccessText else row.supporting,
        )
    }
}
