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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class WaterToolsPinningTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repo(): NutritionRepository = nutritionRepoForTest()

    private fun executor(store: NutritionRepository) = nutritionExecutorForTest(
        repo = store,
        exportDir = tmp.newFolder(),
    )

    private object WidgetsOn : WidgetsDisplayPort {
        override fun isEnabled(): Boolean = true
        override fun setEnabled(on: Boolean) {}
    }

    private fun widgetsExecutor(store: NutritionRepository) = nutritionExecutorForTest(
        repo = store,
        exportDir = tmp.newFolder(),
        widgets = WidgetsOn,
    )

    private suspend fun run(
        exec: NutritionToolExecutor,
        name: String,
        args: String = "{}"
    ): ToolResultData = runNutritionTool(exec, name, args)

    private val isoA = "2026-07-01T08:00:00Z"
    private val isoB = "2026-07-01T11:30:00Z"
    private val dateA = dateInTz(Instant.parse(isoA), ZoneId.systemDefault())

    private fun entry(amountMl: Int, loggedAt: String = isoA): String = buildJsonObject {
        put("amount_ml", amountMl)
        put("logged_at", loggedAt)
    }.toString()

    private fun batch(vararg entries: String): String = buildJsonObject {
        putJsonArray("entries") { entries.forEach { add(Json.parseToJsonElement(it)) } }
    }.toString()

    private fun goalSuffix(store: NutritionRepository, date: String, total: Int, goal: Int): String {
        val whenText = if (date == todayInTz(store.zone())) "today" else "on $date"
        return "\n\n$total / $goal ml $whenText"
    }

    @Test
    fun `log_water without a goal confirms a single-entry batch`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(exec, "log_water", batch(entry(250)))
        assertFalse(r.isError)
        val id = store.water.value.single().id
        assertEquals("Logged 1 water entry:\n- 250 ml at $isoA [id: $id]", r.contentText)
    }

    @Test
    fun `log_water with a goal reports the running total`() = runTest {
        val store = repo()
        store.setGoals { it.copy(dailyWaterMl = 2000) }
        val exec = executor(store)
        val first = run(exec, "log_water", batch(entry(250)))
        assertEquals(
            "Logged 1 water entry:\n- 250 ml at $isoA [id: ${store.water.value.single().id}]" +
                goalSuffix(store, dateA, 250, 2000),
            first.contentText,
        )
        val second = run(exec, "log_water", batch(entry(500, isoB)))
        val secondId = store.water.value.first { it.amountMl == 500 }.id
        assertEquals(
            "Logged 1 water entry:\n- 500 ml at $isoB [id: $secondId]" +
                goalSuffix(store, dateA, 750, 2000),
            second.contentText,
        )
    }

    @Test
    fun `log_water logs a multi-entry batch and totals its last date`() = runTest {
        val store = repo()
        store.setGoals { it.copy(dailyWaterMl = 2000) }
        val exec = executor(store)
        val isoNext = "2026-07-02T09:00:00Z"
        val dateNext = dateInTz(Instant.parse(isoNext), ZoneId.systemDefault())
        val r = run(exec, "log_water", batch(entry(250), entry(500, isoNext)))
        assertFalse(r.isError)
        val first = store.water.value.first { it.amountMl == 250 }
        val second = store.water.value.first { it.amountMl == 500 }
        assertEquals(
            "Logged 2 water entries:\n- 250 ml at $isoA [id: ${first.id}]\n- 500 ml at $isoNext [id: ${second.id}]" +
                goalSuffix(store, dateNext, 500, 2000),
            r.contentText,
        )
    }

    @Test
    fun `log_water replays are idempotent for the whole batch`() = runTest {
        val store = repo()
        val exec = executor(store)
        val args = batch(entry(250), entry(500, isoB))
        run(exec, "log_water", args)
        val replay = run(exec, "log_water", args)
        assertFalse(replay.isError)
        assertTrue(
            replay.contentText,
            replay.contentText.startsWith("Logged 0 water entries, 2 already logged (idempotent retry):"),
        )
        assertEquals(2, store.water.value.size)
    }

    @Test
    fun `identical entries in one batch are separate drinks`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(exec, "log_water", batch(entry(250), entry(250)))
        assertFalse(r.isError)
        assertTrue(r.contentText, r.contentText.startsWith("Logged 2 water entries:"))
        assertEquals(2, store.water.value.size)
    }

    @Test
    fun `a batch is atomic and names the failing entry`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(exec, "log_water", batch(entry(250), entry(0)))
        assertTrue(r.isError)
        assertEquals("Error: entries[1]: amount_ml out of range (1..100000): 0", r.contentText)
        assertTrue(store.water.value.isEmpty())
    }

    @Test
    fun `log_water rejects an empty or oversized batch`() = runTest {
        val exec = executor(repo())
        val empty = run(exec, "log_water", """{"entries":[]}""")
        assertTrue(empty.isError)
        assertEquals("Error: entries must carry 1 to 50 entries", empty.contentText)

        val missing = run(exec, "log_water", "{}")
        assertTrue(missing.isError)
        assertEquals("Error: Missing required field: entries", missing.contentText)
    }

    @Test
    fun `the separate by-date reader is gone`() = runTest {
        val exec = executor(repo())
        assertFalse(exec.registry.defs().any { it.function.name == "get_water_by_date" })
        val gone = run(exec, "get_water_by_date")
        assertTrue(gone.isError)
        assertEquals("Error: unknown tool: get_water_by_date", gone.contentText)
    }

    @Test
    fun `log_water renders the hero card for the logged day`() = runTest {
        val store = repo()
        store.setGoals { it.copy(dailyWaterMl = 2000) }
        val exec = widgetsExecutor(store)
        val r = run(exec, "log_water", batch(entry(250)))
        assertFalse(r.isError)
        assertEquals(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, r.widgetUri)
        val payload = r.structuredContent!!.jsonObject
        assertEquals(dateA, payload["date"]!!.jsonPrimitive.content)
        assertEquals(0, payload["meal_count"]!!.jsonPrimitive.int)
        assertEquals(1, payload["water_entries"]!!.jsonPrimitive.int)
        assertEquals(250, payload["totals"]!!.jsonObject["water_ml"]!!.jsonPrimitive.int)
        assertEquals(2000, payload["goals"]!!.jsonObject["water_ml"]!!.jsonPrimitive.int)
    }

    @Test
    fun `log_water's card follows the last affected date of a batch`() = runTest {
        val store = repo()
        val exec = widgetsExecutor(store)
        val isoNext = "2026-07-02T09:00:00Z"
        val dateNext = dateInTz(Instant.parse(isoNext), ZoneId.systemDefault())
        val r = run(exec, "log_water", batch(entry(250), entry(500, isoNext)))
        assertFalse(r.isError)
        assertEquals(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, r.widgetUri)
        val payload = r.structuredContent!!.jsonObject
        assertEquals(dateNext, payload["date"]!!.jsonPrimitive.content)
        assertEquals(1, payload["water_entries"]!!.jsonPrimitive.int)
        assertEquals(500, payload["totals"]!!.jsonObject["water_ml"]!!.jsonPrimitive.int)
    }

    @Test
    fun `log_water strips the card when widgets are off`() = runTest {
        val r = run(executor(repo()), "log_water", batch(entry(250)))
        assertFalse(r.isError)
        assertNull(r.widgetUri)
    }

    @Test
    fun `update_water re-renders the day's hero card`() = runTest {
        val store = repo()
        val exec = widgetsExecutor(store)
        run(exec, "log_water", batch(entry(250)))
        val id = store.water.value.single().id
        val r = run(
            exec,
            "update_water",
            buildJsonObject { put("id", id); put("amount_ml", 400) }.toString(),
        )
        assertFalse(r.isError)
        assertEquals(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, r.widgetUri)
        val payload = r.structuredContent!!.jsonObject
        assertEquals(dateA, payload["date"]!!.jsonPrimitive.content)
        assertEquals(400, payload["totals"]!!.jsonObject["water_ml"]!!.jsonPrimitive.int)
    }

    @Test
    fun `update_water's card follows a timestamp moved to another day`() = runTest {
        val store = repo()
        val exec = widgetsExecutor(store)
        run(exec, "log_water", batch(entry(250)))
        val id = store.water.value.single().id
        val isoNext = "2026-07-02T09:00:00Z"
        val dateNext = dateInTz(Instant.parse(isoNext), ZoneId.systemDefault())
        val r = run(
            exec,
            "update_water",
            buildJsonObject { put("id", id); put("logged_at", isoNext) }.toString(),
        )
        assertFalse(r.isError)
        assertEquals(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, r.widgetUri)
        assertEquals(
            dateNext,
            r.structuredContent!!["date"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `delete_water renders the day it belonged to`() = runTest {
        val store = repo()
        val exec = widgetsExecutor(store)
        run(exec, "log_water", batch(entry(250)))
        val id = store.water.value.single().id
        ToolConfirmationGate.onUserTurnStart()
        assertTrue(
            run(exec, "delete_water", buildJsonObject { put("id", id) }.toString()).isError
        )
        ToolConfirmationGate.onUserTurnStart()
        val r = run(
            exec,
            "delete_water",
            buildJsonObject { put("id", id); put("confirm", true) }.toString(),
        )
        assertFalse(r.isError)
        assertEquals(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, r.widgetUri)
        val payload = r.structuredContent!!.jsonObject
        assertEquals(dateA, payload["date"]!!.jsonPrimitive.content)
        assertEquals(0, payload["water_entries"]!!.jsonPrimitive.int)
        assertEquals(0, payload["totals"]!!.jsonObject["water_ml"]!!.jsonPrimitive.int)
    }

    @Test
    fun `delete_water confirms and errors on unknown id`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(exec, "log_water", batch(entry(250)))
        val id = store.water.value.single().id
        val refused = run(exec, "delete_water", buildJsonObject { put("id", id) }.toString())
        assertTrue(refused.isError)
        assertEquals(
            "Error: Refused: deleting water entry $id is destructive and requires the user's explicit confirmation. " +
                "Ask the user and wait for their next message; only then repeat this exact call with \"confirm\": true.",
            refused.contentText,
        )
        // A new user turn is what makes confirm:true admissible again.
        ToolConfirmationGate.onUserTurnStart()
        assertEquals(
            "Water entry deleted (id: $id).",
            run(
                exec,
                "delete_water",
                buildJsonObject { put("id", id); put("confirm", true) }.toString()
            ).contentText,
        )
        // Repeating the already-consumed confirmation needs a fresh request + turn.
        assertTrue(
            run(
                exec,
                "delete_water",
                buildJsonObject { put("id", id); put("confirm", true) }.toString()
            ).isError
        )
        ToolConfirmationGate.onUserTurnStart()
        val missing = run(
            exec,
            "delete_water",
            buildJsonObject { put("id", id); put("confirm", true) }.toString()
        )
        assertTrue(missing.isError)
        assertEquals("Error: Water entry not found: $id", missing.contentText)
    }

    @Test
    fun `update_water with a null logged_at keeps the timestamp and always names the id`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(exec, "log_water", batch(entry(250)))
        val id = store.water.value.single().id
        val r = run(
            exec,
            "update_water",
            buildJsonObject {
                put("id", id); put("amount_ml", 400); put("logged_at", JsonNull)
            }.toString(),
        )
        assertFalse(r.isError)
        assertEquals("Water updated: 400 ml at $isoA [id: $id].", r.contentText)
        assertEquals(isoA, store.water.value.single().loggedAtIso)

        // A null logged_at counts as absent: on its own there is nothing to update,
        // and the stored timestamp is still untouched.
        val nothing = run(
            exec,
            "update_water",
            buildJsonObject { put("id", id); put("logged_at", JsonNull) }.toString(),
        )
        assertTrue(nothing.isError)
        assertEquals("Error: Nothing to update: pass amount_ml and/or logged_at", nothing.contentText)
        assertEquals(isoA, store.water.value.single().loggedAtIso)
    }

    @Test
    fun `update_water rejects out-of-range amounts and unknown ids`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(exec, "log_water", batch(entry(250)))
        val id = store.water.value.single().id
        val bad = run(
            exec,
            "update_water",
            buildJsonObject { put("id", id); put("amount_ml", 0) }.toString(),
        )
        assertTrue(bad.isError)
        assertEquals("Error: amount_ml out of range (1..100000): 0", bad.contentText)

        val missing = run(
            exec,
            "update_water",
            buildJsonObject { put("id", "nope"); put("amount_ml", 300) }.toString(),
        )
        assertTrue(missing.isError)
        assertEquals("Error: Water entry not found: nope", missing.contentText)
    }
}
