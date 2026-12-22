package app.frank.nutrition

import java.util.Locale
import kotlin.math.round

data class DisplayUnits(val length: String, val weight: String)

object MeasurementFormat {

    const val MM_PER_CM = 10.0
    const val MM_PER_INCH = 25.4

    internal fun places(spec: MetricSpec, units: DisplayUnits): Int =
        if (spec.unit == CanonicalUnit.MILLIMETERS && units.length == "in") 2 else 1

    fun divisor(spec: MetricSpec, units: DisplayUnits): Double = when (spec.unit) {
        CanonicalUnit.GRAMS -> if (units.weight == "lb") GRAMS_PER_LB else GRAMS_PER_KG
        CanonicalUnit.MILLIMETERS -> if (units.length == "in") MM_PER_INCH else MM_PER_CM
        CanonicalUnit.PERMILLE -> 10.0
        CanonicalUnit.COUNT -> 1.0
        CanonicalUnit.MINUTES -> 1.0
        CanonicalUnit.KCAL -> 1.0
        CanonicalUnit.BPM -> 1.0
        CanonicalUnit.MILLISECONDS -> 1.0
        CanonicalUnit.VO2 -> 1.0
        CanonicalUnit.PERCENT -> 1.0
        CanonicalUnit.MMOL_PER_L -> 1.0
        CanonicalUnit.MMHG -> 1.0
        CanonicalUnit.BRPM -> 1.0
        CanonicalUnit.KILOMETERS -> 1.0
        CanonicalUnit.CELSIUS -> 1.0
    }

    fun displayUnit(spec: MetricSpec, units: DisplayUnits): String =
        displayUnit(spec, units, UnitLabels.English)

    fun displayStep(spec: MetricSpec, units: DisplayUnits): Double =
        roundTo(spec.step / divisor(spec, units), 2)

    fun toDisplay(spec: MetricSpec, canonical: Double, units: DisplayUnits): Double =
        canonical / divisor(spec, units)

    fun fromDisplay(spec: MetricSpec, display: Double, units: DisplayUnits): Double {
        val canonical = display * divisor(spec, units)
        val cleaned =
            if (spec.unit == CanonicalUnit.MILLIMETERS) roundTo(canonical, 1) else round(canonical)
        return cleaned.coerceIn(spec.minValue, spec.maxValue)
    }

    fun displayValue(spec: MetricSpec, canonical: Double, units: DisplayUnits): String =
        nf(roundTo(toDisplay(spec, canonical, units), places(spec, units)))

    fun format(spec: MetricSpec, canonical: Double, units: DisplayUnits): String {
        if (spec.unit == CanonicalUnit.MINUTES) return formatMinutes(
            round(canonical).toLong(),
            UnitLabels.English
        )
        val unit = displayUnit(spec, units)
        val value = displayValue(spec, canonical, units)
        return if (unit.isEmpty()) value else "$value $unit"
    }

    fun displayUnit(spec: MetricSpec, units: DisplayUnits, labels: UnitLabels): String =
        when (spec.unit) {
            CanonicalUnit.GRAMS -> weightUnitLabel(units.weight, labels)
            CanonicalUnit.MILLIMETERS -> lengthUnitLabel(units.length, labels)
            CanonicalUnit.PERMILLE -> "%"
            CanonicalUnit.COUNT -> ""
            CanonicalUnit.MINUTES -> labels.minutes
            CanonicalUnit.KCAL -> labels.kcal
            CanonicalUnit.BPM -> labels.bpm
            CanonicalUnit.MILLISECONDS -> labels.milliseconds
            CanonicalUnit.VO2 -> labels.vo2
            CanonicalUnit.PERCENT -> "%"
            CanonicalUnit.MMOL_PER_L -> labels.mmolL
            CanonicalUnit.MMHG -> labels.mmhg
            CanonicalUnit.BRPM -> labels.brpm
            CanonicalUnit.KILOMETERS -> labels.km
            CanonicalUnit.CELSIUS -> labels.celsius
        }

    fun displayValue(
        spec: MetricSpec,
        canonical: Double,
        units: DisplayUnits,
        locale: Locale
    ): String =
        formatLocalized(roundTo(toDisplay(spec, canonical, units), places(spec, units)), locale)

    fun format(
        spec: MetricSpec,
        canonical: Double,
        units: DisplayUnits,
        locale: Locale,
        labels: UnitLabels,
    ): String {
        if (!canonical.isFinite()) return NO_VALUE
        if (spec.unit == CanonicalUnit.MINUTES) return formatMinutes(
            round(canonical).toLong(),
            labels
        )
        val unit = displayUnit(spec, units, labels)
        val value = displayValue(spec, canonical, units, locale)
        return if (unit.isEmpty()) value else "$value $unit"
    }
}
