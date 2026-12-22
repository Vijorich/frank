package app.frank.nutrition

import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class ImportDedupParityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { encodeDefaults = true }

    private fun repo(): NutritionRepository =
        TestRepos.nutrition()

    private fun executor(store: NutritionRepository) = NutritionToolExecutor(
        repo = store,
        widgets = object : WidgetsDisplayPort {
            override fun isEnabled(): Boolean = false
            override fun setEnabled(on: Boolean) {}
        },
        exportDir = tmp.newFolder(),
    )

    private fun bareDateIso(date: String): String =
        parseLoggedAt(date, ZoneId.systemDefault()).getOrThrow().instant.toString()

    private fun bulkRow(sourceLine: Int, description: String, calories: Double, loggedAt: String) =
        buildJsonObject {
            put("source_line", sourceLine)
            put("description", description)
            put("meal_type", "breakfast")
            put("calories", calories)
            put("logged_at", loggedAt)
        }

    private fun bulkArgs(rows: List<kotlinx.serialization.json.JsonObject>) = buildJsonObject {
        putJsonArray("meals") { rows.forEach { add(it) } }
        put("expected_row_count", rows.size)
    }

    private suspend fun run(
        exec: NutritionToolExecutor,
        args: kotlinx.serialization.json.JsonObject
    ): String {
        val result = exec.execute(
            ToolCall(
                id = "t1",
                function = FunctionCall("bulk_import_meals", args.toString())
            )
        )
        assertTrue("expected success, got: ${result.contentText}", !result.isError)
        return result.contentText
    }

    private fun uiFields(description: String, calories: Double) = NutritionRepository.MealFields(
        description = description, mealType = "breakfast", calories = calories,
        proteinG = null, carbsG = null, fatG = null, fiberG = null, sugarG = null,
        caffeineMg = null, notes = null,
    )

    @Test
    fun `health tab import then identical bulk re-send skips as duplicate`() = runTest {
        val store = repo()
        val exec = executor(store)

        store.logMeal(uiFields("Oatmeal", 300.0), bareDateIso("2026-07-01"), "")

        val out = run(exec, bulkArgs(listOf(bulkRow(1, "Oatmeal", 300.0, "2026-07-01"))))
        assertTrue("bulk re-send should skip: $out", out.contains("skipped as duplicates"))
        assertEquals(1, store.meals.value.size)
    }

    @Test
    fun `bulk import then identical health tab re-import skips as duplicate`() = runTest {
        val store = repo()
        val exec = executor(store)

        run(exec, bulkArgs(listOf(bulkRow(1, "Oatmeal", 300.0, "2026-07-01"))))

        val logged = store.logMeal(uiFields("Oatmeal", 300.0), bareDateIso("2026-07-01"), "")
        assertTrue("UI re-import should dedup onto the imported row", logged.deduplicated)
        assertEquals(1, store.meals.value.size)
    }

    @Test
    fun `reordering rows between calls does not resurrect duplicates`() = runTest {
        val store = repo()
        val exec = executor(store)

        run(
            exec,
            bulkArgs(
                listOf(
                    bulkRow(1, "Oatmeal", 300.0, "2026-07-01"),
                    bulkRow(2, "Soup", 200.0, "2026-07-02")
                )
            )
        )
        val out = run(
            exec,
            bulkArgs(
                listOf(
                    bulkRow(4, "Soup", 200.0, "2026-07-02"),
                    bulkRow(5, "Oatmeal", 300.0, "2026-07-01")
                )
            )
        )
        assertTrue("both rows should skip: $out", out.contains("skipped as duplicates"))
        assertEquals(2, store.meals.value.size)
    }
}
