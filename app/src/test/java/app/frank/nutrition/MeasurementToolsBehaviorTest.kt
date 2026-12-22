package app.frank.nutrition

import app.frank.chatvm.ToolResultData
import app.frank.health.HealthProfile
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.tools.ToolSchemas
import app.frank.tools.ToolConfirmationGate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Behavioural coverage for update_measurement / delete_measurement /
 *  update_health_profile — the sibling of [WeightToolsPinningTest]: the confirm
 *  refusal, the read-only refusals, the three-way logged_at semantics, the
 *  no-op-update guard and the replaceable-list rules. */
@RunWith(RobolectricTestRunner::class)
class MeasurementToolsBehaviorTest {

    @get:Rule
    val tmp = TemporaryFolder()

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

    /** The profile lives in the health store in production; the test keeps a
     *  plain var behind the same port shape (provider + in-place transform). */
    private var profile = HealthProfile()

    private fun profileExecutor(store: NutritionRepository): NutritionToolExecutor {
        profile = HealthProfile()
        return NutritionToolExecutor(
            repo = store,
            widgets = object : WidgetsDisplayPort {
                override fun isEnabled(): Boolean = false
                override fun setEnabled(on: Boolean) {}
            },
            exportDir = tmp.newFolder(),
            profileProvider = { profile },
            profileUpdater = { transform -> profile = transform(profile) },
        )
    }

    private suspend fun run(
        exec: NutritionToolExecutor,
        name: String,
        args: String = "{}"
    ): ToolResultData =
        exec.execute(ToolCall(id = "t1", function = FunctionCall(name, args)))

    private suspend fun seedWaist(store: NutritionRepository, iso: String): String {
        val r = run(
            executor(store),
            "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 80.0); put(
                "logged_at",
                iso
            )
            }.toString(),
        )
        assertFalse(r.isError)
        return store.measurements.value.single().id
    }

    @Test
    fun `delete_measurement refuses without confirm and honors the store answer after a new turn`() =
        runTest {
            val store = repo()
            val exec = executor(store)
            val id = seedWaist(store, "2026-07-01T08:00:00Z")
            ToolConfirmationGate.onUserTurnStart()

            val refused =
                run(exec, "delete_measurement", buildJsonObject { put("id", id) }.toString())
            assertTrue(refused.isError)
            assertTrue(refused.contentText.startsWith(ToolSchemas.ERROR_PREFIX + "Refused: deleting measurement entry"))
            assertEquals(1, store.measurements.value.size)

            ToolConfirmationGate.onUserTurnStart()
            val ok = run(
                exec,
                "delete_measurement",
                buildJsonObject { put("id", id); put("confirm", true) }.toString()
            )
            assertFalse(ok.isError)
            assertEquals("Measurement entry deleted (id: $id).", ok.contentText)
            assertTrue(store.measurements.value.isEmpty())
        }

    @Test
    fun `update_measurement without value or logged_at is a corrective error not a fake success`() =
        runTest {
            val store = repo()
            val exec = executor(store)
            val id = seedWaist(store, "2026-07-01T08:00:00Z")
            val before = store.measurements.value.single()

            val r = run(exec, "update_measurement", buildJsonObject { put("id", id) }.toString())

            assertTrue(r.isError)
            assertTrue(r.contentText.contains("Nothing to update"))
            assertEquals(before.value, store.measurements.value.single().value, 0.0)
            assertEquals(before.loggedAtIso, store.measurements.value.single().loggedAtIso)
        }

    @Test
    fun `update_measurement three-way logged_at semantics`() = runTest {
        val store = repo()
        val exec = executor(store)
        val id = seedWaist(store, "2026-07-01T08:00:00Z")

        // Absent logged_at keeps the stored stamp.
        run(
            exec,
            "update_measurement",
            buildJsonObject { put("id", id); put("value", 82.0) }.toString()
        )
        assertEquals("2026-07-01T08:00:00Z", store.measurements.value.single().loggedAtIso)

        // Explicit null logged_at ALSO keeps the stored stamp.
        run(
            exec,
            "update_measurement",
            buildJsonObject {
                put("id", id); put("value", 83.0); put(
                "logged_at",
                null
            )
            }.toString(),
        )
        assertEquals("2026-07-01T08:00:00Z", store.measurements.value.single().loggedAtIso)

        // A real value re-stamps.
        run(
            exec,
            "update_measurement",
            buildJsonObject {
                put("id", id); put("value", 84.0); put(
                "logged_at",
                "2026-07-02T09:30:00Z"
            )
            }.toString(),
        )
        assertEquals("2026-07-02T09:30:00Z", store.measurements.value.single().loggedAtIso)
        // Waist stores millimetres canonically: the 84 cm display value is 840.
        assertEquals(840.0, store.measurements.value.single().value, 0.0)
    }

    @Test
    fun `weight rows are addressable through the measurement tools after the merge`() = runTest {
        val store = repo()
        val exec = executor(store)
        ToolConfirmationGate.onUserTurnStart()
        run(
            exec,
            "log_measurement",
            buildJsonObject {
                put("metric", "weight"); put("value", 75.0); put("unit", "kg"); put(
                "logged_at",
                "2026-07-01T08:00:00Z"
            )
            }.toString()
        )
        val weightId = store.weight.value.single().id

        // One id namespace: the weight row is a measurement row, so the id-addressed
        // tools edit and delete it like any other metric.
        val r = run(
            exec,
            "update_measurement",
            buildJsonObject { put("id", weightId); put("value", 74.0); put("unit", "kg") }.toString()
        )
        assertFalse("was: " + r.contentText, r.isError)
        assertEquals(74_000.0, store.weight.value.single().weightG, 0.0)

        ToolConfirmationGate.onUserTurnStart()
        assertTrue(
            run(
                exec,
                "delete_measurement",
                buildJsonObject { put("id", weightId) }.toString()
            ).isError
        )
        ToolConfirmationGate.onUserTurnStart()
        val deleted = run(
            exec,
            "delete_measurement",
            buildJsonObject { put("id", weightId); put("confirm", true) }.toString()
        )
        assertFalse("was: " + deleted.contentText, deleted.isError)
        assertTrue(store.weight.value.isEmpty())
    }

    @Test
    fun `get_body_composition exposes the entry ids`() = runTest {
        val store = repo()
        val exec = executor(store)
        val id = seedWaist(store, "2026-07-01T08:00:00Z")

        val r = run(exec, "get_body_composition")
        assertFalse(r.isError)
        // The id-addressed tools are only reachable if some output shows ids.
        assertTrue(r.contentText.contains("[id: $id]"))
    }

    @Test
    fun `get_body_composition reports the last 28 days of trend per metric`() = runTest {
        val store = repo()
        val exec = executor(store)
        val today = java.time.LocalDate.now(store.zone())
        listOf(20L to 850.0, 6L to 830.0, 0L to 820.0).forEach { (daysAgo, mm) ->
            store.logMeasurement(
                MetricKind.WAIST,
                mm,
                today.minusDays(daysAgo).atTime(9, 0)
                    .atZone(store.zone()).toInstant().toString(),
            )
        }
        store.setMetricEnabled(MetricKind.WAIST, true)

        val r = run(exec, "get_body_composition")
        assertFalse(r.contentText, r.isError)
        assertTrue(r.contentText, r.contentText.contains("Trends (last 28 days):"))
        assertTrue(r.contentText, r.contentText.contains("7-day avg"))
        assertTrue(r.contentText, r.contentText.contains("28-day change"))
        assertTrue(r.contentText, r.contentText.contains("range"))
        assertTrue(r.contentText, r.contentText.contains("3 entries"))
    }

    @Test
    fun `update_health_profile replaces lists echoes a wipe and rejects an empty body`() = runTest {
        val store = repo()
        val exec = profileExecutor(store)

        val set = run(
            exec,
            "update_health_profile",
            buildJsonObject {
                put(
                    "allergies",
                    buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("peanuts")) })
            }.toString(),
        )
        assertFalse(set.isError)
        assertTrue(set.contentText.contains("peanuts"))

        // An accidental full wipe stays visible: the echo shows what was there.
        val wipe = run(
            exec,
            "update_health_profile",
            buildJsonObject { put("allergies", buildJsonArray { }) }.toString(),
        )
        assertFalse(wipe.isError)
        assertTrue(wipe.contentText.contains("was: peanuts"))
        assertTrue(wipe.contentText.contains("none"))

        // A body without either list is a corrective error, not a fake success.
        val nothing = run(exec, "update_health_profile", "{}")
        assertTrue(nothing.isError)
        assertTrue(nothing.contentText.contains("Nothing to update"))
    }
}
