package app.frank.nutrition

import java.util.Locale

// The shared ceilings live in NutritionLimits so the hand-typed editors (MealDialog)
// cap text at exactly what an imported meal may contain.
private val MAX_DESCRIPTION_CHARS get() = NutritionLimits.MAX_DESCRIPTION_CHARS
private val MAX_NOTES_CHARS get() = NutritionLimits.MAX_NOTES_CHARS

private val TOTALS_CELL_RE = Regex(
    "^(daily\\s+)?(total|totals|grand\\s+total|subtotal|sub-total|average|averages)$",
    RegexOption.IGNORE_CASE,
)

data class ImportRow(
    val sourceId: String?,
    val timezone: String?,
    val loggedAtIso: String?,
    val mealType: String,
    val description: String,
    val calories: Double?,
    val proteinG: Double?,
    val carbsG: Double?,
    val fatG: Double?,
    val fiberG: Double?,
    val sugarG: Double?,
    val caffeineMg: Double?,
    val sodiumMg: Double? = null,
    val notes: String?,
)

/** User-facing import notices. The parser stays text-free; the screen owns the
 *  localized wording so the parser can run off the main thread and in tests. */
sealed interface ImportWarning {
    data object NoData : ImportWarning
    data class SkippedTotals(val count: Int) : ImportWarning
    data object NoDateColumn : ImportWarning
    data class UnparseableDates(val count: Int) : ImportWarning
    data class MissingDates(val count: Int) : ImportWarning
    data class UnrecognizedColumns(val columns: List<String>) : ImportWarning
}

data class ImportOutcome(
    val rows: List<ImportRow>,
    val warnings: List<ImportWarning>,
    val detectedApp: String?,
)

fun parseMealCsv(text: String): ImportOutcome {
    val (raw, delimiter) = parseCsvWithDelimiter(text)
    if (raw.isEmpty()) {
        return ImportOutcome(
            emptyList(),
            listOf(ImportWarning.NoData),
            null
        )
    }
    val headerIdx = raw.indexOfFirst { !isBlankRow(it) }
    if (headerIdx == -1) {
        return ImportOutcome(
            emptyList(),
            listOf(ImportWarning.NoData),
            null
        )
    }
    val headers = raw[headerIdx].map { it.trim() }
    val (cols, unmapped) = mapColumns(headers)
    val warnings = mutableListOf<ImportWarning>()
    val detectedApp = detectAppFromHeaders(headers, cols)

    val dataRows = raw.drop(headerIdx + 1)

    val decimal = if (delimiter == ',') '.' else sniffDecimal(dataRows.flatten())

    val loggedAtIdx = cols[COL_LOGGED_AT] ?: -1
    val timeIdx = cols[COL_TIME] ?: -1
    val descIdx = cols[COL_DESCRIPTION] ?: -1
    val mealTypeIdx = cols[COL_MEAL_TYPE] ?: -1
    val caloriesIdx = cols[COL_CALORIES] ?: -1
    val proteinIdx = cols[COL_PROTEIN_G] ?: -1
    val carbsIdx = cols[COL_CARBS_G] ?: -1
    val fatIdx = cols[COL_FAT_G] ?: -1
    val fiberIdx = cols[COL_FIBER_G] ?: -1
    val sugarIdx = cols[COL_SUGAR_G] ?: -1
    val caffeineIdx = cols[COL_CAFFEINE_MG] ?: -1
    val sodiumIdx = cols[COL_SODIUM_MG] ?: -1
    val notesIdx = cols[COL_NOTES] ?: -1
    val sourceIdIdx = cols[COL_SOURCE_ID] ?: -1
    val timezoneIdx = cols[COL_TIMEZONE] ?: -1

    val dateFormat = if (loggedAtIdx >= 0) {
        parseDateColumn(dataRows.mapNotNull { it.getOrNull(loggedAtIdx) })
    } else null

    val caloriesHeader = if (caloriesIdx >= 0) headers[caloriesIdx] else null
    val calorieValues = mutableListOf<Double>()
    if (caloriesIdx >= 0) {
        for (row in dataRows) parseNumber(
            row.getOrNull(caloriesIdx),
            decimal
        )?.let { calorieValues.add(it) }
    }
    val isKj = headerSuggestsKj(caloriesHeader) || medianKcalHint(calorieValues)

    fun cell(row: List<String>, i: Int): String? {
        if (i < 0) return null
        val raw = row.getOrNull(i)?.trim() ?: return null
        return if (raw.length >= 2 && raw[0] == '\'' && raw[1] in "=+-@ \t") raw.substring(1) else raw
    }

    val rows = mutableListOf<ImportRow>()
    var skippedTotalsRows = 0
    var unparseableDateRows = 0
    var missingDateRows = 0

    for (row in dataRows) {
        if (isBlankRow(row)) continue

        val description = cell(row, descIdx) ?: ""
        val mealType = cell(row, mealTypeIdx) ?: ""

        if (isTotalsRow(row, description, mealType)) {
            skippedTotalsRows++
            continue
        }

        val caloriesRaw =
            if (caloriesIdx >= 0) parseNumber(cell(row, caloriesIdx), decimal) else null
        val descriptionCapped = description.take(MAX_DESCRIPTION_CHARS)
        if (descriptionCapped.isBlank() && caloriesRaw == null) continue

        val dateRaw = cell(row, loggedAtIdx)
        val date =
            if (dateRaw != null && dateFormat != null) parseDateToken(dateRaw, dateFormat) else null
        if (loggedAtIdx >= 0 && date == null) {
            // A date column exists but this cell yields no date: a non-blank value is
            // bad data (never guess), a blank one falls back to the import timestamp.
            if (!dateRaw.isNullOrBlank()) {
                unparseableDateRows++
                continue
            }
            missingDateRows++
        }
        val time = (if (timeIdx >= 0) parseTimeToken(cell(row, timeIdx) ?: "") else null)
            ?: (dateRaw?.let { trailingTimeOf(it) })
        val loggedAtIso = when {
            date != null && time != null ->
                date + "T" + String.format(Locale.ROOT, "%02d:%02d", time.first, time.second)

            date != null -> date
            else -> null
        }

        val calories = caloriesRaw?.let {
            toKcal(it, caloriesHeader, isKj).toDouble()
        }

        rows.add(
            ImportRow(
                sourceId = cell(row, sourceIdIdx)?.takeIf { it.isNotEmpty() },
                timezone = cell(row, timezoneIdx)?.takeIf { it.isNotEmpty() },
                loggedAtIso = loggedAtIso,
                mealType = mealType,
                description = descriptionCapped,
                calories = calories,
                proteinG = parseNumber(cell(row, proteinIdx), decimal),
                carbsG = parseNumber(cell(row, carbsIdx), decimal),
                fatG = parseNumber(cell(row, fatIdx), decimal),
                fiberG = parseNumber(cell(row, fiberIdx), decimal),
                sugarG = parseNumber(cell(row, sugarIdx), decimal),
                caffeineMg = parseNumber(cell(row, caffeineIdx), decimal),
                sodiumMg = parseNumber(cell(row, sodiumIdx), decimal),
                notes = cell(row, notesIdx)?.take(MAX_NOTES_CHARS)?.takeIf { it.isNotEmpty() },
            ),
        )
    }

    if (skippedTotalsRows > 0) {
        warnings.add(ImportWarning.SkippedTotals(skippedTotalsRows))
    }
    if (loggedAtIdx == -1) {
        warnings.add(ImportWarning.NoDateColumn)
    } else if (unparseableDateRows > 0) {
        warnings.add(ImportWarning.UnparseableDates(unparseableDateRows))
    }
    if (missingDateRows > 0) {
        warnings.add(ImportWarning.MissingDates(missingDateRows))
    }
    if (unmapped.isNotEmpty()) {
        warnings.add(ImportWarning.UnrecognizedColumns(unmapped))
    }

    return ImportOutcome(rows, warnings, detectedApp)
}

private fun mapColumns(headers: List<String>): Pair<Map<String, Int>, List<String>> {
    val map = mutableMapOf<String, Int>()
    val unmapped = mutableListOf<String>()
    for ((i, h) in headers.withIndex()) {
        val trimmed = h.trim()
        if (trimmed.isEmpty()) continue
        val canonical = HEADER_ALIASES[normalizeHeader(trimmed)]
        if (canonical == null) {
            unmapped.add(trimmed)
        } else if (!map.containsKey(canonical)) {
            map[canonical] = i
        }
    }
    return map to unmapped
}

private fun detectAppFromHeaders(headers: List<String>, cols: Map<String, Int>): String? {
    val normalized = headers.map { normalizeHeader(it.trim()) }
    return when {
        normalized.contains("food_name") && normalized.contains("amount") -> "cronometer"
        !cols.containsKey(COL_DESCRIPTION) && cols.containsKey(COL_MEAL_TYPE) -> "myfitnesspal"
        normalized.contains("deleted") -> "loseit"
        normalized.contains("serving_size") -> "macrofactor"
        else -> null
    }
}

private fun isTotalsRow(cells: List<String>, description: String, mealType: String): Boolean {
    val desc = description.trim().trimEnd(':')
    if (desc.isNotEmpty() && TOTALS_CELL_RE.matches(desc)) return true
    val first = cells.firstOrNull { it.isNotBlank() }?.trim()?.trimEnd(':')
    return first != null && TOTALS_CELL_RE.matches(first) || mealType.isNotBlank() && mealType.contains(
        "total",
        ignoreCase = true
    )
}
