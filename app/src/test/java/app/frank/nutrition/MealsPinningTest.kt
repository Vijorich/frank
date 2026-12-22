package app.frank.nutrition

import app.frank.chatvm.ToolResultData
import app.frank.chatwidgets.BundledWidgetUris
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.tools.ToolConfirmationGate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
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
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class MealsPinningTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repo(): NutritionRepository = nutritionRepoForTest()

    private fun executor(store: NutritionRepository) = nutritionExecutorForTest(
        repo = store,
        exportDir = tmp.newFolder(),
    )

    private suspend fun run(
        exec: NutritionToolExecutor,
        name: String,
        args: String = "{}"
    ): ToolResultData = runNutritionTool(exec, name, args)

    private val isoA = "2026-07-01T08:00:00Z"
    private val dateA = dateInTz(Instant.parse(isoA), ZoneId.systemDefault())

    private fun logMealArgs(
        description: String = "Oat porridge",
        mealType: String = "breakfast",
        calories: Double? = null,
        proteinG: Double? = null,
        carbsG: Double? = null,
        fatG: Double? = null,
        fiberG: Double? = null,
        sugarG: Double? = null,
        loggedAt: String = isoA,
    ): String = batchArgs(
        mealJson(
            description,
            mealType,
            calories,
            proteinG,
            carbsG,
            fatG,
            fiberG,
            sugarG,
            loggedAt,
        )
    )

    private fun formatMealBlock(id: String, calories: Int?, macros: List<String>): String {
        val lines =
            mutableListOf("ID: $id", "Time: $isoA", "Type: breakfast", "Description: Oat porridge")
        calories?.let { lines += "Calories: $it" }
        lines += macros
        return lines.joinToString("\n")
    }

    private fun widgetsExecutor(store: NutritionRepository) = nutritionExecutorForTest(
        repo = store,
        exportDir = tmp.newFolder(),
        widgets = object : WidgetsDisplayPort {
            override fun isEnabled(): Boolean = true
            override fun setEnabled(on: Boolean) {}
        },
    )

    private fun mealJson(
        description: String = "Oat porridge",
        mealType: String = "breakfast",
        calories: Double? = null,
        proteinG: Double? = null,
        carbsG: Double? = null,
        fatG: Double? = null,
        fiberG: Double? = null,
        sugarG: Double? = null,
        loggedAt: String = isoA,
    ): String = buildJsonObject {
        put("description", description)
        put("meal_type", mealType)
        calories?.let { put("calories", it) }
        proteinG?.let { put("protein_g", it) }
        carbsG?.let { put("carbs_g", it) }
        fatG?.let { put("fat_g", it) }
        fiberG?.let { put("fiber_g", it) }
        sugarG?.let { put("sugar_g", it) }
        put("logged_at", loggedAt)
    }.toString()

    private fun batchArgs(vararg meals: String): String = buildJsonObject {
        putJsonArray("meals") { meals.forEach { add(Json.parseToJsonElement(it)) } }
    }.toString()

    @Test
    fun `log_meals logs a confirmed batch with one progress section`() = runTest {
        val store = repo()
        store.setGoals { it.copy(dailyCalories = 2000.0, dailyProteinG = 100.0) }
        val exec = executor(store)
        val r = run(
            exec, "log_meals",
            batchArgs(
                mealJson(
                    calories = 400.0,
                    proteinG = 12.0,
                    carbsG = 60.0,
                    fatG = 8.0,
                    fiberG = 7.0,
                    sugarG = 6.0
                ),
                mealJson(
                    description = "Chicken salad",
                    mealType = "lunch",
                    calories = 600.0,
                    proteinG = 45.0,
                    carbsG = 20.0,
                    fatG = 30.0,
                    fiberG = 4.0,
                    sugarG = 3.0,
                    loggedAt = "2026-07-01T13:00:00Z"
                ),
            ),
        )
        assertFalse(r.isError)
        val meals = store.meals.value
        assertEquals(2, meals.size)
        val porridge = meals.first { it.description == "Oat porridge" }
        val salad = meals.first { it.description == "Chicken salad" }
        assertEquals(
            "Logged 2 meals:\n" + formatMeal(porridge) + "\n\n---\n\n" + formatMeal(salad) +
                "\n\nDaily progress ($dateA):\n" +
                "Calories: 1000 / 2000 kcal limit (50%, under)\n" +
                "Protein: 57 / 100g (57%, 43g to go)\n" +
                "Carbs: 80g\n" +
                "Fat: 38g\n" +
                "Fiber: 11g\n" +
                "Sugar: 9g\n" +
                "Water: 0 ml",
            r.contentText,
        )
        assertEquals(2, r.structuredContent?.get("logged_count")?.jsonPrimitive?.intOrNull)
        assertEquals(
            1000.0,
            r.structuredContent?.get("added_kcal")?.jsonPrimitive?.doubleOrNull ?: -1.0,
            0.001
        )
    }

    @Test
    fun `log_meals rejects the whole batch when one meal is invalid`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(
            exec, "log_meals",
            batchArgs(
                mealJson(),
                mealJson(description = "Cake", mealType = "snack", calories = 99_999.0),
            ),
        )
        assertTrue(r.isError)
        assertEquals("Error: meals[1]: calories out of range (0..10000): 99999", r.contentText)
        assertTrue(store.meals.value.isEmpty())
    }

    @Test
    fun `log_meals identical replay is idempotent for the whole batch`() = runTest {
        val store = repo()
        val exec = executor(store)
        val args = batchArgs(
            mealJson(calories = 500.0),
            mealJson(description = "Chicken salad", mealType = "lunch", calories = 600.0),
        )
        run(exec, "log_meals", args)
        val replay = run(exec, "log_meals", args)
        assertFalse(replay.isError)
        assertTrue(replay.contentText.startsWith("Logged 0 meals, 2 already logged (idempotent retry):"))
        assertEquals(2, store.meals.value.size)
    }

    @Test
    fun `log_meals emits one meal-logged widget when the batch shares a date`() = runTest {
        val store = repo()
        store.setGoals { it.copy(dailyCalories = 2000.0) }
        val exec = widgetsExecutor(store)
        val r = run(
            exec, "log_meals",
            batchArgs(
                mealJson(calories = 500.0),
                mealJson(description = "Chicken salad", mealType = "lunch", calories = 600.0),
            ),
        )
        assertFalse(r.isError)
        assertEquals(BundledWidgetUris.MEAL_LOGGED_WIDGET_URI, r.widgetUri)
        assertEquals(2, r.structuredContent?.get("logged_count")?.jsonPrimitive?.intOrNull)
    }

    @Test
    fun `log_meals spans dates and reports the last date plus a summary of the others`() = runTest {
        val store = repo()
        store.setGoals { it.copy(dailyCalories = 2000.0) }
        val exec = widgetsExecutor(store)
        val isoB = "2026-07-02T08:00:00Z"
        val dateB = dateInTz(Instant.parse(isoB), ZoneId.systemDefault())
        val r = run(
            exec, "log_meals",
            batchArgs(
                mealJson(calories = 500.0),
                mealJson(
                    description = "Chicken salad",
                    mealType = "lunch",
                    calories = 600.0,
                    loggedAt = isoB
                ),
            ),
        )
        assertFalse(r.isError)
        // Only the last affected date gets a full progress block; the rest are named
        // in one summary line instead of pasting a block per day.
        assertFalse(r.contentText.contains("Daily progress ($dateA)"))
        assertTrue(r.contentText.contains("Daily progress ($dateB)"))
        assertTrue(r.contentText.contains("1 other day updated: $dateA"))
        // The widget and payload describe that same last date, not the whole batch.
        assertEquals(BundledWidgetUris.MEAL_LOGGED_WIDGET_URI, r.widgetUri)
        val payload = r.structuredContent!!
        assertEquals(dateB, payload["date"]!!.jsonPrimitive.content)
        assertEquals(1, payload["logged_count"]!!.jsonPrimitive.intOrNull)
        assertEquals(
            "Chicken salad",
            payload["logged_meal"]!!.jsonObject["description"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `minimal single-row log without goals pins header, meal block and both advisory notes`() =
        runTest {
            val store = repo()
            val exec = executor(store)
            val r = run(exec, "log_meals", logMealArgs())
            assertFalse(r.isError)
            val id = store.meals.value.single().id
            assertEquals(
                "Logged 1 meal:\n" + formatMealBlock(id, null, emptyList()) +
                    "\n\nNo nutrition goals set: use the set_nutrition_goals tool to track progress against daily targets." +
                    "\n\n(Not recorded: fiber_g on $id; sugar_g on $id. A missing value is not a zero: it leaves the whole day " +
                    "out of that nutrient's totals, averages and goal line. Estimate the value from the ingredients (0 where " +
                    "the food genuinely has none) and fill it in with update_meal.)",
                r.contentText,
            )
        }

    @Test
    fun `full macro log with goals appends the daily progress section`() = runTest {
        val store = repo()
        store.setGoals { it.copy(dailyCalories = 2000.0, dailyProteinG = 100.0) }
        val exec = executor(store)
        val r = run(
            exec,
            "log_meals",
            logMealArgs(
                calories = 500.0,
                proteinG = 30.0,
                carbsG = 60.0,
                fatG = 20.0,
                fiberG = 4.0,
                sugarG = 2.0
            )
        )
        val id = store.meals.value.single().id
        assertEquals(
            "Logged 1 meal:\n" + formatMealBlock(
                id,
                500,
                listOf("Protein: 30g", "Carbs: 60g", "Fat: 20g", "Fiber: 4g", "Sugar: 2g")
            ) +
                "\n\nDaily progress ($dateA):\n" +
                "Calories: 500 / 2000 kcal limit (25%, under)\n" +
                "Protein: 30 / 100g (30%, 70g to go)\n" +
                "Carbs: 60g\n" +
                "Fat: 20g\n" +
                "Fiber: 4g\n" +
                "Sugar: 2g\n" +
                "Water: 0 ml",
            r.contentText,
        )
    }

    @Test
    fun `identical replay logs idempotently with a distinct header`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(exec, "log_meals", logMealArgs(calories = 500.0))
        val replay = run(exec, "log_meals", logMealArgs(calories = 500.0))
        assertTrue(
            replay.contentText.startsWith("Logged 0 meals, 1 already logged (idempotent retry):\n")
        )
        assertEquals(1, store.meals.value.size)
    }

    @Test
    fun `update_meal confirms and reports only changed fields`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(
            exec,
            "log_meals",
            logMealArgs(
                calories = 500.0,
                proteinG = 30.0,
                carbsG = 60.0,
                fatG = 20.0,
                fiberG = 4.0,
                sugarG = 2.0
            )
        )
        val id = store.meals.value.single().id
        val r = run(
            exec,
            "update_meal",
            buildJsonObject { put("id", id); put("calories", 550.0) }.toString()
        )
        assertFalse(r.isError)
        assertEquals(
            "Meal updated:\n" + formatMealBlock(
                id,
                550,
                listOf("Protein: 30g", "Carbs: 60g", "Fat: 20g", "Fiber: 4g", "Sugar: 2g")
            ) +
                "\n\nNo nutrition goals set: use the set_nutrition_goals tool to track progress against daily targets.",
            r.contentText,
        )
    }

    @Test
    fun `update_meal on unknown id errors`() = runTest {
        val exec = executor(repo())
        val r = run(
            exec,
            "update_meal",
            buildJsonObject { put("id", "nope"); put("calories", 100.0) }.toString()
        )
        assertTrue(r.isError)
        assertEquals("Error: Meal not found: nope", r.contentText)
    }

    @Test
    fun `update_meal notes are kept when absent and cleared only on explicit null`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(exec, "log_meals", logMealArgs())
        val id = store.meals.value.single().id

        run(exec, "update_meal", """{"id":"$id","notes":"with nuts"}""")
        assertEquals("with nuts", store.meals.value.single().notes)

        run(
            exec,
            "update_meal",
            buildJsonObject { put("id", id); put("calories", 550.0) }.toString()
        )
        assertEquals("with nuts", store.meals.value.single().notes)

        val cleared = run(exec, "update_meal", """{"id":"$id","notes":null}""")
        assertFalse(cleared.isError)
        assertNull(store.meals.value.single().notes)
    }

    @Test
    fun `update_meal rejects a non-string notes value instead of overwriting the note`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(exec, "log_meals", logMealArgs())
        val id = store.meals.value.single().id
        run(exec, "update_meal", """{"id":"$id","notes":"keep me"}""")

        val r = run(exec, "update_meal", """{"id":"$id","notes":123}""")
        assertTrue(r.isError)
        assertEquals("Error: notes must be a string", r.contentText)
        assertEquals("keep me", store.meals.value.single().notes)
    }

    @Test
    fun `update_meal preserves the derived idempotency key`() = runTest {
        val store = repo()
        val exec = executor(store)
        val created = run(
            exec,
            "log_meals",
            batchArgs(mealJson(description = "Oatmeal", calories = 300.0)),
        )
        assertFalse(created.isError)
        val originalKey = store.meals.value.single().idempotencyKey

        val updated = run(
            exec,
            "update_meal",
            buildJsonObject {
                put("id", store.meals.value.single().id)
                put("calories", 350.0)
            }.toString(),
        )
        assertFalse(updated.isError)

        assertEquals(originalKey, store.meals.value.single().idempotencyKey)
        assertEquals(1, store.meals.value.size)

        val replay = store.logMeal(
            NutritionRepository.MealFields(
                description = "Oatmeal", mealType = "breakfast", calories = 300.0,
                proteinG = null, carbsG = null, fatG = null, fiberG = null, sugarG = null,
                caffeineMg = null, notes = null,
            ),
            loggedAtIso = isoA,
            idempotencyKey = "",
        )
        assertTrue(replay.deduplicated)
        assertEquals(1, store.meals.value.size)
    }

    @Test
    fun `delete_meal confirms and errors on unknown id`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(exec, "log_meals", logMealArgs())
        val id = store.meals.value.single().id
        val refused = run(exec, "delete_meal", buildJsonObject { put("id", id) }.toString())
        assertTrue(refused.isError)
        assertEquals(
            "Error: Refused: deleting meal $id is destructive and requires the user's explicit confirmation. " +
                "Ask the user and wait for their next message; only then repeat this exact call with \"confirm\": true.",
            refused.contentText,
        )
        // A new user turn is what makes confirm:true admissible again.
        ToolConfirmationGate.onUserTurnStart()
        assertEquals(
            "Meal deleted (id: $id).",
            run(
                exec,
                "delete_meal",
                buildJsonObject { put("id", id); put("confirm", true) }.toString()
            ).contentText
        )
        val missingRequest = run(exec, "delete_meal", buildJsonObject { put("id", id) }.toString())
        assertTrue(missingRequest.isError)
        ToolConfirmationGate.onUserTurnStart()
        val missing = run(
            exec,
            "delete_meal",
            buildJsonObject { put("id", id); put("confirm", true) }.toString()
        )
        assertTrue(missing.isError)
        assertEquals("Error: Meal not found: $id", missing.contentText)
    }

    @Test
    fun `get_meals_by_date_range single day empty and populated states`() = runTest {
        val store = repo()
        val exec = executor(store)
        assertEquals(
            "No meals found between $dateA and $dateA.",
            run(
                exec,
                "get_meals_by_date_range",
                buildJsonObject { put("start_date", dateA); put("end_date", dateA) }.toString()
            ).contentText,
        )
        run(exec, "log_meals", logMealArgs(calories = 500.0))
        val id = store.meals.value.single().id
        assertEquals(
            "## $dateA (1 meal)\n\n" + formatMealBlock(id, 500, emptyList()),
            run(
                exec,
                "get_meals_by_date_range",
                buildJsonObject { put("start_date", dateA); put("end_date", dateA) }.toString()
            ).contentText,
        )
    }

    @Test
    fun `get_meals_by_date_range accepts a single bound as an open end`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(exec, "log_meals", logMealArgs(calories = 500.0))
        val id = store.meals.value.single().id
        val expected = "## $dateA (1 meal)\n\n" + formatMealBlock(id, 500, emptyList())

        // start_date alone runs from that day through today.
        assertEquals(
            expected,
            run(
                exec,
                "get_meals_by_date_range",
                buildJsonObject { put("start_date", dateA) }.toString()
            ).contentText,
        )
        // end_date alone runs from the earliest logged meal through that day.
        assertEquals(
            expected,
            run(
                exec,
                "get_meals_by_date_range",
                buildJsonObject { put("end_date", dateA) }.toString()
            ).contentText,
        )
        // A start bound after the meal's day runs to today and excludes it.
        val after = shiftLocalDate(dateA, 1)
        assertEquals(
            "No meals found between $after and ${todayInTz(store.zone())}.",
            run(
                exec,
                "get_meals_by_date_range",
                buildJsonObject { put("start_date", after) }.toString()
            ).contentText,
        )
    }

    @Test
    fun `get_meals_by_date_range rejects a span over 366 days`() = runTest {
        val exec = executor(repo())
        val tooWide = run(
            exec,
            "get_meals_by_date_range",
            buildJsonObject {
                put("start_date", "2025-01-01"); put("end_date", "2026-07-01")
            }.toString(),
        )
        assertTrue(tooWide.isError)
        assertEquals("Error: date range too large (max 366 days)", tooWide.contentText)

        // Exactly 366 days is the boundary the cap allows.
        val widest = shiftLocalDate("2026-07-01", -365)
        val allowed = run(
            exec,
            "get_meals_by_date_range",
            buildJsonObject {
                put("start_date", widest); put("end_date", "2026-07-01")
            }.toString(),
        )
        assertFalse(allowed.isError)
        assertEquals("No meals found between $widest and 2026-07-01.", allowed.contentText)
    }

    @Test
    fun `search_meals with no matches pins the coaching paragraph`() = runTest {
        val exec = executor(repo())
        val r = run(
            exec,
            "search_meals",
            buildJsonObject { putJsonArray("queries") { add("curry") } }.toString()
        )
        assertFalse(r.isError)
        assertEquals(
            "No past meals matching \"curry\" in the last 365 days. If logging from a photo, proceed with your own portion " +
                "assumptions, but with no past variations to draw on, you have MORE to ask about, not less. Interview the user " +
                "one question per message about the amount eaten and about ingredients the photo cannot show (oil, butter, sugar, " +
                "sauce, what a drink was made with) before calling log_meals.",
            r.contentText,
        )
    }

    @Test
    fun `get_meals_by_date_range defaults to today when both dates are omitted`() = runTest {
        val store = repo()
        val exec = executor(store)
        val today = todayInTz(store.zone())
        assertEquals(
            "No meals found between $today and $today.",
            run(exec, "get_meals_by_date_range", "{}").contentText,
        )
        val r = run(
            exec,
            "log_meals",
            batchArgs(
                buildJsonObject {
                    put("description", "Late lunch")
                    put("meal_type", "lunch")
                }.toString()
            ),
        )
        assertFalse(r.isError)
        assertEquals(today, dateInTz(Instant.parse(store.meals.value.single().loggedAtIso), store.zone()))
        assertEquals(
            "## $today (1 meal)\n\n" + formatMeal(store.meals.value.single()),
            run(exec, "get_meals_by_date_range", "{}").contentText,
        )
    }

    @Test
    fun `search_meals without queries lists the most frequently logged foods`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(
            exec, "log_meals",
            logMealArgs(description = "Oatmeal", calories = 350.0, proteinG = 20.0, loggedAt = "2026-07-01T08:00:00Z"),
        )
        run(
            exec, "log_meals",
            logMealArgs(description = "Oatmeal", calories = 370.0, proteinG = 22.0, loggedAt = "2026-07-03T08:00:00Z"),
        )
        run(
            exec, "log_meals",
            logMealArgs(
                description = "Chicken bowl",
                mealType = "lunch",
                calories = 600.0,
                loggedAt = "2026-07-02T13:00:00Z",
            ),
        )

        val r = run(exec, "search_meals", "{}")

        assertFalse(r.isError)
        assertTrue(r.contentText, r.contentText.startsWith("Frequently logged foods (2 of 2"))
        assertTrue(r.contentText, r.contentText.contains("Oatmeal — 2 times"))
        // The median of 350 and 370 kcal, not an average.
        assertTrue(r.contentText, r.contentText.contains("~360 kcal"))
        assertTrue(r.contentText, r.contentText.contains("Chicken bowl — 1 time"))
        assertTrue(r.contentText, r.contentText.contains("(lunch)"))
    }

    @Test
    fun `search_meals with an empty queries list also lists the usual foods`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(exec, "log_meals", logMealArgs(calories = 350.0, fiberG = 4.0, sugarG = 2.0))
        val r = run(exec, "search_meals", """{"queries":[]}""")
        assertFalse(r.isError)
        assertTrue(r.contentText, r.contentText.startsWith("Frequently logged foods (1 of 1"))
    }

    @Test
    fun `search_meals frequent mode caps at twelve and with no history says so`() = runTest {
        val empty = run(executor(repo()), "search_meals", "{}")
        assertFalse(empty.isError)
        assertTrue(empty.contentText.startsWith("No meals have been logged yet"))

        val store = repo()
        val exec = executor(store)
        for (i in 1..13) {
            run(
                exec, "log_meals",
                logMealArgs(
                    description = "Food " + i.toString().padStart(2, '0'),
                    calories = 100.0 + i,
                    loggedAt = "2026-07-" + i.toString().padStart(2, '0') + "T08:00:00Z",
                ),
            )
        }
        val r = run(exec, "search_meals", "{}")
        assertFalse(r.isError)
        assertTrue(r.contentText, r.contentText.contains("(12 of 13"))
        assertTrue(r.contentText, r.contentText.contains("Food 13"))
        assertFalse(r.contentText, r.contentText.contains("Food 01"))
    }

    @Test
    fun `search_meals reports the full match count before the analysis cap`() = runTest {
        val store = repo()
        val exec = executor(store)
        for (i in 1..3) {
            run(
                exec, "log_meals",
                logMealArgs(
                    description = "Oat bowl $i",
                    calories = 300.0 + i,
                    loggedAt = "2026-07-0${i}T08:00:00Z",
                ),
            )
        }
        val r = run(
            exec,
            "search_meals",
            buildJsonObject {
                putJsonArray("queries") { add("oat") }
                put("limit", 2)
                put("days", 3650)
            }.toString(),
        )
        assertFalse(r.isError)
        assertTrue(
            r.contentText,
            r.contentText.startsWith(
                "Found 3 past meals matching \"oat\" in the last 3650 days (analyzing the most recent 2)",
            ),
        )
    }

    @Test
    fun `log_meals single row emits a meal-logged widget carrying the meal`() = runTest {
        val store = repo()
        val exec = widgetsExecutor(store)
        val r = run(exec, "log_meals", logMealArgs(calories = 420.0, fiberG = 5.0, sugarG = 3.0))
        assertFalse(r.isError)
        assertEquals(BundledWidgetUris.MEAL_LOGGED_WIDGET_URI, r.widgetUri)
        val payload = r.structuredContent
        assertNotNull(payload)
        assertEquals(
            "logged",
            payload!!["action"]!!.jsonPrimitive.content,
        )
        assertEquals(dateA, payload["date"]!!.jsonPrimitive.content)
        assertEquals(1, payload["logged_count"]!!.jsonPrimitive.intOrNull)
        val loggedMeal = payload["logged_meal"]!!.jsonObject
        assertEquals("Oat porridge", loggedMeal["description"]!!.jsonPrimitive.content)
        assertEquals("breakfast", loggedMeal["meal_type"]!!.jsonPrimitive.content)
        assertEquals(
            420.0,
            loggedMeal["calories"]!!.jsonPrimitive.doubleOrNull ?: -1.0,
            0.001,
        )
    }

    @Test
    fun `retired meal tools are gone from the registry`() = runTest {
        val exec = executor(repo())
        assertFalse(exec.registry.handles("log_meal"))
        assertFalse(exec.registry.handles("get_meals_today"))
        assertFalse(exec.registry.handles("get_meals_by_date"))
        assertTrue(exec.registry.handles("log_meals"))
        assertTrue(exec.registry.handles("get_meals_by_date_range"))
    }

    @Test
    fun `log_meals declares the interview rules and each nutrient anchor exactly once`() =
        runTest {
            val exec = executor(repo())
            val def = exec.registry.defs().single { it.function.name == "log_meals" }
            val description = def.function.description
            assertTrue(description.contains("ONE question per message"))
            assertTrue(description.contains("Do NOT log after a single confirmation round"))
            assertTrue(description.contains("call lookup_barcode first"))
            assertTrue(description.contains("never call this tool in a loop"))
            assertTrue(description.contains("Do not call get_goal_progress afterwards"))
            assertTrue(description.contains("never guess gram weights from a photo"))
            assertTrue(description.contains("confirm the full meal summary with the user before logging it"))
            assertFalse(description.contains("rules and anchors in log_meal"))

            val params = def.function.parameters
            val meals = params["properties"]!!.jsonObject["meals"]!!.jsonObject
            assertEquals(1, meals["minItems"]!!.jsonPrimitive.intOrNull)
            assertEquals(50, meals["maxItems"]!!.jsonPrimitive.intOrNull)
            val row = meals["items"]!!.jsonObject["properties"]!!.jsonObject
            val expected = mapOf(
                "fiber_g" to "Dietary fiber in grams. Mandatory alongside the macros",
                "sugar_g" to "TOTAL sugars in grams, including sugar naturally present",
                "caffeine_mg" to "Caffeine in MILLIGRAMS. Only for actual caffeine sources",
                "sodium_mg" to "Sodium in MILLIGRAMS. Send it whenever the food is processed",
            )
            expected.forEach { (field, anchor) ->
                val text = row[field]!!.jsonObject["description"]!!.jsonPrimitive.content
                assertTrue("$field carries its anchor", text.startsWith(anchor))
                assertFalse("$field points at another tool", text.contains("rules and anchors in"))
            }
            val itemProps = row["items"]!!.jsonObject["items"]!!.jsonObject["properties"]!!.jsonObject
            // The items path recomputes the meal totals, so it carries the same
            // coverage anchors as the meal-level fields rather than a pointer.
            expected.forEach { (field, _) ->
                assertEquals(
                    "$field item text is the shared anchor",
                    row[field]!!.jsonObject["description"]!!.jsonPrimitive.content,
                    itemProps[field]!!.jsonObject["description"]!!.jsonPrimitive.content,
                )
            }
            assertTrue(itemProps.containsKey("source"))
            assertTrue(itemProps.containsKey("source_id"))
        }
}

