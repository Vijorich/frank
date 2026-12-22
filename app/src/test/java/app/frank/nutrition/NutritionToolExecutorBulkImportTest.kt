package app.frank.nutrition

import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NutritionToolExecutorBulkImportTest {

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

    private fun row(
        sourceLine: Int,
        description: String,
        calories: Double,
        loggedAt: String
    ): kotlinx.serialization.json.JsonObject =
        buildJsonObject {
            put("source_line", sourceLine)
            put("description", description)
            put("calories", calories)
            put("logged_at", loggedAt)
        }

    private fun importArgs(
        rows: List<kotlinx.serialization.json.JsonObject>,
        dryRun: Boolean = false
    ) =
        buildJsonObject {
            putJsonArray("meals") { rows.forEach { add(it) } }
            put("expected_row_count", rows.size)
            put("dry_run", dryRun)
        }

    private suspend fun run(
        exec: NutritionToolExecutor,
        name: String,
        args: kotlinx.serialization.json.JsonObject
    ): String {
        val result =
            exec.execute(ToolCall(id = "t1", function = FunctionCall(name, args.toString())))
        assertTrue("expected success, got: ${result.contentText}", !result.isError)
        return result.contentText
    }

    @Test
    fun `abort reports a failed import as an error and writes nothing`() = runTest {
        val store = repo()
        val exec = executor(store)
        val rows = listOf(
            row(1, "Oatmeal", 300.0, "2026-07-01"),
            buildJsonObject {
                put("source_line", 2)
                put("description", "Broken row")
                put("calories", -50.0)
                put("logged_at", "2026-07-02")
            },
        )

        fun args(dryRun: Boolean) = buildJsonObject {
            putJsonArray("meals") { rows.forEach { add(it) } }
            put("expected_row_count", rows.size)
            put("on_error", "abort")
            if (dryRun) put("dry_run", true)
        }.toString()

        val result = exec.execute(
            ToolCall(id = "t1", function = FunctionCall("bulk_import_meals", args(dryRun = false)))
        )
        assertTrue(result.isError)
        assertEquals(
            "Error: Aborted: 1 row(s) failed validation and nothing was written.\n" +
                "- line 2: calories out of range: -50",
            result.contentText,
        )
        assertEquals(0, store.meals.value.size)

        // The dry run over the same rows stays an answer, not a failure.
        val dry = exec.execute(
            ToolCall(id = "t2", function = FunctionCall("bulk_import_meals", args(dryRun = true)))
        )
        org.junit.Assert.assertFalse(dry.isError)
        assertTrue(dry.contentText.startsWith("Dry run: nothing was written. 1 of 2 rows are valid"))
        assertEquals(0, store.meals.value.size)
    }

    @Test
    fun `same batch re-sent is fully deduplicated`() = runTest {
        val store = repo()
        val exec = executor(store)
        val rows =
            listOf(row(1, "Oatmeal", 300.0, "2026-07-01"), row(2, "Salad", 450.0, "2026-07-02"))
        val first = run(exec, "bulk_import_meals", importArgs(rows))
        assertTrue(first.contains("Imported 2"))
        val second = run(exec, "bulk_import_meals", importArgs(rows))
        assertTrue(
            "second send should skip both: $second",
            second.contains("skipped as duplicates")
        )
        assertEquals(2, store.meals.value.size)
    }

    @Test
    fun `top-level timezone resolves every offset-less row`() = runTest {
        val store = repo()
        val exec = executor(store)
        val args = buildJsonObject {
            putJsonArray("meals") {
                add(
                    buildJsonObject {
                        put("source_line", 1)
                        put("description", "Tokyo breakfast")
                        put("calories", 300.0)
                        put("logged_at", "2026-07-01T08:00")
                    }
                )
            }
            put("expected_row_count", 1)
            put("timezone", "Asia/Tokyo")
        }

        run(exec, "bulk_import_meals", args)
        assertEquals(
            "2026-06-30T23:00:00Z",
            store.meals.value.single().loggedAtIso,
        )
    }

    @Test
    fun `an unknown top-level timezone fails the batch before writing`() = runTest {
        val store = repo()
        val exec = executor(store)
        val args = buildJsonObject {
            putJsonArray("meals") { add(row(1, "Oatmeal", 300.0, "2026-07-01")) }
            put("expected_row_count", 1)
            put("timezone", "Mars/Olympus")
        }
        val r = exec.execute(
            ToolCall(id = "t1", function = FunctionCall("bulk_import_meals", args.toString()))
        )
        assertTrue(r.isError)
        assertEquals("Error: timezone: unrecognized IANA id 'Mars/Olympus'", r.contentText)
        assertTrue(store.meals.value.isEmpty())
    }

    @Test
    fun `an unknown on_error value is rejected instead of silently continuing`() = runTest {
        val store = repo()
        val exec = executor(store)
        val args = buildJsonObject {
            putJsonArray("meals") { add(row(1, "Oatmeal", 300.0, "2026-07-01")) }
            put("expected_row_count", 1)
            put("on_error", "skip")
        }
        val r = exec.execute(
            ToolCall(id = "t1", function = FunctionCall("bulk_import_meals", args.toString()))
        )
        assertTrue(r.isError)
        assertEquals("Error: on_error must be \"continue\" or \"abort\": skip", r.contentText)
        assertTrue(store.meals.value.isEmpty())
    }

    @Test
    fun `bulk schema carries the timezone once and no client_row_id`() = runTest {
        val exec = executor(repo())
        val params = exec.registry.defs()
            .single { it.function.name == "bulk_import_meals" }
            .function.parameters
        val props = params["properties"]!!.jsonObject
        assertTrue(props.containsKey("timezone"))
        val rowProps =
            props["meals"]!!.jsonObject["items"]!!.jsonObject["properties"]!!.jsonObject
        assertFalse(rowProps.containsKey("client_row_id"))
        assertFalse(rowProps.containsKey("timezone"))
        assertTrue(
            rowProps["fiber_g"]!!.jsonObject["description"]!!.jsonPrimitive.content
                .startsWith("Same fiber rule as log_meals"),
        )
    }

    @Test
    fun `rows split differently across calls still dedup by content`() = runTest {
        val store = repo()
        val exec = executor(store)
        val a = listOf(row(1, "Oatmeal", 300.0, "2026-07-01"), row(2, "Salad", 450.0, "2026-07-02"))
        val b = listOf(row(1, "Oatmeal", 300.0, "2026-07-01"), row(3, "Soup", 200.0, "2026-07-03"))
        run(exec, "bulk_import_meals", importArgs(a))
        val second = run(exec, "bulk_import_meals", importArgs(b))
        assertTrue(second.contains("Imported 1"))
        assertEquals(3, store.meals.value.size)
    }

    @Test
    fun `re-importing an export recognizes meals by source_id`() = runTest {
        val store = repo()
        val exec = executor(store)
        val originalId = "11111111-1111-1111-1111-111111111111"
        store.logMeal(
            NutritionRepository.MealFields(
                description = "Exported meal",
                mealType = "lunch",
                calories = 500.0,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null
            ),
            loggedAtIso = "2026-07-05T12:00:00Z",
            idempotencyKey = "",
            sourceId = originalId,
        )
        val rows = listOf(
            buildJsonObject {
                put("source_line", 1)
                put("source_id", originalId)
                put("description", "Exported meal")
                put("calories", 500.0)
                put("logged_at", "2026-07-05")
            },
        )
        val out = run(exec, "bulk_import_meals", importArgs(rows))
        assertTrue("should be skipped as duplicate: $out", out.contains("skipped as duplicates"))
        assertEquals(1, store.meals.value.size)
        assertNotNull(store.meals.value.first().sourceId)
    }
}
