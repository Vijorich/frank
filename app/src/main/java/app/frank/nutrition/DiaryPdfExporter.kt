package app.frank.nutrition

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import app.frank.R
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Doctor-readable diary PDF, written with the platform PdfDocument + StaticLayout
 * (no new dependency). One continuous layout is split at line boundaries so a
 * page never cuts a line in half.
 */
class DiaryPdfExporter(
    private val context: Context,
    private val repo: NutritionRepository,
    private val locale: Locale = context.resources.configuration.locales[0],
) {

    companion object {
        /** Longest export range the UI offers and the exporter accepts. */
        const val MAX_RANGE_DAYS = 366L
    }

    fun export(start: LocalDate, end: LocalDate): File {
        require(!end.isBefore(start)) { "End date is before start date" }
        require(start.plusDays(MAX_RANGE_DAYS).isAfter(end)) { "Range is longer than $MAX_RANGE_DAYS days" }
        val text = buildText(start, end)
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "frank-diary-${start}-to-${end}.pdf")
        writePdf(text, file)
        return file
    }

    /** Pure text builder: the testable half; the PDF writer only paginates it. */
    fun buildText(start: LocalDate, end: LocalDate): String {
        val zone = repo.zone()
        val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        val goals = repo.goals.value.takeUnless { it.isEmpty }
        val precision = repo.settings.value.weightPrecision
        val weightUnit = repo.settings.value.weightUnit ?: "kg"
        val units = DisplayUnits(repo.settings.value.lengthUnit ?: "cm", weightUnit)
        val bodyOrder = MeasurementCatalog.all
            .filter { it.kind != MetricKind.WEIGHT && it.kind !in MeasurementCatalog.activityKinds }
            .mapIndexed { index, spec -> spec.kind to index }
            .toMap()
        val bodyLabel = context.getString(R.string.pdf_export_body_measurements)
        val unitG = context.getString(R.string.unit_g)
        val unitKcal = context.getString(R.string.unit_kcal)
        val unitMl = context.getString(R.string.unit_ml)
        val notesLabel = context.getString(R.string.nutrition_notes)
        val waterLabel = context.getString(R.string.nutrition_water)
        val weightLabel = context.getString(R.string.weight_title)
        val labels = unitLabels(context)
        val sb = StringBuilder()
        sb.appendLine(context.getString(R.string.pdf_export_doc_title))
        sb.appendLine(
            dateFormat.format(start) + " – " + dateFormat.format(end),
        )
        val goalParts = listOfNotNull(
            goals?.dailyCalories?.let { formatQuantity(it, locale, decimals = 0) + " " + unitKcal },
            goals?.dailyProteinG?.let {
                context.getString(
                    R.string.food_search_protein,
                    formatQuantity(it, locale),
                )
            },
        )
        if (goalParts.isNotEmpty()) {
            sb.appendLine(
                context.getString(R.string.nutrition_goals) + ": " + goalParts.joinToString(", "),
            )
        }
        sb.appendLine()
        val waterTrackingOn = repo.settings.value.waterTrackingEnabled
        var day = start
        while (!day.isAfter(end)) {
            val iso = day.toString()
            val meals = repo.mealsOn(iso)
            val water = if (waterTrackingOn) repo.waterOn(iso).sumOf { it.amountMl } else 0
            val weights = repo.weight.value.filter {
                dayKeyOrNull(it.loggedAtIso, zone) == iso
            }.sortedByLoggedAt { it.loggedAtIso }
            val body = repo.measurements.value
                .filter { it.metric in bodyOrder && dayKeyOrNull(it.loggedAtIso, zone) == iso }
                .sortedBy { bodyOrder.getValue(it.metric) }
            val hasContent = meals.isNotEmpty() || water > 0 ||
                weights.isNotEmpty() || body.isNotEmpty()
            if (hasContent) {
                sb.appendLine(dateFormat.format(day) + weekdaySuffix(day))
            }
            meals.groupBy { it.mealType }
                .toSortedMap(compareBy { mealOrder(it) })
                .forEach { (type, list) ->
                    sb.appendLine("  " + mealTypeLabel(type))
                    list.forEach { meal ->
                        sb.appendLine(
                            "    " + meal.description + " · " +
                                (meal.calories?.let {
                                    formatQuantity(it, locale, decimals = 0) + " " + unitKcal
                                } ?: "–") +
                                macroSuffix(meal, unitG),
                        )
                        repo.mealItemsFor(meal.id).forEach { item ->
                            sb.appendLine(
                                "      • " + item.name +
                                    item.grams?.let {
                                        " (" + formatQuantity(it, locale) + " " + unitG + ")"
                                    }.orEmpty() +
                                    item.calories?.let {
                                        " · " + formatQuantity(it, locale, decimals = 0) + " " + unitKcal
                                    }.orEmpty(),
                            )
                        }
                        meal.notes?.takeIf { it.isNotBlank() }?.let {
                            sb.appendLine("      " + notesLabel + ": " + it)
                        }
                    }
                }
            if (water > 0) sb.appendLine("  " + waterLabel + ": " + water + " " + unitMl)
            weights.forEach {
                sb.appendLine(
                    "  " + weightLabel + ": " +
                        formatWeight(it.weightG, weightUnit, locale, labels, precision),
                )
            }
            if (body.isNotEmpty()) {
                sb.appendLine("  " + bodyLabel)
                body.forEach { entry ->
                    val spec = MeasurementCatalog.spec(entry.metric)
                    sb.appendLine(
                        "    " + context.getString(spec.labelRes) + ": " +
                            MeasurementFormat.format(spec, entry.value, units, locale, labels),
                    )
                }
            }
            if (hasContent) {
                sb.appendLine()
            }
            day = day.plusDays(1)
        }
        return sb.toString()
    }

    private fun macroSuffix(meal: Meal, unitG: String): String {
        val pShort = context.getString(R.string.nutrition_protein_short)
        val cShort = context.getString(R.string.nutrition_carbs_short)
        val fShort = context.getString(R.string.nutrition_fat_short)
        val parts = listOfNotNull(
            meal.proteinG?.let { "$pShort " + formatQuantity(it, locale) + " $unitG" },
            meal.carbsG?.let { "$cShort " + formatQuantity(it, locale) + " $unitG" },
            meal.fatG?.let { "$fShort " + formatQuantity(it, locale) + " $unitG" },
        )
        return if (parts.isEmpty()) "" else " (" + parts.joinToString(", ") + ")"
    }

    private fun mealTypeLabel(type: String): String = context.getString(
        when (type) {
            "breakfast" -> R.string.meal_type_breakfast
            "lunch" -> R.string.meal_type_lunch
            "dinner" -> R.string.meal_type_dinner
            else -> R.string.meal_type_snack
        },
    )

    private fun weekdaySuffix(day: LocalDate): String =
        " (" + day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, locale) + ")"

    private fun mealOrder(type: String): Int = when (type) {
        "breakfast" -> 0
        "lunch" -> 1
        "dinner" -> 2
        else -> 3
    }

    private fun writePdf(text: String, file: File) {
        val pageWidth = 595
        val pageHeight = 842
        val margin = 40f
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 10.5f
            // The diary body is dense with figures (totals, kcal, grams): tabular
            // digits keep the columns aligned, the same contract the on-screen
            // FrankTextStyles styles hold.
            setFontFeatureSettings("tnum")
        }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 16f
            isFakeBoldText = true
        }
        val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = 8f
            textAlign = Paint.Align.CENTER
        }
        val titleText = context.getString(R.string.pdf_export_doc_title)
        val bodyText = text.removePrefix(titleText).trimStart('\r', '\n')
        val title = StaticLayout.Builder
            .obtain(titleText, 0, titleText.length, titlePaint, (pageWidth - margin * 2).toInt())
            .setLineSpacing(0f, 1.1f)
            .build()
        val body = StaticLayout.Builder
            .obtain(bodyText, 0, bodyText.length, bodyPaint, (pageWidth - margin * 2).toInt())
            .setLineSpacing(2f, 1.05f)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()

        val bodyTop = title.height + 12f
        val contentHeight = pageHeight - margin * 2 - bodyTop
        val document = PdfDocument()
        try {
            val pages = pageRanges(
                lineCount = body.lineCount,
                lineTop = { body.getLineTop(it).toFloat() },
                lineBottom = { body.getLineBottom(it).toFloat() },
                contentHeight = contentHeight,
            )
            pages.forEachIndexed { index, range ->
                val page = document.startPage(
                    PdfDocument.PageInfo.Builder(pageWidth, pageHeight, index + 1).create(),
                )
                val canvas: Canvas = page.canvas
                canvas.save()
                canvas.translate(margin, margin)
                title.draw(canvas)
                canvas.translate(0f, bodyTop)
                val clipTop = body.getLineTop(range.first).toFloat()
                canvas.clipRect(0f, 0f, pageWidth - margin * 2, contentHeight)
                canvas.translate(0f, -clipTop)
                body.draw(canvas)
                canvas.restore()
                canvas.drawText(
                    "${index + 1} / ${pages.size}",
                    pageWidth / 2f,
                    pageHeight - 18f,
                    footerPaint,
                )
                document.finishPage(page)
            }
            file.outputStream().use { document.writeTo(it) }
        } finally {
            document.close()
        }
    }
}

/**
 * Splits layout lines into pages at line boundaries. A line taller than the
 * content area still gets its own page so pagination always advances.
 */
internal fun pageRanges(
    lineCount: Int,
    lineTop: (Int) -> Float,
    lineBottom: (Int) -> Float,
    contentHeight: Float,
): List<IntRange> {
    if (lineCount <= 0) return emptyList()
    val pages = mutableListOf<IntRange>()
    var first = 0
    while (first < lineCount) {
        val clipTop = lineTop(first)
        var last = first
        while (last + 1 < lineCount && lineBottom(last + 1) - clipTop <= contentHeight) {
            last++
        }
        pages += first..last
        first = last + 1
    }
    return pages
}
