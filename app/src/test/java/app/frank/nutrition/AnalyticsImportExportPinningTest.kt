package app.frank.nutrition

import app.frank.backup.FullExportStats
import app.frank.backup.MIN_BACKUP_PASSWORD_CHARS
import app.frank.chatvm.ToolResultData
import app.frank.chatwidgets.BundledWidgetUris
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.tools.ToolSchemas
import app.frank.nav.BACKUP_NAV_HINT
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class AnalyticsImportExportPinningTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class RecordingWidgets(var current: Boolean = false) : WidgetsDisplayPort {
        override fun isEnabled(): Boolean = current
        override fun setEnabled(on: Boolean) {
            current = on
        }
    }

    private lateinit var widgets: RecordingWidgets

    private fun repo(): NutritionRepository = nutritionRepoForTest()

    private fun executor(
        store: NutritionRepository,
        widgetsEnabled: Boolean = false
    ): NutritionToolExecutor {
        widgets = RecordingWidgets(widgetsEnabled)
        return nutritionExecutorForTest(
            repo = store,
            exportDir = tmp.newFolder(),
            widgets = widgets,
        )
    }

    private suspend fun run(
        exec: NutritionToolExecutor,
        name: String,
        args: String = "{}"
    ): ToolResultData = runNutritionTool(exec, name, args)

    private fun exportArgs(): String =
        buildJsonObject { put("password", "test-password") }.toString()

    private val isoA = "2026-07-01T08:00:00Z"
    private val dateA = dateInTz(Instant.parse(isoA), ZoneId.systemDefault())

    @Test
    fun `summary over an empty range pins the executor-owned empty text`() = runTest {
        val exec = executor(repo())
        val r = run(
            exec, "get_nutrition_report",
            buildJsonObject {
                put("start_date", "2026-07-01"); put(
                "end_date",
                "2026-07-07"
            )
            }.toString(),
        )
        assertFalse(r.isError)
        assertEquals("No meals or water logged between 2026-07-01 and 2026-07-07.", r.contentText)
    }

    @Test
    fun `summary rejects a span over 366 days`() = runTest {
        val exec = executor(repo())
        val tooWide = run(
            exec, "get_nutrition_report",
            buildJsonObject {
                put("start_date", "2025-01-01"); put("end_date", "2026-07-01")
            }.toString(),
        )
        assertTrue(tooWide.isError)
        assertToolError("date range too large (max 366 days)", tooWide.contentText)

        // Exactly 366 days is the boundary the cap allows.
        val widest = shiftLocalDate("2026-07-01", -365)
        val allowed = run(
            exec, "get_nutrition_report",
            buildJsonObject {
                put("start_date", widest); put("end_date", "2026-07-01")
            }.toString(),
        )
        assertFalse(allowed.isError)
        assertEquals("No meals or water logged between $widest and 2026-07-01.", allowed.contentText)
    }

    @Test
    fun `summary keeps a water-only day instead of reporting the range empty`() = runTest {
        val store = repo()
        store.logWater(500, isoA, "")
        val exec = executor(store, widgetsEnabled = true)
        val r = run(
            exec, "get_nutrition_report",
            buildJsonObject {
                put("start_date", "2026-07-01")
                put("end_date", "2026-07-07")
            }.toString(),
        )

        assertFalse(r.isError)
        assertTrue(r.contentText.startsWith("## $dateA (water only)"))
        assertFalse(r.contentText.contains("No meals or water logged"))
        assertNotNull(r.structuredContent)
        assertEquals(BundledWidgetUris.SUMMARY_WIDGET_URI, r.widgetUri)
    }

    @Test
    fun `summary with data renders per-day sections and wiring`() = runTest {
        val store = repo()
        store.setGoals { it.copy(dailyCalories = 2000.0, dailyProteinG = 100.0) }
        store.logMeal(
            NutritionRepository.MealFields(
                description = "Oat porridge",
                mealType = "breakfast",
                calories = 500.0,
                proteinG = 30.0,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            isoA, "",
        )
        val exec = executor(store, widgetsEnabled = true)
        val r = run(
            exec, "get_nutrition_report",
            buildJsonObject {
                put("start_date", "2026-07-01"); put(
                "end_date",
                "2026-07-07"
            )
            }.toString(),
        )
        assertFalse(r.isError)
        assertTrue(r.contentText.startsWith("## $dateA (1 meal)\n"))
        assertTrue(r.contentText.contains("Calories: 500 / 2000 kcal"))
        assertTrue(
            r.contentText.contains(
                "(Daily averages are per logged day: 1 of the 7 days in range recorded an entry, " +
                    "and a day with no entry is skipped rather than counted as zero.",
            )
        )
        assertEquals(BundledWidgetUris.SUMMARY_WIDGET_URI, r.widgetUri)
        assertNotNull(r.structuredContent)
    }

    @Test
    fun `goal_progress without goals or weight pins all three sections`() = runTest {
        val exec = executor(repo())
        val r = run(exec, "get_goal_progress", buildJsonObject { put("date", dateA) }.toString())
        assertFalse(r.isError)
        assertEquals(
            "Goal progress for $dateA:\n" +
                "Water: 0 ml" +
                "\n\nNo weight logged yet; log one with log_measurement (metric=weight)." +
                "\n\nNo nutrition goals set: use the set_nutrition_goals tool to track progress against daily targets.",
            r.contentText,
        )
    }

    @Test
    fun `goal_progress with a latest weight appends the weight line`() = runTest {
        val store = repo()
        store.logWeight(75_000.0, isoA, "")
        val exec = executor(store)
        val r = run(exec, "get_goal_progress", buildJsonObject { put("date", dateA) }.toString())
        assertTrue(r.contentText.contains("\n\nLatest weight: 75 kg (logged $isoA)"))
    }

    @Test
    fun `report details and body composition route their widgets`() = runTest {
        val store = repo()
        val exec = executor(store, widgetsEnabled = true)

        val trends = run(exec, "get_nutrition_report", buildJsonObject { put("detail", "trends") }.toString())
        assertFalse(trends.isError)
        assertTrue(trends.contentText.isNotBlank())
        assertEquals(BundledWidgetUris.TRENDS_WIDGET_URI, trends.widgetUri)
        assertNotNull(trends.structuredContent)

        val patterns = run(exec, "get_nutrition_report", buildJsonObject { put("detail", "patterns") }.toString())
        assertFalse(patterns.isError)
        assertTrue(patterns.contentText.isNotBlank())
        assertNull(patterns.widgetUri)

        // The weight trend card moved onto get_body_composition with the series.
        store.logWeight(75_000.0, isoA, "")
        val body = run(
            exec, "get_body_composition",
            buildJsonObject { put("days", 7); put("end_date", dateA) }.toString(),
        )
        assertFalse(body.isError)
        assertTrue(body.contentText.isNotBlank())
        assertEquals(BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI, body.widgetUri)
        assertNotNull(body.structuredContent)
    }

    @Test
    fun `report rejects an unknown detail and an over-long range`() = runTest {
        val exec = executor(repo())
        val detail = run(exec, "get_nutrition_report", """{"detail":"vibes"}""")
        assertTrue(detail.isError)
        assertToolError(
            "Invalid detail: vibes (expected summary, trends, patterns)",
            detail.contentText,
        )
        val tooWide = run(
            exec, "get_nutrition_report",
            buildJsonObject { put("start_date", "2025-01-01"); put("end_date", "2026-07-01") }.toString(),
        )
        assertTrue(tooWide.isError)
        assertToolError("date range too large (max 366 days)", tooWide.contentText)
    }

    @Test
    fun `get_day pins the single-day recap`() = runTest {
        val store = repo()
        store.setGoals { it.copy(dailyCalories = 2000.0, dailyWaterMl = 2000) }
        val mealId = store.logMeal(
            NutritionRepository.MealFields(
                description = "Oat porridge",
                mealType = "breakfast",
                calories = 500.0,
                proteinG = 30.0,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            isoA, "",
        ).meal.id
        val waterId = store.logWater(250, isoA, "").entry.id
        store.logWeight(75_000.0, isoA, "")
        val exec = executor(store, widgetsEnabled = true)

        val r = run(exec, "get_day", buildJsonObject { put("date", dateA) }.toString())
        val clock = NutritionFormats.formatTime(Instant.parse(isoA), ZoneId.systemDefault())
        assertFalse(r.contentText, r.isError)
        assertTrue(r.contentText.startsWith("Day recap for $dateA:"))
        assertTrue(
            r.contentText,
            r.contentText.contains("  - $clock breakfast: Oat porridge · 500 kcal · P 30g [id: $mealId]"),
        )
        assertTrue(r.contentText.contains("Water total: 250 ml / 2000 ml goal"))
        assertTrue(r.contentText.contains("  - 250 ml at $clock [id: $waterId]"))
        assertTrue(r.contentText.contains("Calories: 500 / 2000 kcal"))
        assertTrue(r.contentText.contains("Latest weight: 75 kg (logged $dateA)"))
        // The recap also renders the day's progress card: the payload is the same
        // goal-progress shape get_goal_progress emits.
        assertEquals(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, r.widgetUri)
        val payload = r.structuredContent
        assertNotNull(payload)
        assertEquals(dateA, payload!!["date"]!!.jsonPrimitive.content)
        assertEquals(1, payload["meal_count"]!!.jsonPrimitive.int)
        assertEquals(1, payload["water_entries"]!!.jsonPrimitive.int)
        assertEquals(250, payload["totals"]!!.jsonObject["water_ml"]!!.jsonPrimitive.int)
        assertEquals(500.0, payload["totals"]!!.jsonObject["calories"]!!.jsonPrimitive.double, 0.0)
        assertEquals(2000.0, payload["goals"]!!.jsonObject["calories"]!!.jsonPrimitive.double, 0.0)
        // A day without logs still recaps the empty state and the target.
        val empty = run(exec, "get_day", buildJsonObject { put("date", "2026-07-20") }.toString())
        assertTrue(empty.contentText, empty.contentText.contains("Meals: none logged."))
        assertTrue(empty.contentText, empty.contentText.contains("Water: none logged."))
    }

    @Test
    fun `get_day strips its card when widgets are off`() = runTest {
        val store = repo()
        store.logWater(250, isoA, "")
        val r = run(
            executor(store, widgetsEnabled = false),
            "get_day",
            buildJsonObject { put("date", dateA) }.toString(),
        )
        assertFalse(r.isError)
        assertNull(r.widgetUri)
    }

    @Test
    fun `set_nutrition_goals widens to the weight goal and reads back when called empty`() = runTest {
        val store = repo()
        val exec = executor(store)

        // An empty call is the read arm now that get_nutrition_goals is gone.
        val read = run(exec, "set_nutrition_goals", "{}")
        assertFalse(read.isError)
        assertEquals(
            "No nutrition goals set. Use set_nutrition_goals to define daily targets.",
            read.contentText,
        )

        val set = run(
            exec,
            "set_nutrition_goals",
            buildJsonObject {
                put("target_weight", 160.0)
                put("target_weight_unit", "lb")
                put("weekly_weight_change", -0.5)
                put("target_date", "2027-01-01")
                put("daily_sugar_g", 25)
                put("hard_limits", buildJsonArray { add(JsonPrimitive("sugar")) })
            }.toString(),
        )
        assertFalse(set.contentText, set.isError)
        assertEquals(72_575.0, store.goals.value.targetWeightG!!, 0.0)
        assertEquals(-0.5, store.goals.value.weeklyWeightChangeKg!!, 0.0)
        assertEquals("2027-01-01", store.goals.value.targetDateIso)
        // Case-insensitive hard limits: "sugar" is accepted as SUGAR.
        assertEquals(listOf(GoalLimit.SUGAR), store.goals.value.hardCeilings)

        val cleared = run(
            exec,
            "set_nutrition_goals",
            """{"target_weight":null,"weekly_weight_change":null,"target_date":null}""",
        )
        assertFalse(cleared.contentText, cleared.isError)
        assertNull(store.goals.value.targetWeightG)
        assertNull(store.goals.value.weeklyWeightChangeKg)
        assertNull(store.goals.value.targetDateIso)

        val tooFast = run(exec, "set_nutrition_goals", """{"weekly_weight_change":3}""")
        assertTrue(tooFast.isError)
        assertToolError(
            "weekly_weight_change out of range (±2 kg/week): 3",
            tooFast.contentText,
        )
        val tooHeavy = run(
            exec, "set_nutrition_goals", """{"target_weight":900,"target_weight_unit":"kg"}""",
        )
        assertTrue(tooHeavy.isError)
        assertToolError(
            "target_weight must be between 20 and 500 kg: 900 kg",
            tooHeavy.contentText,
        )
    }

    @Test
    fun `report defaults to a seven-day summary window`() = runTest {
        val store = repo()
        store.logMeal(
            NutritionRepository.MealFields(
                description = "Soup",
                mealType = "lunch",
                calories = 300.0,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            isoA, "",
        )
        val exec = executor(store)
        val end = "2026-07-07"
        val r = run(exec, "get_nutrition_report", buildJsonObject { put("end_date", end) }.toString())
        assertFalse(r.contentText, r.isError)
        assertNotNull(r.structuredContent)
        val payload = r.structuredContent!!.jsonObject
        assertEquals("2026-07-01", payload["start_date"]!!.jsonPrimitive.content)
        assertEquals("2026-07-07", payload["end_date"]!!.jsonPrimitive.content)
        assertEquals(1, payload["logged_days"]!!.jsonPrimitive.int)
    }

    @Test
    fun `set_nutrition_goals rejects an unknown hard limit`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(
            exec, "set_nutrition_goals",
            buildJsonObject {
                put("daily_calories", 2000)
                put("hard_limits", buildJsonArray { add(JsonPrimitive("SUGAR_ISH")) })
            }.toString(),
        )
        assertTrue(r.isError)
        assertToolError(
            "Invalid hard_limits value: SUGAR_ISH (expected CALORIES, SUGAR, CAFFEINE, SODIUM)",
            r.contentText,
        )
        // The rejected call wrote nothing: the goals and default calorie ceiling are unchanged.
        assertEquals(listOf(GoalLimit.CALORIES), store.goals.value.hardCeilings)
        assertNull(store.goals.value.dailyCalories)
    }

    @Test
    fun `set_nutrition_goals applies known hard limits and null clears them`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(
            exec, "set_nutrition_goals",
            buildJsonObject {
                put("daily_sugar_g", 25)
                put("hard_limits", buildJsonArray { add(JsonPrimitive("SUGAR")) })
            }.toString(),
        )
        assertEquals(listOf(GoalLimit.SUGAR), store.goals.value.hardCeilings)
        // An absent hard_limits leaves them alone; an explicit null clears every ceiling.
        run(exec, "set_nutrition_goals", buildJsonObject { put("daily_sugar_g", 30) }.toString())
        assertEquals(listOf(GoalLimit.SUGAR), store.goals.value.hardCeilings)
        run(exec, "set_nutrition_goals", buildJsonObject { put("hard_limits", JsonNull) }.toString())
        assertTrue(store.goals.value.hardCeilings.isEmpty())
    }

    @Test
    fun `search_food rejects an out-of-range limit`() = runTest {
        val exec = executor(repo())
        val r = run(
            exec, "search_food",
            buildJsonObject { put("query", "greek yogurt"); put("limit", 11) }.toString(),
        )
        assertTrue(r.isError)
        assertToolError("limit out of range (1..10): 11", r.contentText)
    }

    @Test
    fun `the retired start_meal_import tool is gone and its hint now lives in bulk_import_meals`() =
        runTest {
            val exec = executor(repo())
            assertFalse(exec.registry.handles("start_meal_import"))
            val description = exec.registry.defs()
                .single { it.function.name == "bulk_import_meals" }
                .function.description
            assertTrue(
                description.contains(
                    "this app's CSV importer lives in $BACKUP_NAV_HINT: open it and pick the export " +
                        "file from MyFitnessPal, Cronometer, Lose It! or MacroFactor"
                )
            )
            assertTrue(description.contains("for meals the user confirms in conversation, use log_meals instead"))
            assertFalse(description.contains("Prefer this over calling log_meal"))
        }

    @Test
    fun `export_all_data description promises the older-export purge`() = runTest {
        val exec = executor(repo())
        val description = exec.registry.defs()
            .single { it.function.name == "export_all_data" }
            .function.description
        assertTrue(
            description.contains(
                "After a successful export the app deletes older tool-generated frank-export-*.fbk files, keeping only the newest."
            )
        )
    }

    @Test
    fun `export_all_data rejects a non-string password`() = runTest {
        val exec = executor(repo())
        val numeric = run(exec, "export_all_data", """{"password":12345678}""")
        assertTrue(numeric.isError)
        assertToolError(
            "password must be a JSON string of at least $MIN_BACKUP_PASSWORD_CHARS characters",
            numeric.contentText,
        )
        val boolean = run(exec, "export_all_data", """{"password":true}""")
        assertTrue(boolean.isError)
        assertTrue(boolean.contentText.startsWith(ToolSchemas.ERROR_PREFIX + "password must be a JSON string"))
    }

    @Test
    fun `export_all_data writes a uniquely named zip and pins the report text`() = runTest {
        val store = repo()
        store.logMeal(
            NutritionRepository.MealFields(
                description = "Soup",
                mealType = "lunch",
                calories = 300.0,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                sodiumMg = null,
                notes = null,
            ),
            isoA, "",
        )
        store.logWater(250, isoA, "")
        store.logWeight(75_000.0, isoA, "")
        val dir = tmp.newFolder()
        widgets = RecordingWidgets(false)
        val exec = NutritionToolExecutor(
            repo = store,
            widgets = widgets,
            exportDir = dir,
            writeFullExportZip = { target, _ ->
                target.writeBytes("stub-zip-bytes".toByteArray())
                FullExportStats()
            },
        )

        val r = run(exec, "export_all_data", exportArgs())
        assertFalse(r.isError)
        val written = dir.listFiles()!!.single()
        // Unique per export: concurrent exports cannot interleave and old ShareWidget
        // cards keep resolving to the backup their message describes.
        assertTrue(written.name.matches(Regex("frank-export-\\d+\\.fbk")))
        // Widgets off means no card — the Share-button sentence must be absent.
        assertEquals(
            "Exported 1 meals, 1 water entries and 1 weight entries, plus the health profile, chats, household, personas and settings, to ${written.name}" +
                ". To move to another phone, share the file and restore it there using the same password ($BACKUP_NAV_HINT → Restore → From a backup file)." +
                " Saved on this device at ${written.absolutePath} (temporary cache; share it before it is cleared).",
            r.contentText,
        )
        assertFalse(r.contentText.contains("Share button"))
        assertTrue(written.exists())
        assertTrue(written.length() > 0)
    }

    @Test
    fun `export_all_data carries the share widget with the file payload`() = runTest {
        val dir = tmp.newFolder()
        widgets = RecordingWidgets(true)
        val exec = NutritionToolExecutor(
            repo = repo(),
            widgets = widgets,
            exportDir = dir,
            writeFullExportZip = { target, _ ->
                target.writeBytes("stub-zip-bytes".toByteArray())
                FullExportStats()
            },
        )

        val r = run(exec, "export_all_data", exportArgs())
        assertFalse(r.isError)
        assertEquals(BundledWidgetUris.SHARE_WIDGET_URI, r.widgetUri)
        // Widgets on means the card exists — the Share-button sentence is present.
        assertTrue(r.contentText.contains("Tell the user to tap the Share button on the card below"))
        val payload = r.structuredContent
        assertNotNull(payload)
        val name = payload!!["name"]!!.jsonPrimitive.content
        assertTrue(name.matches(Regex("frank-export-\\d+\\.fbk")))
        assertEquals(File(dir, name).absolutePath, payload["path"]!!.jsonPrimitive.content)
    }

    @Test
    fun `export_all_data purges older tool exports but never the UI export`() = runTest {
        val dir = tmp.newFolder()
        val stale = File(dir, "frank-export-111.fbk").apply { writeBytes("stale".toByteArray()) }
        val ui = File(dir, "frank-export.fbk").apply { writeBytes("ui".toByteArray()) }
        widgets = RecordingWidgets(false)
        val exec = NutritionToolExecutor(
            repo = repo(),
            widgets = widgets,
            exportDir = dir,
            writeFullExportZip = { target, _ ->
                target.writeBytes("stub-zip-bytes".toByteArray())
                FullExportStats()
            },
        )

        val r = run(exec, "export_all_data", exportArgs())
        assertFalse(r.isError)
        assertFalse("stale tool export is purged", stale.exists())
        assertTrue("the UI's frank-export.fbk is not ours to purge", ui.exists())
        assertEquals(
            setOf("frank-export.fbk") + dir.listFiles()!!.single { it != ui }.name,
            dir.listFiles()!!.map { it.name }.toSet()
        )
    }
    /** Every failure tool result leaves the dispatch funnel with
     *  [ToolSchemas.ERROR_PREFIX]; pin the message itself, not a copy of the prefix. */
    private fun assertToolError(expected: String, actual: String) {
        assertTrue("was: " + actual, actual.startsWith(ToolSchemas.ERROR_PREFIX))
        assertEquals(expected, actual.removePrefix(ToolSchemas.ERROR_PREFIX))
    }
}
