package app.frank.nutrition

import app.frank.chatvm.ToolResultData
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.tools.ToolSchemas
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/** set_units is the whole weight group since body-weight writes merged into
 *  log_measurement: it reads when called empty and writes only the named unit. */
@RunWith(RobolectricTestRunner::class)
class WeightToolsPinningTest {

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

    @Test
    fun `set_units with no field reads both units without writing`() = runTest {
        val store = repo()
        store.updateSettings { it.copy(weightUnit = "lb", lengthUnit = "in") }
        val exec = executor(store)
        val defaultLength = NutritionFormats.defaultLengthUnit(Locale.getDefault())

        val read = run(exec, "set_units")
        assertFalse(read.isError)
        assertEquals("Weight unit: lb.\nLength unit: in.", read.contentText)

        // A reset pair reads exactly like the unset state.
        store.updateSettings { it.copy(weightUnit = null, lengthUnit = null) }
        assertEquals(
            "Weight unit: not set (logging body weight needs an explicit unit).\n" +
                "Length unit: app default ($defaultLength).",
            run(exec, "set_units").contentText,
        )
    }

    @Test
    fun `weight unit preference round trip pins both unit lines`() = runTest {
        val store = repo()
        val exec = executor(store)
        val defaultLength = NutritionFormats.defaultLengthUnit(Locale.getDefault())

        assertEquals(
            "Weight unit: not set (logging body weight needs an explicit unit).\n" +
                "Length unit: app default ($defaultLength).",
            run(exec, "set_units").contentText,
        )

        val set = run(exec, "set_units", """{"weight":"lb","length":"in"}""")
        assertFalse(set.isError)
        assertEquals("Units updated.\nWeight unit: lb.\nLength unit: in.", set.contentText)
        assertEquals("lb", store.settings.value.weightUnit)
        assertEquals("in", store.settings.value.lengthUnit)

        // Only the named unit changes; the other keeps its stored value.
        assertEquals(
            "Units updated.\nWeight unit: kg.\nLength unit: in.",
            run(exec, "set_units", """{"weight":"kg"}""").contentText,
        )

        // JSON null resets one preference and leaves the other alone.
        assertEquals(
            "Units updated.\nWeight unit: not set (logging body weight needs an explicit unit).\n" +
                "Length unit: in.",
            run(exec, "set_units", """{"weight":null}""").contentText,
        )
        assertNull(store.settings.value.weightUnit)

        assertEquals(
            "Units updated.\nWeight unit: not set (logging body weight needs an explicit unit).\n" +
                "Length unit: app default ($defaultLength).",
            run(exec, "set_units", """{"length":null}""").contentText,
        )
        assertNull(store.settings.value.lengthUnit)
    }

    @Test
    fun `set_units rejects unknown units`() = runTest {
        val exec = executor(repo())
        val badWeight = run(exec, "set_units", """{"weight":"stone"}""")
        assertTrue(badWeight.isError)
        assertToolError("weight must be 'kg' or 'lb'", badWeight.contentText)

        val badLength = run(exec, "set_units", """{"length":"m"}""")
        assertTrue(badLength.isError)
        assertToolError("length must be 'cm' or 'in'", badLength.contentText)
    }

    @Test
    fun `the retired weight tools are gone from the surface`() = runTest {
        val exec = executor(repo())
        val names = exec.registry.defs().map { it.function.name }
        listOf(
            "log_weight", "update_weight", "delete_weight",
            "get_weight_by_date_range", "get_weight_trends", "get_units", "get_weight_today",
            "get_weight_unit", "set_weight_unit",
        ).forEach { retired ->
            assertFalse("$retired must be gone", names.contains(retired))
        }
        assertTrue(names.contains("set_units"))
    }
    /** Every failure tool result leaves the dispatch funnel with
     *  [ToolSchemas.ERROR_PREFIX]; pin the message itself, not a copy of the prefix. */
    private fun assertToolError(expected: String, actual: String) {
        assertTrue("was: " + actual, actual.startsWith(ToolSchemas.ERROR_PREFIX))
        assertEquals(expected, actual.removePrefix(ToolSchemas.ERROR_PREFIX))
    }
}
