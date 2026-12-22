package app.frank.nutrition

import app.frank.backup.FullExportStats
import app.frank.backup.MIN_BACKUP_PASSWORD_CHARS
import app.frank.chatwidgets.BundledWidgetUris
import app.frank.nav.BACKUP_NAV_HINT
import app.frank.nutrition.off.OffApi
import app.frank.tools.ToolSchemas
import app.frank.tools.b
import app.frank.tools.d
import app.frank.tools.requireStr
import app.frank.tools.str
import app.frank.widgetpayload.SharePayload
import app.frank.widgetpayload.toStructuredContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

class ImportExportTools(
    repo: NutritionRepository,
    widgets: WidgetsDisplayPort,
    private val exportDir: File,
    private val barcodeLookup: BarcodeLookup,
    private val writeFullExportZip: suspend (File, CharArray) -> FullExportStats,
) : NutritionToolGroup(repo, widgets) {

    val tools: List<NutritionTool> = listOf(
        LookupBarcode(), SearchFood(), BulkImportMeals(), ExportAllData(),
    )


    private inner class LookupBarcode : NutritionTool {
        override val name = "lookup_barcode"
        override val def = def(
            "lookup_barcode",
            "Look up a packaged product's label nutrition by barcode via Open Food Facts (read from a photo or typed). Returns per-serving or per-100g macros to scale to the amount eaten. Falls back to estimation when the product is unknown.",
            ToolSchemas.obj(
                "barcode" to ToolSchemas.str("The barcode digits (8-14 digits)"),
                required = listOf("barcode")
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val raw = requireStr(args, "barcode")
            val barcode = normalizeBarcode(raw)
                ?: throw IllegalArgumentException("Invalid barcode: expected 8-14 digits, got: $raw")
            val food = try {
                barcodeLookup.lookup(barcode)
            } catch (e: OffApi.Failure) {
                throw IllegalStateException(e.message)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw IllegalStateException(
                    "Open Food Facts lookup failed: " + (e.message ?: e.javaClass.simpleName) +
                        ". Fall back to estimation."
                )
            }
            val text =
                if (food == null) "Product not found in Open Food Facts for barcode $barcode (cached for a few hours; it may simply not exist in the database). Fall back to estimation."
                else formatFoodResult(food)
            return NutritionToolResult(text)
        }
    }

    private inner class SearchFood : NutritionTool {
        override val name = "search_food"
        override val def = def(
            "search_food",
            "Search Open Food Facts (ODbL) for packaged or branded products by name and return per-100g " +
                "nutrition. Use it when the user names a product but has no barcode, or to confirm which " +
                "variant they mean. Do NOT use it for generic whole foods (an apple, plain rice); estimate " +
                "those yourself. The search endpoint is rate-limited, so ask one focused query per turn, " +
                "not one call per word or keystroke; if it returns nothing, ask the user for the package " +
                "or estimate.",
            ToolSchemas.obj(
                "query" to ToolSchemas.str("Product name, brand, or both."),
                "limit" to ToolSchemas.int("Maximum results (1-10).", 1, 10),
                required = listOf("query"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val query = requireStr(args, "query")
            val limit = args.boundedInt("limit", 5, 1..10)
            val results = try {
                // Keep OFF's package-size variants: this tool's text names the
                // package, the remaining nutrients, the allergens and the barcode,
                // so records that would print one identical search row are still
                // different products to the model ("confirm which variant they
                // mean" in the description above).
                barcodeLookup.search(query, limit, collapseIdenticalRows = false)
            } catch (e: OffApi.Failure) {
                throw IllegalStateException(e.message)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw IllegalStateException(
                    "Open Food Facts search failed: " + (e.message ?: e.javaClass.simpleName) +
                        ". Fall back to estimation.",
                )
            }
            if (results.isEmpty()) {
                return NutritionToolResult(
                    "No Open Food Facts products matched \"$query\". Ask for the package or barcode, " +
                        "or estimate from the user's description.",
                )
            }
            return NutritionToolResult(
                "Open Food Facts results for \"$query\" (each row states its basis, ODbL):\n\n" +
                    results.mapIndexed { index, food ->
                        (index + 1).toString() + ". " + formatFoodResult(food)
                    }.joinToString("\n\n") +
                    "\n\nScale the chosen product to the amount eaten before calling log_meals.",
            )
        }
    }

    private inner class BulkImportMeals : NutritionTool {
        override val name = "bulk_import_meals"
        override val def = def(
            "bulk_import_meals",
            "Import many past meals in one call, for backfilling history from an exported tracker file (MyFitnessPal, Cronometer, Lose It!, MacroFactor): the CSV data the user pastes or quotes into the conversation, parsed and mapped to the row schema. This tool is for rows derived from an exported tracker file; for meals the user confirms in conversation, use log_meals instead. The app validates every row and reports per-row results, so you can fix and re-send only the rows that failed. When the user has a CSV file on disk rather than pasted rows, this app's CSV importer lives in " + BACKUP_NAV_HINT + ": open it and pick the export file from MyFitnessPal, Cronometer, Lose It! or MacroFactor; it maps columns and previews rows before saving anything. Rules: (1) compute expected_row_count (and expected_total_kcal when every row has calories) FROM THE SOURCE with real counting, never by re-reading the JSON you just wrote. (2) Call once with dry_run: true first whenever the rows came from parsing a CSV, a screenshot, or free text; check the resolved logged_at and meal_type echoed back for every row, show the user what will be imported, and only then call again with dry_run: false. Pass local times exactly as the file gives them and let the app apply the user's timezone; when the file has a timezone column, pass that zone once in the timezone field; omit a value you cannot find rather than guessing. (3) Check get_current_time (it prints the user's timezone) before a large import and offer set_timezone if the zone has never been set. Maximum 50 rows per call: split larger files by date range, keeping all rows for one calendar date in the same call. Re-sending the same rows is safe: the app recognises them and skips them.",
            ToolSchemas.obj(
                "meals" to ToolSchemas.arr(
                    "The rows to import, in source-file order. 1 to 50 per call.", ToolSchemas.obj(
                        "source_line" to ToolSchemas.num("1-based line number of this row in the source file. Required: line numbers must be unique and increasing."),
                        "description" to ToolSchemas.str("What was eaten. Include the portion in the text, e.g. 'Oatmeal (1 cup dry) with banana'. Omit only when the source has no food name at all."),
                        "logged_at" to ToolSchemas.str("When it was eaten. Accepts 'YYYY-MM-DD' (local noon), 'YYYY-MM-DDTHH:mm' as LOCAL time in the user's timezone, or full ISO 8601 with an offset. Do NOT compute UTC offsets yourself."),
                        "meal_type" to ToolSchemas.str("breakfast, lunch, dinner or snack. Case-insensitive; unrecognized values become snack. Omit when the source has no meal column."),
                        "calories" to ToolSchemas.num("Calories"),
                        "protein_g" to ToolSchemas.num("Protein in grams"),
                        "carbs_g" to ToolSchemas.num("Carbs in grams"),
                        "fat_g" to ToolSchemas.num("Fat in grams"),
                        "fiber_g" to ToolSchemas.num("Same fiber rule as log_meals (see its fiber_g field). Map the export's 'Fiber' column straight across."),
                        "sugar_g" to ToolSchemas.num("Same sugars rule as log_meals (see its sugar_g field). Map the export's 'Sugars' column straight across."),
                        "caffeine_mg" to ToolSchemas.num("Same caffeine rule as log_meals (see its caffeine_mg field). Map an mg column straight across; multiply by 1000 first if the source header says grams."),
                        "sodium_mg" to ToolSchemas.num("Same sodium rule as log_meals (see its sodium_mg field), including the grams-of-salt conversion. Map an mg column straight across; convert a column given in grams accordingly."),
                        "notes" to ToolSchemas.str("Anything from the source worth keeping that has no column here."),
                        "source_id" to ToolSchemas.str("The value of the 'id' column when the file is an export from this app. Always pass it through: it is how a re-imported backup is recognized as existing meals instead of being duplicated. Ignored for files from other apps."),
                        required = listOf("source_line"),
                    )
                ),
                "timezone" to ToolSchemas.str("IANA timezone every row's offset-less logged_at is read in (map it from a 'timezone' column when the file is an export from this app). Omit to use the user's diary timezone."),
                "expected_row_count" to ToolSchemas.num("How many rows THIS call carries, counted from the source file. The app rejects the batch if it disagrees."),
                "expected_total_kcal" to ToolSchemas.num(
                    "Sum of calories across this call's rows, from the source file. Supply it whenever every row has calories; the app reconciles it within 0.5%.",
                    0.0
                ),
                "dry_run" to ToolSchemas.bool("Validate and report what would happen without writing anything."),
                "on_error" to ToolSchemas.str(
                    "continue: import the valid rows and report the rest. abort: if ANY row fails validation, write nothing and return an error naming the failing rows.",
                    enum = listOf("continue", "abort")
                ),
                required = listOf("meals", "expected_row_count"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult =
            NutritionToolResult(bulkImport(args))
    }

    private inner class ExportAllData : NutritionTool {
        override val name = "export_all_data"
        override val def = def(
            "export_all_data",
            "Export everything the app stores locally (nutrition diary, health profile, chat history with photos, progress photos, household, personas, reminders and settings) as one encrypted backup file, saved on the device. The file is protected by a password the user chooses; Frank does not store it. Ask the user for a password of at least $MIN_BACKUP_PASSWORD_CHARS characters and pass it in the password field; never invent one. When in-chat widgets are on, the chat shows a Share button that sends the file to another app. The text result names the file path. After a successful export the app deletes older tool-generated frank-export-*.fbk files, keeping only the newest. Model-provider API keys are not exported.",
            ToolSchemas.obj(
                "password" to ToolSchemas.str(
                    "Password the user chose for the encrypted backup, at least $MIN_BACKUP_PASSWORD_CHARS characters. Ask the user for it; never invent one."
                ),
                required = listOf("password"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val raw = args["password"] as? JsonPrimitive
            if (raw == null || !raw.isString) {
                throw IllegalArgumentException(
                    "password must be a JSON string of at least $MIN_BACKUP_PASSWORD_CHARS characters",
                )
            }
            val password = raw.content
            if (password.length < MIN_BACKUP_PASSWORD_CHARS) {
                throw IllegalArgumentException("password must be at least $MIN_BACKUP_PASSWORD_CHARS characters")
            }
            exportDir.mkdirs()
            // The share sentence is conditional on the same gate as the card itself:
            // widget(...) is null when widgets are off, and then no card is rendered.
            val shareUri = widget(BundledWidgetUris.SHARE_WIDGET_URI)
            // Unique name per export: concurrent exports cannot interleave into one file,
            // and old ShareWidget cards keep resolving to the backup their message names.
            val file = File(exportDir, "frank-export-" + System.currentTimeMillis() + ".fbk")
            val stats = writeFullExportZip(file, password.toCharArray())
            purgeOldToolExports(file)
            val truncationNote = if (stats.truncated) {
                "WARNING: the export's photo cap was reached and " + stats.droppedPhotos +
                    " photo(s) were left out of this file, so the archive is incomplete. Tell the user. "
            } else ""
            return NutritionToolResult(
                "Exported " + repo.meals.value.size + " meals, " + repo.water.value.size + " water entries and " +
                    repo.weight.value.size + " weight entries, plus the health profile, chats, household, personas and settings, to " +
                    file.name + ". " + truncationNote +
                    (if (shareUri != null) "Tell the user to tap the Share button on the card below to send the encrypted file to another app. " else "") +
                    "To move to another phone, share the file and restore it there using the same password (" + BACKUP_NAV_HINT + " → Restore → From a backup file). " +
                    "Saved on this device at " + file.absolutePath + " (temporary cache; share it before it is cleared).",
                widgetUri = shareUri,
                structuredContent = SharePayload(
                    name = file.name,
                    path = file.absolutePath,
                ).toStructuredContent(),
            )
        }
    }

    /** Purges older tool exports ([current] kept): the tool-named files are unique per
     *  export precisely so stale ShareWidget cards stay truthful, but the cache dir must
     *  not grow forever. The UI's fixed frank-export.fbk does not match the pattern. */
    private fun purgeOldToolExports(current: File) {
        current.parentFile?.listFiles()
            ?.filter { it.name.startsWith("frank-export-") && it.name.endsWith(".fbk") && it != current }
            ?.forEach { it.delete() }
    }

    private fun bulkImport(args: JsonObject): String {
        val rows =
            args["meals"] as? JsonArray ?: throw IllegalArgumentException("meals must be an array")
        if (rows.isEmpty() || rows.size > 50) throw IllegalArgumentException("meals must carry 1 to 50 rows")
        val expectedCount = args.d("expected_row_count")?.toInt() ?: throw IllegalArgumentException(
            "Missing required field: expected_row_count"
        )
        if (expectedCount != rows.size) {
            throw IllegalArgumentException("Row count mismatch: expected_row_count is " + expectedCount + " but the call carries " + rows.size + " rows.")
        }
        val dryRun = args.b("dry_run") ?: false
        val onError = args.str("on_error") ?: "continue"
        if (onError != "continue" && onError != "abort") {
            throw IllegalArgumentException("on_error must be \"continue\" or \"abort\": $onError")
        }
        // One zone for every row: a typo must fail the batch before anything is
        // written, not silently re-attribute rows to the device zone.
        val importZone = args.str("timezone")?.let { tz ->
            runCatching { ZoneId.of(tz) }.getOrNull()
                ?: throw IllegalArgumentException("timezone: unrecognized IANA id '$tz'")
        }

        val lineNumbers = rows.mapNotNull { (it as? JsonObject)?.d("source_line")?.toInt() }
        if (lineNumbers.size != rows.size) throw IllegalArgumentException("Every row needs a unique numeric source_line.")
        if (lineNumbers.zipWithNext().any { (a, b) -> a >= b }) {
            throw IllegalArgumentException("source_line values must be unique and increasing.")
        }

        data class RowIssue(val line: Int, val problem: String) {
            fun label(): String = "- line " + line + ": "
        }

        data class ValidRow(
            val line: Int,
            val fields: NutritionRepository.MealFields,
            val loggedAtIso: String,
            val sourceId: String?,
            val description: String,
        )

        val issues = mutableListOf<RowIssue>()
        val valid = mutableListOf<ValidRow>()
        var kcalSum = 0.0
        val zone = zone()

        rows.forEachIndexed { idx, el ->
            val row = el as? JsonObject ?: run {
                issues += RowIssue(
                    idx + 1,
                    "row is not an object"
                ); return@forEachIndexed
            }
            val line = row.d("source_line")?.toInt() ?: (idx + 1)
            val description = row.str("description")?.take(2000)
            val calories = row.d("calories")
            val issuesBefore = issues.size
            if (description.isNullOrBlank() && calories == null) {
                issues += RowIssue(
                    line,
                    "no description and no calories: row skipped"
                )
                return@forEachIndexed
            }
            val loggedAt = try {
                row.str("logged_at")
                    ?.let { resolveWriteLoggedAt(it, importZone ?: zone).instant.toString() }
                    ?: Instant.now().toString()
            } catch (e: IllegalArgumentException) {
                issues += RowIssue(line, e.message ?: "logged_at is invalid")
                return@forEachIndexed
            }
            val mealTypeRaw = row.str("meal_type")?.lowercase() ?: ""
            val mealType = if (mealTypeRaw in setOf(
                    "breakfast",
                    "lunch",
                    "dinner",
                    "snack"
                )
            ) mealTypeRaw else "snack"

            // The ceiling comes from [NutrientBounds], the same table the coach tools and
            // the ops layer read. An out-of-range value stays a row issue rather than a
            // throw: the import reports it and skips the row whole.
            fun num(key: String): Double? = row.d(key)?.let { v ->
                val max = NutrientBounds.maxOf(key)
                if (max != null && v !in 0.0..max) {
                    issues += RowIssue(line, "$key out of range: ${nf(v)}")
                    null
                } else v
            }

            val fields = NutritionRepository.MealFields(
                description = description ?: "Imported meal",
                mealType = mealType,
                calories = num("calories"),
                proteinG = num("protein_g"),
                carbsG = num("carbs_g"),
                fatG = num("fat_g"),
                fiberG = num("fiber_g"),
                sugarG = num("sugar_g"),
                caffeineMg = num("caffeine_mg"),
                sodiumMg = num("sodium_mg"),
                notes = row.str("notes")?.take(4000),
            )
            // A row with ANY issue is skipped whole, not imported with the offending
            // field silently dropped — the report's "skipped with problems" must match
            // what was actually written.
            if (issues.size == issuesBefore) {
                kcalSum += calories ?: 0.0
                valid += ValidRow(
                    line,
                    fields,
                    loggedAt,
                    row.str("source_id"),
                    description ?: "Imported meal",
                )
            } else {
                return@forEachIndexed
            }
        }

        val expectedTotal = args.d("expected_total_kcal")
        if (expectedTotal != null) {
            if (expectedTotal < 0) {
                throw IllegalArgumentException("expected_total_kcal must not be negative: ${nf(expectedTotal)}")
            }
            val relativeDrift = when {
                expectedTotal > 0 -> abs(kcalSum - expectedTotal) / expectedTotal
                kcalSum > 0 -> Double.MAX_VALUE
                else -> 0.0
            }
            if (relativeDrift > 0.005) {
                throw IllegalArgumentException(
                    "Calorie total mismatch: the rows sum to " + nfInt(kcalSum) + " kcal but expected_total_kcal is " +
                        nfInt(expectedTotal) + " (reconciliation allows 0.5%).",
                )
            }
        }

        if (dryRun) {
            val sb =
                StringBuilder("Dry run: nothing was written. ").append(valid.size).append(" of ")
                    .append(rows.size)
                    .append(" rows are valid")
            if (issues.isNotEmpty()) sb.append("; ").append(issues.size)
                .append(" row(s) have problems")
            sb.append(".\n\nResolved rows:\n")
            valid.forEach { v ->
                sb.append("- line ").append(v.line)
                sb.append(": ").append(v.fields.mealType).append(" · ")
                    .append(v.description).append(" · ").append(v.loggedAtIso)
                v.fields.calories?.let { sb.append(" · ").append(nfInt(it)).append(" kcal") }
                sb.append("\n")
            }
            if (issues.isNotEmpty()) {
                sb.append("\nProblems:\n")
                issues.forEach { sb.append(it.label()).append(it.problem).append("\n") }
            }
            return sb.toString()
        }

        if (onError == "abort" && issues.isNotEmpty()) {
            // A refused import is a failure, not an answer: throw so the dispatcher
            // marks the result isError=true instead of handing back a success string.
            throw IllegalArgumentException(
                "Aborted: " + issues.size + " row(s) failed validation and nothing was written.\n" +
                    issues.joinToString("\n") { it.label() + it.problem },
            )
        }

        var imported = 0
        var duplicates = 0
        valid.forEach { v ->
            val logged =
                repo.logMeal(v.fields, v.loggedAtIso, idempotencyKey = "", sourceId = v.sourceId)
            if (logged.deduplicated) duplicates++ else imported++
        }
        val sb = StringBuilder("Imported ").append(imported).append(" meals")
        if (duplicates > 0) sb.append(", ").append(duplicates).append(" skipped as duplicates")
        if (issues.isNotEmpty()) sb.append(", ").append(issues.size)
            .append(" row(s) skipped with problems")
        sb.append(".")
        if (issues.isNotEmpty()) {
            sb.append("\nProblems:\n")
            issues.forEach { sb.append(it.label()).append(it.problem).append("\n") }
        }
        return sb.toString()
    }
}
