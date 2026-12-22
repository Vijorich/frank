package app.frank.nutrition

import app.frank.chatvm.ToolResultData
import app.frank.tools.ToolConfirmationGate
import app.frank.widgetpayload.toStructuredContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.ZoneId

/**
 * The water-tracking opt-in, end to end at the coach surface: the tools refuse
 * while it is off, [set_water_tracking] flips it, and the hero payload carries
 * no water while it is off — the app-side rows are covered by the screen tests.
 */
@RunWith(RobolectricTestRunner::class)
class WaterTrackingGatingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun executor(waterTracking: Boolean): Pair<NutritionToolExecutor, NutritionRepository> {
        val repo = nutritionRepoForTest(waterTrackingEnabled = waterTracking)
        return nutritionExecutorForTest(repo = repo, exportDir = tmp.newFolder()) to repo
    }

    private suspend fun run(
        exec: NutritionToolExecutor,
        name: String,
        args: String = "{}"
    ): ToolResultData = runNutritionTool(exec, name, args)

    private fun trackingArgs(enabled: Boolean? = null): String = buildString {
        append("{")
        if (enabled != null) append("\"enabled\":").append(enabled)
        append("}")
    }

    @Test
    fun `log_water refuses while tracking is off and names the way out`() = runTest {
        val (exec, repo) = executor(waterTracking = false)
        val res = run(
            exec,
            "log_water",
            """{"entries":[{"amount_ml":250,"logged_at":"2026-07-01T08:00:00Z"}]}""",
        )
        assertTrue(res.contentText, res.isError)
        assertTrue(res.contentText, res.contentText.contains("Water tracking is turned off"))
        assertTrue(res.contentText, res.contentText.contains("set_water_tracking"))
        assertTrue(repo.water.value.isEmpty())
    }

    @Test
    fun `update_water and delete_water refuse while tracking is off`() = runTest {
        val (exec, repo) = executor(waterTracking = false)
        // An entry seeded straight through the repository (the write tools are
        // the gated surface, not the store): the refusal must fire before any
        // lookup, so the id does not have to exist.
        repo.logWater(300, "2026-07-01T08:00:00Z", "w1")
        val update = run(exec, "update_water", """{"id":"w1","amount_ml":500}""")
        assertTrue(update.contentText, update.isError)
        assertTrue(update.contentText.contains("Water tracking is turned off"))
        // A two-turn confirmation makes confirm:true admissible (the executor's
        // destructive gate runs before the tool's tracking gate): the second-turn
        // refusal must come from the tracking opt-in, not confirmation.
        ToolConfirmationGate.onUserTurnStart()
        val deleteRequest = run(exec, "delete_water", """{"id":"w1","confirm":true}""")
        assertTrue(deleteRequest.contentText, deleteRequest.isError)
        assertTrue(
            deleteRequest.contentText.contains(app.frank.tools.ToolSchemas.SELF_CONFIRM_REFUSAL)
        )
        ToolConfirmationGate.onUserTurnStart()
        val delete = run(exec, "delete_water", """{"id":"w1","confirm":true}""")
        assertTrue(delete.contentText, delete.isError)
        assertTrue(delete.contentText.contains("Water tracking is turned off"))
        // The refusal is not a destructive success either way.
        assertEquals(300, repo.water.value.single().amountMl)
    }

    @Test
    fun `set_water_tracking reads and writes the opt-in flag`() = runTest {
        val (exec, repo) = executor(waterTracking = false)

        // Read arm: nothing written, the state echoes.
        val read = run(exec, "set_water_tracking")
        assertFalse(read.contentText, read.isError)
        assertEquals("Water tracking is disabled.", read.contentText)

        // Write arm: the flag flips, the water tools come alive.
        val on = run(exec, "set_water_tracking", trackingArgs(enabled = true))
        assertFalse(on.contentText, on.isError)
        assertTrue(on.contentText.contains("Water tracking enabled"))
        assertTrue(repo.settings.value.waterTrackingEnabled)

        val log = run(
            exec,
            "log_water",
            """{"entries":[{"amount_ml":250,"logged_at":"2026-07-01T08:00:00Z"}]}""",
        )
        assertFalse(log.contentText, log.isError)
        assertEquals(1, repo.water.value.size)

        // And back off: the tool refuses again while the entry stays stored.
        run(exec, "set_water_tracking", trackingArgs(enabled = false))
        assertFalse(repo.settings.value.waterTrackingEnabled)
        val refused = run(
            exec,
            "log_water",
            """{"entries":[{"amount_ml":250,"logged_at":"2026-07-01T09:00:00Z"}]}""",
        )
        assertTrue(refused.contentText, refused.isError)
        assertEquals(1, repo.water.value.size)
    }

    @Test
    fun `hero payload carries no water while tracking is off`() = runTest {
        val repo = nutritionRepoForTest(waterTrackingEnabled = false)
        repo.logWater(500, "2026-07-01T08:00:00Z", "w1")
        repo.setGoals { it.copy(dailyCalories = 2000.0, dailyWaterMl = 2500) }

        val date = dateInTz(Instant.parse("2026-07-01T08:00:00Z"), ZoneId.systemDefault())
        val payload = HeroCard.payloadFor(repo, date).toStructuredContent()

        // water_entries 0 and a null water_ml in both maps: the renderer hides
        // its water row when neither a logged value nor a goal exists.
        assertEquals("0", payload["water_entries"]!!.jsonPrimitive.content)
        val totals = payload["totals"]!!.jsonObject
        assertTrue(totals.containsKey("water_ml"))
        assertTrue(totals["water_ml"]!!.toString() == "null")
        val goals = payload["goals"]!!.jsonObject
        assertTrue(goals["water_ml"]!!.toString() == "null")

        // Back on: the same day's payload shows the entry and the goal again.
        repo.updateSettings { it.copy(waterTrackingEnabled = true) }
        val visible = HeroCard.payloadFor(repo, date).toStructuredContent()
        assertEquals("1", visible["water_entries"]!!.jsonPrimitive.content)
        assertEquals("500", visible["totals"]!!.jsonObject["water_ml"]!!.jsonPrimitive.content)
        assertEquals("2500", visible["goals"]!!.jsonObject["water_ml"]!!.jsonPrimitive.content)
    }
}
