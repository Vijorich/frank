package app.frank.nutrition

import app.frank.chatvm.ToolResultData
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class GetActivitySummaryTest {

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
        profileProvider = { null },
    )

    private suspend fun run(
        exec: NutritionToolExecutor,
        name: String,
        args: String = "{}"
    ): ToolResultData =
        exec.execute(ToolCall(id = "t1", function = FunctionCall(name, args)))

    @Test
    fun `empty state points to the Health Connect screen`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(exec, "get_activity_summary")
        assertFalse(r.isError)
        assertTrue(r.contentText.contains("No steps, sleep or active minutes imported yet"))
    }

    @Test
    fun `summarizes imported days with averages`() = runTest {
        val store = repo()
        store.setMetricEnabled(MetricKind.STEPS, true)
        store.setMetricEnabled(MetricKind.SLEEP_MINUTES, true)
        store.setMetricEnabled(MetricKind.ACTIVE_MINUTES, true)
        val now = Instant.now().toString()
        store.logMeasurement(MetricKind.STEPS, 8_234.0, now, "hc:steps:1")
        store.logMeasurement(MetricKind.SLEEP_MINUTES, 432.0, now, "hc:sleep:1")
        store.logMeasurement(MetricKind.ACTIVE_MINUTES, 43.0, now, "hc:active:1")
        val exec = executor(store)

        val r = run(exec, "get_activity_summary", buildJsonObject { put("days", 2) }.toString())

        assertFalse(r.isError)
        assertTrue(r.contentText.contains("8234 steps"))
        assertTrue(r.contentText.contains("7 h 12 min sleep"))
        assertTrue(r.contentText.contains("43 min active"))
        assertTrue(r.contentText.contains("Averages over logged days"))
    }

    @Test
    fun `log_measurement refuses read-only Health Connect metrics`() = runTest {
        val store = repo()
        val exec = executor(store)
        val r = run(
            exec, "log_measurement",
            buildJsonObject { put("metric", "steps"); put("value", 5000.0) }.toString(),
        )
        assertTrue(r.isError)
        assertTrue(r.contentText.contains("imported read-only from Health Connect"))
        assertTrue(store.measurements.value.isEmpty())
    }

    @Test
    fun `activity and expenditure descriptions cross-reference each other`() {
        val exec = executor(repo())
        val byName = exec.registry.defs().associateBy { it.function.name }
        assertTrue(
            "activity summary must point at get_energy_expenditure",
            byName.getValue("get_activity_summary").function.description
                .contains("For total daily energy expenditure use get_energy_expenditure"),
        )
        assertTrue(
            "energy expenditure must point at get_activity_summary",
            byName.getValue("get_energy_expenditure").function.description
                .contains("For day-by-day activity detail use get_activity_summary"),
        )
    }
}
