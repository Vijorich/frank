package app.frank.nutrition

import java.time.ZoneId

/** [includeIds] appends the entry id to every line: id-addressed tools
 *  (update_measurement / delete_measurement) are only reachable if some tool
 *  output exposes the ids — set it for the MODEL-facing renderings only, never
 *  for the localized ones (analytics screen, weekly digest notification).
 *  [excludeKinds] drops kinds from the rendering (the weekly snapshot drops
 *  bone mass: months-scale BIA noise the coach can do nothing with).
 *  [formatNumber] formats every value at the decimals its [MetricSpec] carries:
 *  the default [machineNumber] keeps tool text ASCII, UI callers pass
 *  [uiNumber] so digits and the decimal separator follow the app locale. */
fun bodyMetricLines(
    measurements: List<MeasurementEntry>,
    texts: NarrativeTexts,
    zone: ZoneId,
    units: DisplayUnits,
    includeIds: Boolean = false,
    excludeKinds: Set<MetricKind> = emptySet(),
    formatNumber: (Double, Int) -> String = machineNumber,
): List<String> {
    val latestByKind = measurements
        .groupBy { it.metric }
        .mapValues { (_, entries) -> entries.maxByLoggedAt { it.loggedAtIso } }
    return MeasurementCatalog.all
        .filter { it.kind != MetricKind.WEIGHT }
        .filter { it.kind !in MeasurementCatalog.activityKinds }
        .filter { it.kind !in excludeKinds }
        .mapNotNull { spec ->
            val latest = latestByKind[spec.kind] ?: return@mapNotNull null
            val date = dayKeyOrNull(latest.loggedAtIso, zone) ?: return@mapNotNull null
            val line = texts.bodyLine(
                texts.metricName(spec.kind),
                narrativeMeasurementValue(spec, latest.value, units, texts, formatNumber),
                date,
            )
            if (includeIds) line + " [id: " + latest.id + "]" else line
        }
}

private fun narrativeMeasurementValue(
    spec: MetricSpec,
    canonical: Double,
    units: DisplayUnits,
    texts: NarrativeTexts,
    formatNumber: (Double, Int) -> String,
): String {
    val raw = MeasurementFormat.displayUnit(spec, units)
    val label = when (spec.unit) {
        CanonicalUnit.GRAMS -> texts.weightUnit(raw)
        CanonicalUnit.MILLIMETERS -> texts.lengthUnit(raw)
        else -> raw
    }
    val places = MeasurementFormat.places(spec, units)
    val value = formatNumber(
        roundTo(MeasurementFormat.toDisplay(spec, canonical, units), places),
        places,
    )
    return if (label.isEmpty()) value else "$value $label"
}

internal fun bodyMetricsSection(
    measurements: List<MeasurementEntry>,
    texts: NarrativeTexts,
    zone: ZoneId,
    units: DisplayUnits,
    lines: MutableList<String>,
    includeIds: Boolean = false,
    excludeKinds: Set<MetricKind> = emptySet(),
    formatNumber: (Double, Int) -> String = machineNumber,
) {
    val bodyLines = bodyMetricLines(
        measurements,
        texts,
        zone,
        units,
        includeIds,
        excludeKinds,
        formatNumber,
    )
    if (bodyLines.isEmpty()) return
    lines += ""
    lines += texts.bodyTitle()
    lines += bodyLines
}
