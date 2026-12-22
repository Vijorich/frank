package app.frank.nutrition

import app.frank.chatvm.ToolResultData
import app.frank.chatwidgets.BundledWidgetUris
import app.frank.health.ActivityLevel
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.Sex
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.tools.ToolSchemas
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
class MeasurementToolsPinningTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repo(): NutritionRepository = nutritionRepoForTest()

    private fun executor(
        store: NutritionRepository,
        profile: HealthProfile = HealthProfile(),
        onUpdate: ((HealthProfile) -> HealthProfile) -> Unit = {},
    ) = nutritionExecutorForTest(
        repo = store,
        exportDir = tmp.newFolder(),
        profileProvider = { profile },
        profileUpdater = onUpdate,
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
    private val dateA = dateInTz(Instant.parse(isoA), ZoneId.systemDefault())

    @Test
    fun `log_measurement waist in cm stores canonical mm`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 83.0); put("unit", "cm"); put(
                "logged_at",
                isoA
            )
            }.toString(),
        )
        assertFalse(r.isError)
        assertEquals("Waist logged: 83 cm [id: ${store.measurements.value.single().id}]", r.contentText)
        assertEquals(830.0, store.measurements.value.single().value, 0.0)
    }

    @Test
    fun `log_measurement percent converts to permille`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "body_fat"); put("value", 18.5); put("unit", "%"); put(
                "logged_at",
                isoA
            )
            }.toString(),
        )
        assertEquals("Body fat logged: 18.5 % [id: ${store.measurements.value.single().id}]", r.contentText)
        assertEquals(185.0, store.measurements.value.single().value, 0.0)
    }

    @Test
    fun `log_measurement converts inches to the storage grid`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 32.0); put("unit", "in"); put(
                "logged_at",
                isoA
            )
            }.toString(),
        )
        assertEquals("Waist logged: 32 in [id: ${store.measurements.value.single().id}]", r.contentText)
        assertEquals(812.8, store.measurements.value.single().value, 1e-9)
    }

    @Test
    fun `log_measurement rejects out-of-range values with plausible bounds`() = runTest {
        val exec = executor(repo())
        val r = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 260.0); put(
                "unit",
                "cm"
            )
            }.toString(),
        )
        assertTrue(r.isError)
        assertToolError(
            "260 cm is outside the plausible waist range (40–250 cm). Double-check the number and unit.",
            r.contentText,
        )
    }

    @Test
    fun `log_measurement rejects a fractional visceral level`() = runTest {
        val exec = executor(repo())
        val r = run(
            exec, "log_measurement",
            buildJsonObject { put("metric", "visceral_level"); put("value", 4.5) }.toString(),
        )
        assertTrue(r.isError)
        assertToolError(
            "4.5 is outside the plausible visceral_level range (1–59). Double-check the number and unit.",
            r.contentText,
        )
    }

    @Test
    fun `log_measurement logs body weight through the weight store`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "weight"); put("value", 75.0); put("unit", "kg"); put(
                "logged_at",
                isoA
            )
            }.toString(),
        )
        assertFalse(r.contentText, r.isError)
        assertEquals(
            "Body weight logged: 75 kg [id: ${store.weight.value.single().id}]",
            r.contentText,
        )
        assertEquals(75_000.0, store.weight.value.single().weightG, 0.0)
        // The measurement row is the same row the weight projection reads.
        assertEquals(MetricKind.WEIGHT, store.measurements.value.single().metric)
    }

    @Test
    fun `log_measurement converts weight pounds and echoes the goal distance`() = runTest {
        val store = repo()
        store.setGoals { it.copy(targetWeightG = 72_000.0) }
        val exec = executor(store)
        val r = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "weight"); put("value", 165.0); put("unit", "lb"); put(
                "logged_at",
                isoA
            )
            }.toString(),
        )
        assertFalse(r.contentText, r.isError)
        assertEquals(
            "Body weight logged: 165 lb [id: ${store.weight.value.single().id}] · 6.3 lb to lose to reach target of 158.7 lb.",
            r.contentText,
        )
        assertEquals(74_843.0, store.weight.value.single().weightG, 0.0)
    }

    @Test
    fun `log_measurement weight reuses the weight unit, range and grid checks`() = runTest {
        val store = repo()
        val exec = executor(store)

        val noUnit = run(
            exec, "log_measurement",
            buildJsonObject { put("metric", "weight"); put("value", 75.0) }.toString(),
        )
        assertTrue(noUnit.isError)
        assertToolError(
            "No weight unit given and no preference set. Pass unit ('kg' or 'lb'), or set a default first with set_units.",
            noUnit.contentText,
        )

        val wrongUnit = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "weight"); put("value", 75.0); put("unit", "cm")
            }.toString(),
        )
        assertTrue(wrongUnit.isError)
        assertToolError("unit must be 'kg' or 'lb' for weight: cm", wrongUnit.contentText)

        val implausible = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "weight"); put("value", 900.0); put("unit", "kg")
            }.toString(),
        )
        assertTrue(implausible.isError)
        assertToolError(
            "900 kg is outside the plausible body-weight range (20–500 kg / 44–1102 lb). " +
                "Double-check the number and unit. If you meant 900 lb, pass unit: 'lb'.",
            implausible.contentText,
        )

        val offGrid = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "weight"); put("value", 75.25); put("unit", "kg")
            }.toString(),
        )
        assertTrue(offGrid.isError)
        assertToolError(
            "75.25 kg is not on the 0.1 kg grid for body weight. Double-check the number.",
            offGrid.contentText,
        )
        assertTrue(store.weight.value.isEmpty())
    }

    @Test
    fun `log_measurement keeps refusing Health Connect activity kinds`() = runTest {
        val exec = executor(repo())
        val r = run(
            exec, "log_measurement",
            buildJsonObject { put("metric", "steps"); put("value", 5000.0) }.toString(),
        )
        assertTrue(r.isError)
        assertToolError(
            "steps is imported read-only from Health Connect: it cannot be logged manually.",
            r.contentText,
        )
    }

    @Test
    fun `log_measurement rejects unknown metrics and bad units`() = runTest {
        val exec = executor(repo())
        val unknown = run(
            exec,
            "log_measurement",
            buildJsonObject { put("metric", "bicep"); put("value", 30.0) }.toString()
        )
        assertTrue(unknown.isError)
        assertToolError(
            "Unknown metric: bicep (expected weight | waist | hip | body_fat | body_water | muscle_mass | bone_mass | visceral_level | wrist | neck | chest | arm | thigh)",
            unknown.contentText,
        )

        val badUnit = run(
            exec,
            "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 30.0); put(
                "unit",
                "kg"
            )
            }.toString()
        )
        assertTrue(badUnit.isError)
        assertToolError("unit must be 'cm' or 'in' for waist: kg", badUnit.contentText)
    }

    @Test
    fun `log_measurement replay pins the idempotent header`() = runTest {
        val store = repo()
        val exec = executor(store)
        val args = buildJsonObject {
            put("metric", "waist"); put("value", 83.0); put(
            "unit",
            "cm"
        ); put("logged_at", isoA)
        }.toString()
        run(exec, "log_measurement", args)
        val second = run(exec, "log_measurement", args)
        assertFalse(second.isError)
        assertEquals(
            "Waist already logged (idempotent retry): 83 cm [id: ${store.measurements.value.single().id}]",
            second.contentText,
        )
    }

    @Test
    fun `log_measurement tracks a metric that was hidden`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 83.0); put(
                "unit",
                "cm"
            ); put("logged_at", isoA)
            }.toString(),
        )
        assertFalse(r.isError)
        assertTrue(MetricKind.WAIST in store.settings.value.enabledMetricKinds())
    }

    @Test
    fun `log_measurement rejects values off the metric step grid`() = runTest {
        val exec = executor(repo())
        val r = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 83.03); put(
                "unit",
                "cm"
                )
            }.toString(),
        )
        assertTrue(r.isError)
        assertToolError(
            "83.03 cm is not on the 0.5 cm grid for Waist. Double-check the number.",
            r.contentText,
        )
    }

    @Test
    fun `log_measurement weight renders the weight-trends card`() = runTest {
        val store = repo()
        val exec = widgetsExecutor(store)
        val r = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "weight"); put("value", 75.0); put("unit", "kg"); put("logged_at", isoA)
            }.toString(),
        )
        assertFalse(r.contentText, r.isError)
        assertEquals(BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI, r.widgetUri)
        val payload = r.structuredContent!!.jsonObject
        assertEquals(dateA, payload["end_date"]!!.jsonPrimitive.content)
        assertEquals("kg", payload["unit"]!!.jsonPrimitive.content)
        assertEquals(30, payload["default_range"]!!.jsonPrimitive.int)
        val day = payload["days"]!!.jsonArray.single().jsonObject
        assertEquals(dateA, day["date"]!!.jsonPrimitive.content)
        assertEquals(75.0, day["weight"]!!.jsonPrimitive.double, 0.0)
    }

    @Test
    fun `log_measurement leaves the other metrics text-only even with widgets on`() = runTest {
        val store = repo()
        val exec = widgetsExecutor(store)
        val r = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 83.0); put("unit", "cm"); put("logged_at", isoA)
            }.toString(),
        )
        assertFalse(r.contentText, r.isError)
        assertNull(r.widgetUri)
        assertNull(r.structuredContent)
    }

    @Test
    fun `update_measurement pins the new value and the entry id`() = runTest {
        val store = repo()
        val exec = executor(store)
        val id = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 83.0); put("unit", "cm"); put("logged_at", isoA)
            }.toString(),
        ).let { store.measurements.value.single().id }
        val r = run(
            exec, "update_measurement",
            buildJsonObject { put("id", id); put("value", 84.0); put("unit", "cm") }.toString(),
        )
        assertFalse(r.contentText, r.isError)
        assertEquals("Measurement updated: Waist 84 cm [id: $id]", r.contentText)
        assertEquals(840.0, store.measurements.value.single().value, 0.0)
    }

    @Test
    fun `update_measurement re-types a mis-typed metric in place`() = runTest {
        val store = repo()
        val exec = executor(store)
        val id = run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 98.0); put("unit", "cm"); put("logged_at", isoA)
            }.toString(),
        ).let { store.measurements.value.single().id }

        val needsValue = run(
            exec, "update_measurement",
            buildJsonObject { put("id", id); put("metric", "hip") }.toString(),
        )
        assertTrue(needsValue.isError)
        assertToolError(
            "Pass value together with metric: the number means a different unit for hip.",
            needsValue.contentText,
        )

        val r = run(
            exec, "update_measurement",
            buildJsonObject {
                put("id", id); put("metric", "hip"); put("value", 98.0); put("unit", "cm")
            }.toString(),
        )
        assertFalse(r.contentText, r.isError)
        assertEquals("Measurement updated: Hip 98 cm (waist → hip) [id: $id]", r.contentText)
        assertEquals(MetricKind.HIP, store.measurements.value.single().metric)
    }

    @Test
    fun `update_measurement edits a weight row through the weight store projection`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "weight"); put("value", 75.0); put("unit", "kg"); put("logged_at", isoA)
            }.toString(),
        )
        val id = store.weight.value.single().id
        val r = run(
            exec, "update_measurement",
            buildJsonObject { put("id", id); put("value", 74.5); put("unit", "kg") }.toString(),
        )
        assertFalse(r.contentText, r.isError)
        assertEquals("Measurement updated: Weight 74.5 kg [id: $id]", r.contentText)
        assertEquals(74_500.0, store.weight.value.single().weightG, 0.0)
        assertEquals(74_500.0, store.measurements.value.single().value, 0.0)
    }

    @Test
    fun `delete_measurement deletes a weight row too`() = runTest {
        val store = repo()
        val exec = executor(store)
        run(
            exec, "log_measurement",
            buildJsonObject {
                put("metric", "weight"); put("value", 75.0); put("unit", "kg"); put("logged_at", isoA)
            }.toString(),
        )
        val id = store.weight.value.single().id
        app.frank.tools.ToolConfirmationGate.onUserTurnStart()
        assertTrue(
            run(
                exec, "delete_measurement",
                buildJsonObject { put("id", id) }.toString(),
            ).isError
        )
        app.frank.tools.ToolConfirmationGate.onUserTurnStart()
        val r = run(
            exec, "delete_measurement",
            buildJsonObject { put("id", id); put("confirm", true) }.toString(),
        )
        assertFalse(r.contentText, r.isError)
        assertEquals("Measurement entry deleted (id: $id).", r.contentText)
        assertTrue(store.weight.value.isEmpty())
        assertTrue(store.measurements.value.isEmpty())
    }

    @Test
    fun `get_body_composition empty state names both stores`() = runTest {
        val exec = executor(repo())
        val r = run(exec, "get_body_composition", """{"days":1,"end_date":"2026-07-01"}""")
        assertEquals(
            "No body measurements or weight logged between 2026-07-01 and 2026-07-01; log one with log_measurement.",
            r.contentText,
        )
    }

    @Test
    fun `get_body_composition pins the weight series and its trend`() = runTest {
        val store = repo()
        val weightId = store.logWeight(75_000.0, isoA, "").entry.id
        val exec = executor(store)
        val r = run(exec, "get_body_composition", """{"days":1,"end_date":"$dateA"}""")
        assertFalse(r.contentText, r.isError)
        assertEquals(
            "Weight, $dateA – $dateA:\n" +
                "## $dateA\n" +
                "- 75 kg at $isoA [id: $weightId]\n\n" +
                "Weight trend · $dateA to $dateA · logged days: 1\n\n" +
                "Latest: 75 kg (on $dateA)\n" +
                "Change over range: 0 kg (from 75 kg on $dateA)\n\n" +
                "Moving averages (smoothed):\n" +
                "  7-day: 75 kg\n" +
                "  14-day: 75 kg\n" +
                "  30-day: 75 kg\n\n" +
                "Range:\n" +
                "  Min: 75 kg (on $dateA)\n" +
                "  Max: 75 kg (on $dateA)\n\n" +
                "(Tip: set a target weight with set_nutrition_goals to track progress toward a goal.)\n\n" +
                "No height in the profile: BMI and WHtR zones are not shown.",
            r.contentText,
        )
    }

    @Test
    fun `get_body_composition skips a metric the user disabled`() = runTest {
        val store = repo()
        store.logMeasurement(MetricKind.WAIST, 830.0, isoA)
        val exec = executor(store)
        assertEquals(
            "No body measurements or weight logged between 2026-07-01 and 2026-07-01; log one with log_measurement.",
            run(exec, "get_body_composition", """{"days":1,"end_date":"2026-07-01"}""").contentText,
        )
    }

    @Test
    fun `get_body_composition reports readings and derived indexes`() = runTest {
        val store = repo()
        store.logWeight(75_000.0, isoA, "")
        val waistId = store.logMeasurement(MetricKind.WAIST, 830.0, isoA).entry.id
        val hipId = store.logMeasurement(MetricKind.HIP, 980.0, isoA).entry.id
        val fatId = store.logMeasurement(MetricKind.BODY_FAT, 185.0, isoA).entry.id
        store.setMetricEnabled(MetricKind.WAIST, true)
        store.setMetricEnabled(MetricKind.HIP, true)
        store.setMetricEnabled(MetricKind.BODY_FAT, true)
        val wristId = store.logMeasurement(MetricKind.WRIST, 175.0, isoA).entry.id
        store.setMetricEnabled(MetricKind.WRIST, true)
        val profile = HealthProfile(heightCm = 175f, sex = Sex.MALE)
        val exec = executor(store, profile)
        val r = run(exec, "get_body_composition", """{"days":1,"end_date":"$dateA"}""")
        assertFalse(r.isError)
        // Ids are part of the model-facing output: update_measurement and
        // delete_measurement address entries by id, so the listing must show them.
        assertTrue(
            r.contentText,
            r.contentText.contains(
                "Latest body measurements:\n" +
                    "  Waist: 83 cm (logged $dateA) [id: $waistId]\n" +
                    "  Hip: 98 cm (logged $dateA) [id: $hipId]\n" +
                    "  Body fat: 18.5 % (logged $dateA) [id: $fatId]\n" +
                    "  Wrist: 17.5 cm (logged $dateA) [id: $wristId]",
            ),
        )
        assertTrue(
            r.contentText,
            r.contentText.contains(
                "Derived indexes:\n" +
                    "  BMI 24.5 · normal (18.5–24.9 is normal)\n" +
                    "  WHtR 0.47 · in target (0.4–0.5)\n" +
                    "  WHR 0.85 · in the healthy range (below 0.9 for men)\n" +
                    "  RFM 21.8 % · fatness screen from height and waist (outperforms BMI against DXA)\n" +
                    "  Body fat: acceptable (ACE categories)\n" +
                    "  Frame: normosthenic (Solovyov index)",
            ),
        )
    }

    @Test
    fun `get_body_composition can skip the derived indexes`() = runTest {
        val store = repo()
        store.logMeasurement(MetricKind.WAIST, 830.0, isoA)
        store.setMetricEnabled(MetricKind.WAIST, true)
        val exec = executor(store, HealthProfile(heightCm = 175f))
        val r = run(
            exec,
            "get_body_composition",
            """{"days":1,"end_date":"2026-07-01","include_indexes":false}""",
        )
        assertFalse(r.contentText, r.isError)
        assertTrue(r.contentText.contains("Latest body measurements:"))
        assertFalse(r.contentText.contains("Derived indexes:"))
        assertFalse(r.contentText.contains("No height in the profile"))
    }

    @Test
    fun `get_body_composition calls out the missing profile pieces`() = runTest {
        val store = repo()
        store.logMeasurement(MetricKind.WAIST, 830.0, isoA)
        val waistId = store.measurements.value.single().id
        store.setMetricEnabled(MetricKind.WAIST, true)
        val exec = executor(store)
        val r = run(exec, "get_body_composition", """{"days":1,"end_date":"$dateA"}""")
        assertEquals(
            "Latest body measurements:\n" +
                "  Waist: 83 cm (logged $dateA) [id: $waistId]\n" +
                "\n" +
                "No height in the profile: BMI and WHtR zones are not shown.",
            r.contentText,
        )
    }

    @Test
    fun `get_measurements groups by metric newest first and exposes the ids`() = runTest {
        val store = repo()
        val exec = executor(store)
        store.logMeasurement(MetricKind.WAIST, 830.0, isoA)
        val newer = store.logMeasurement(MetricKind.WAIST, 820.0, "2026-07-02T08:00:00Z").entry
        val older = store.measurements.value.filter { it.metric == MetricKind.WAIST }
            .sortedByLoggedAt { it.loggedAtIso }.first()
        val fat = store.logMeasurement(MetricKind.BODY_FAT, 185.0, isoA).entry
        val first = dateInTz(Instant.parse(isoA), ZoneId.systemDefault())
        val next = dateInTz(Instant.parse("2026-07-02T08:00:00Z"), ZoneId.systemDefault())
        val r = run(exec, "get_measurements", """{"end_date":"2026-07-02"}""")
        assertFalse(r.isError)
        assertEquals(
            "Measurements, 2026-06-03 – 2026-07-02:\n\n" +
                "Waist:\n" +
                "  - 82 cm (logged $next) [id: ${newer.id}]\n" +
                "  - 83 cm (logged $first) [id: ${older.id}]\n\n" +
                "Body fat:\n" +
                "  - 18.5 % (logged $first) [id: ${fat.id}]",
            r.contentText,
        )
    }

    @Test
    fun `get_measurements filters by metric and pins the empty range`() = runTest {
        val store = repo()
        val exec = executor(store)
        store.logMeasurement(MetricKind.WAIST, 830.0, isoA)
        store.logMeasurement(MetricKind.HIP, 980.0, isoA)

        val waistOnly = run(exec, "get_measurements", """{"metric":"waist","end_date":"2026-07-01"}""")
        assertFalse(waistOnly.isError)
        assertTrue(waistOnly.contentText.contains("Waist:"))
        assertFalse(waistOnly.contentText.contains("Hip:"))

        assertEquals(
            "No measurements logged between 2026-05-03 and 2026-06-01.",
            run(
                exec,
                "get_measurements",
                """{"metric":"waist","end_date":"2026-06-01"}""",
            ).contentText,
        )

        // The kinds the other readers own are refused with a pointer, not listed.
        val weight = run(exec, "get_measurements", """{"metric":"weight"}""")
        assertTrue(weight.isError)
        assertToolError(
            "Weight entries are read with get_body_composition.",
            weight.contentText,
        )
        val steps = run(exec, "get_measurements", """{"metric":"steps"}""")
        assertTrue(steps.isError)
        assertToolError(
            "Health Connect activity metrics are read with get_activity_summary.",
            steps.contentText,
        )
        val unknown = run(exec, "get_measurements", """{"metric":"bicep"}""")
        assertTrue(unknown.isError)
        assertTrue(unknown.contentText.startsWith(ToolSchemas.ERROR_PREFIX + "Unknown metric: bicep"))
    }

    @Test
    fun `get_measurements accepts a single-day window and rejects zero`() = runTest {
        val store = repo()
        val exec = executor(store)
        store.logMeasurement(MetricKind.WAIST, 830.0, isoA)
        val single = run(exec, "get_measurements", """{"days":1,"end_date":"$dateA"}""")
        assertFalse(single.isError)
        assertTrue(single.contentText.startsWith("Measurements, $dateA – $dateA:"))

        val zero = run(exec, "get_measurements", """{"days":0}""")
        assertTrue(zero.isError)
        assertToolError("days out of range (1..365): 0", zero.contentText)
    }

    @Test
    fun `update_health_profile sets every scalar field and echoes a change`() = runTest {
        var profile = HealthProfile()
        val store = repo()
        val exec = executor(store, onUpdate = { transform -> profile = transform(profile) })

        val set = run(
            exec,
            "update_health_profile",
            buildJsonObject {
                put("height_cm", 180.0)
                put("birth_date", "1990-01-01")
                put("sex", "MALE")
                put("activity_level", "moderately_active")
                put("goal_direction", "lose")
            }.toString(),
        )
        assertFalse(set.contentText, set.isError)
        assertEquals(
            "Health profile updated.\n" +
                "Allergies: (none)\n" +
                "Conditions: (none)\n" +
                "Height: 180 cm\n" +
                "Birth date: 1990-01-01\n" +
                "Sex: male\n" +
                "Activity level: moderately_active\n" +
                "Goal direction: lose",
            set.contentText,
        )
        assertEquals(180f, profile.heightCm!!)
        assertEquals("1990-01-01", profile.birthDateIso)
        assertEquals(Sex.MALE, profile.sex)
        assertEquals(ActivityLevel.MODERATELY_ACTIVE, profile.activityLevel)
        assertEquals(GoalDirection.LOSE, profile.goalDirection)

        val changed = run(exec, "update_health_profile", """{"height_cm":175}""")
        assertFalse(changed.contentText, changed.isError)
        assertTrue(changed.contentText.contains("Height (was: 180 cm) → 175 cm"))
        // Omitted scalars keep their stored values.
        assertEquals(Sex.MALE, profile.sex)
        assertEquals(175f, profile.heightCm!!)
    }

    @Test
    fun `update_health_profile rejects an unknown enum and a future birth date`() = runTest {
        var profile = HealthProfile()
        val store = repo()
        val exec = executor(store, onUpdate = { transform -> profile = transform(profile) })

        val badSex = run(exec, "update_health_profile", """{"sex":"other"}""")
        assertTrue(badSex.isError)
        assertToolError("Invalid sex: other (expected male, female, unspecified)", badSex.contentText)

        val future = run(exec, "update_health_profile", """{"birth_date":"2999-01-01"}""")
        assertTrue(future.isError)
        assertToolError("birth_date must be in the past: 2999-01-01", future.contentText)

        val nothing = run(exec, "update_health_profile", "{}")
        assertTrue(nothing.isError)
        assertTrue(nothing.contentText.startsWith(ToolSchemas.ERROR_PREFIX + "Nothing to update"))
        assertEquals(HealthProfile(), profile)
    }
    /** Every failure tool result leaves the dispatch funnel with
     *  [ToolSchemas.ERROR_PREFIX]; pin the message itself, not a copy of the prefix. */
    private fun assertToolError(expected: String, actual: String) {
        assertTrue("was: " + actual, actual.startsWith(ToolSchemas.ERROR_PREFIX))
        assertEquals(expected, actual.removePrefix(ToolSchemas.ERROR_PREFIX))
    }
}
