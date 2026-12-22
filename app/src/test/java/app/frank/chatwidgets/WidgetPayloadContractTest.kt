package app.frank.chatwidgets

import app.frank.backup.FullExportStats
import app.frank.chatvm.CompositeToolExecutor
import app.frank.chatvm.ToolResultData
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.HouseholdRepository
import app.frank.household.HouseholdToolExecutor
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionToolExecutor
import app.frank.nutrition.WidgetsDisplayPort
import app.frank.nutrition.TestRepos
import app.frank.widgetpayload.GoalProgressPayload
import app.frank.widgetpayload.MealLoggedPayload
import app.frank.widgetpayload.NutritionHeroPayload
import app.frank.widgetpayload.SharePayload
import app.frank.widgetpayload.ShoppingListPayload
import app.frank.widgetpayload.SummaryPayload
import app.frank.widgetpayload.TrendsPayload
import app.frank.widgetpayload.WIDGET_RANGES
import app.frank.widgetpayload.WeightTrendsPayload
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/**
 * Producer→consumer contracts for the chat-widget payloads.
 *
 * Every payload here is produced by running the REAL tool through
 * [CompositeToolExecutor] (the same dispatch path chat uses) and then decoded
 * with [parseWidgetPayload], the same call the widget composables make. A
 * producer field rename or a fixture-shaped drift fails here instead of
 * silently rendering an empty card.
 *
 * Data is seeded through the tools themselves, never through repository
 * internals, so the payload describes exactly what a model-driven chat turn
 * would have written.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetPayloadContractTest {

    private class Harness(
        val tools: CompositeToolExecutor,
        val exportDir: File,
        val nutritionRepo: NutritionRepository,
    )

    private val widgets = object : WidgetsDisplayPort {
        override fun isEnabled(): Boolean = true
        override fun setEnabled(on: Boolean) {}
    }

    private fun newDir(prefix: String): File =
        File.createTempFile(prefix + "-dir", "test").apply { delete(); mkdirs() }

    private fun harness(): Harness {
        val exportDir = newDir("exp")
        val householdRepo = HouseholdRepository(TestStores.household(TestDb.forDir(newDir("hh"))))
        // Water tracking on: the contract suite seeds water through log_water,
        // which refuses while the user toggle is off.
        val nutritionRepo = TestRepos.nutrition()
            .apply { updateSettings { it.copy(waterTrackingEnabled = true) } }
        val nutrition = NutritionToolExecutor(
            repo = nutritionRepo,
            widgets = widgets,
            exportDir = exportDir,
            // A real byte lands on disk: SharePayload.path must resolve for a card
            // that is still on screen after the turn ends.
            writeFullExportZip = { file, _ ->
                file.writeText("fake encrypted backup")
                FullExportStats()
            },
        )
        return Harness(
            tools = CompositeToolExecutor(
                nutrition = nutrition,
                nutritionRegistry = nutrition.registry,
                householdProvider = { HouseholdToolExecutor(householdRepo) },
            ),
            exportDir = exportDir,
            nutritionRepo = nutritionRepo,
        )
    }

    private data class MealRow(
        val description: String,
        val mealType: String = "lunch",
        val calories: Double? = null,
        val date: LocalDate? = null,
    )

    private fun call(name: String, args: JsonObject) =
        ToolCall(id = "t1", function = FunctionCall(name, args.toString()))

    private suspend fun CompositeToolExecutor.ok(name: String, args: JsonObject): ToolResultData {
        val res = execute(call(name, args))
        assertFalse(res.contentText, res.isError)
        return res
    }

    private fun ToolResultData.structuredJson(): String {
        assertNotNull("no structured content; text was: $contentText", structuredContent)
        return structuredContent!!.toString()
    }

    private inline fun <reified T> parsed(json: String): T {
        val value = parseWidgetPayload<T>(json)
        assertNotNull("payload did not parse: $json", value)
        return value!!
    }

    private suspend fun CompositeToolExecutor.logMeals(vararg rows: MealRow): ToolResultData =
        ok(
            "log_meals",
            buildJsonObject {
                putJsonArray("meals") {
                    rows.forEach { row ->
                        add(
                            buildJsonObject {
                                put("description", row.description)
                                put("meal_type", row.mealType)
                                row.calories?.let { put("calories", it) }
                                row.date?.let { put("logged_at", it.toString()) }
                            },
                        )
                    }
                }
            },
        )

    private suspend fun CompositeToolExecutor.seedGoals() {
        ok(
            "set_nutrition_goals",
            buildJsonObject {
                put("daily_calories", 2000.0)
                put("daily_protein_g", 120.0)
                put("daily_water_ml", 2000.0)
            },
        )
    }

    @Test
    fun `get_goal_progress summary payload matches GoalProgressPayload`() = runTest {
        val h = harness()
        h.tools.seedGoals()
        h.tools.logMeals(MealRow("Oatmeal bowl", calories = 420.0, date = TODAY))

        val payload = parsed<GoalProgressPayload>(
            h.tools.ok("get_goal_progress", buildJsonObject { put("view", "summary") })
                .structuredJson(),
        )

        assertNotNull(payload.date)
        assertEquals(1, payload.mealCount)
        assertNotNull(payload.goals?.calories)
        assertNotNull(payload.totals?.calories)
        assertEquals(420.0, payload.totals!!.calories!!, 0.001)
    }

    @Test
    fun `get_goal_progress hero payload matches NutritionHeroPayload`() = runTest {
        val h = harness()
        h.tools.seedGoals()
        h.tools.logMeals(MealRow("Lentil soup", calories = 380.0, date = TODAY))

        val payload = parsed<NutritionHeroPayload>(
            h.tools.ok("get_goal_progress", buildJsonObject { put("view", "hero") })
                .structuredJson(),
        )

        assertEquals(1, payload.mealCount)
        assertNotNull(payload.totals?.calories)
        assertNotNull(payload.goals?.calories)
    }

    @Test
    fun `get_nutrition_report summary payload matches SummaryPayload`() = runTest {
        val h = harness()
        val yesterday = TODAY.minusDays(1)
        h.tools.logMeals(MealRow("Yesterday oats", calories = 800.0, date = yesterday))
        // A meal without calories: its day must carry a null calorie value, never a
        // fabricated zero (the widget's empty-vs-zero rule depends on it).
        h.tools.logMeals(MealRow("Today salad", date = TODAY))

        val payload = parsed<SummaryPayload>(
            h.tools.ok(
                "get_nutrition_report",
                buildJsonObject {
                    put("detail", "summary")
                    put("start_date", yesterday.toString())
                    put("end_date", TODAY.toString())
                },
            ).structuredJson(),
        )

        assertEquals(yesterday.toString(), payload.startDate)
        assertEquals(TODAY.toString(), payload.endDate)
        assertTrue(payload.days.isNotEmpty())
        assertTrue(payload.days.all { it.date.isNotBlank() })
        val byDate = payload.days.associateBy { it.date }
        assertEquals(800.0, byDate[yesterday.toString()]!!.calories!!, 0.001)
        assertNull(byDate[TODAY.toString()]!!.calories)
    }

    @Test
    fun `get_nutrition_report trends payload matches TrendsPayload`() = runTest {
        val h = harness()
        h.tools.logMeals(MealRow("Range oats", calories = 650.0, date = TODAY))

        // A 60-day requested window: the card only offers 7/14/30, so the producer
        // must cap default_range while keeping the full window in days.
        val payload = parsed<TrendsPayload>(
            h.tools.ok(
                "get_nutrition_report",
                buildJsonObject {
                    put("detail", "trends")
                    put("start_date", TODAY.minusDays(59).toString())
                    put("end_date", TODAY.toString())
                },
            ).structuredJson(),
        )

        assertEquals(TODAY.toString(), payload.endDate)
        assertTrue(payload.days.isNotEmpty())
        assertTrue(payload.defaultRange in WIDGET_RANGES)
        assertEquals(30, payload.defaultRange)
    }

    @Test
    fun `log_meals single and batch payloads match MealLoggedPayload`() = runTest {
        val h = harness()
        val single = parsed<MealLoggedPayload>(
            h.tools.logMeals(
                MealRow("Grilled chicken salad", mealType = "lunch", calories = 520.0, date = TODAY),
            ).structuredJson(),
        )

        assertEquals("logged", single.action)
        assertEquals(TODAY.toString(), single.date)
        assertEquals("Grilled chicken salad", single.loggedMeal?.description)
        assertEquals(520.0, single.loggedMeal?.calories!!, 0.001)
        // A one-row call keeps the singular confirmation shape (no batch count > 1).
        assertEquals(1, single.loggedCount)

        val batch = parsed<MealLoggedPayload>(
            h.tools.logMeals(
                MealRow("Oatmeal bowl", mealType = "breakfast", calories = 300.0, date = TODAY),
                MealRow("Lentil soup", mealType = "dinner", calories = 400.0, date = TODAY),
            ).structuredJson(),
        )

        assertEquals("logged", batch.action)
        assertEquals(TODAY.toString(), batch.date)
        assertEquals(2, batch.loggedCount)
        assertNotNull(batch.addedKcal)
        assertEquals(700.0, batch.addedKcal!!, 0.001)
    }

    @Test
    fun `get_body_composition weight payload matches WeightTrendsPayload`() = runTest {
        val h = harness()
        h.tools.ok(
            "log_measurement",
            buildJsonObject {
                put("metric", "weight")
                put("value", 80.4)
                put("unit", "kg")
                put("logged_at", TODAY.minusDays(3).toString())
            },
        )
        h.tools.ok(
            "log_measurement",
            buildJsonObject {
                put("metric", "weight")
                put("value", 79.2)
                put("unit", "kg")
                put("logged_at", TODAY.toString())
            },
        )

        val payload = parsed<WeightTrendsPayload>(
            h.tools.ok("get_body_composition", buildJsonObject { put("days", 14) })
                .structuredJson(),
        )

        assertNotNull(payload.unit)
        assertTrue(payload.days.isNotEmpty())
        assertTrue(payload.defaultRange in WIDGET_RANGES)
        assertEquals(14, payload.defaultRange)
    }

    @Test
    fun `get_day payload matches GoalProgressPayload`() = runTest {
        val h = harness()
        h.tools.seedGoals()
        h.tools.logMeals(MealRow("Oatmeal bowl", calories = 420.0, date = TODAY))
        h.tools.ok(
            "log_water",
            buildJsonObject {
                putJsonArray("entries") {
                    add(buildJsonObject { put("amount_ml", 300); put("logged_at", TODAY.toString()) })
                }
            },
        )

        val payload = parsed<GoalProgressPayload>(
            h.tools.ok("get_day", buildJsonObject { put("date", TODAY.toString()) })
                .structuredJson(),
        )

        assertEquals(TODAY.toString(), payload.date)
        assertEquals(1, payload.mealCount)
        assertEquals(1, payload.waterEntries)
        assertEquals(420.0, payload.totals!!.calories!!, 0.001)
        assertEquals(300, payload.totals!!.waterMl)
        assertNotNull(payload.weight)
    }

    @Test
    fun `log_water payload matches NutritionHeroPayload`() = runTest {
        val h = harness()
        h.tools.seedGoals()

        val payload = parsed<NutritionHeroPayload>(
            h.tools.ok(
                "log_water",
                buildJsonObject {
                    putJsonArray("entries") {
                        add(buildJsonObject { put("amount_ml", 250); put("logged_at", TODAY.toString()) })
                    }
                },
            ).structuredJson(),
        )

        assertEquals(TODAY.toString(), payload.date)
        assertEquals(1, payload.waterEntries)
        assertEquals(0, payload.mealCount)
        assertEquals(250, payload.totals!!.waterMl)
        assertEquals(2000, payload.goals!!.waterMl)
    }

    @Test
    fun `log_measurement weight payload matches WeightTrendsPayload`() = runTest {
        val h = harness()

        val payload = parsed<WeightTrendsPayload>(
            h.tools.ok(
                "log_measurement",
                buildJsonObject {
                    put("metric", "weight")
                    put("value", 80.4)
                    put("unit", "kg")
                    put("logged_at", TODAY.toString())
                },
            ).structuredJson(),
        )

        assertEquals("kg", payload.unit)
        assertEquals(30, payload.defaultRange)
        val day = payload.days.single()
        assertEquals(TODAY.toString(), day.date)
        assertEquals(80.4, day.weight, 0.001)
    }

    @Test
    fun `weight payloads carry the precision they were produced at`() = runTest {
        val h = harness()
        h.nutritionRepo.updateSettings { it.copy(weightPrecision = 0.05) }
        h.tools.ok(
            "log_measurement",
            buildJsonObject {
                put("metric", "weight")
                put("value", 80.45)
                put("unit", "kg")
                put("logged_at", TODAY.toString())
            },
        )

        // The 0.05 kg setting reaches both weight cards, and the finer reading
        // survives: a stored card renders it without a 0.1 pre-round, like the live
        // card that copies the same setting.
        val trends = parsed<WeightTrendsPayload>(
            h.tools.ok("get_body_composition", buildJsonObject { put("days", 7) })
                .structuredJson(),
        )
        assertEquals(0.05, trends.precision!!, 0.0)
        assertEquals(80.45, trends.days.single().weight, 1e-9)

        val day = parsed<GoalProgressPayload>(
            h.tools.ok("get_day", buildJsonObject { put("date", TODAY.toString()) })
                .structuredJson(),
        )
        assertEquals(0.05, day.weight!!.precision!!, 0.0)
        assertEquals(80.45, day.weight!!.current!!, 1e-9)
    }

    @Test
    fun `get_shopping_list payload matches ShoppingListPayload and lists active names only`() =
        runTest {
            val h = harness()
            val added = h.tools.ok(
                "add_shopping_item",
                buildJsonObject {
                    putJsonArray("items") {
                        add(buildJsonObject { put("name", "Milk") })
                        add(buildJsonObject { put("name", "Bread") })
                    }
                    put("reason", "weekly shop")
                },
            )
            val firstId = ITEM_ID.find(added.contentText)!!.groupValues[1]

            h.tools.ok(
                "set_shopping_item_purchased",
                buildJsonObject {
                    putJsonArray("item_ids") { add(firstId) }
                    put("purchased", true)
                    put("reason", "bought it")
                },
            )

            val payload = parsed<ShoppingListPayload>(
                h.tools.ok("get_shopping_list", buildJsonObject { })
                    .structuredJson(),
            )

            assertEquals(1, payload.activeCount)
            assertEquals(1, payload.names.size)
            assertTrue(payload.names.none { it.contains("Milk", ignoreCase = true) })
            assertTrue(payload.names.single().contains("Bread", ignoreCase = true))
        }

    @Test
    fun `export_all_data payload matches SharePayload`() = runTest {
        val h = harness()

        val payload = parsed<SharePayload>(
            h.tools.ok(
                "export_all_data",
                buildJsonObject { put("password", "correct-horse") },
            ).structuredJson(),
        )

        assertTrue(payload.name.isNotBlank())
        assertTrue(payload.path.isNotBlank())
        assertTrue("share file does not exist: " + payload.path, File(payload.path).isFile)
        assertEquals(h.exportDir.canonicalPath, File(payload.path).parentFile!!.canonicalPath)
    }

    private companion object {
        val TODAY: LocalDate = LocalDate.now()
        val ITEM_ID = Regex("""\[item: ([^\]]+)]""")
    }
}
