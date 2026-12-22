package app.frank.nutrition

import app.frank.chatvm.ToolResultData
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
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

@RunWith(RobolectricTestRunner::class)
class SettingsToolsPinningTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class RecordingWidgets : WidgetsDisplayPort {
        var lastSet: Boolean? = null
        var current = false
        override fun isEnabled(): Boolean = current
        override fun setEnabled(on: Boolean) {
            lastSet = on
            current = on
        }
    }

    private lateinit var widgets: RecordingWidgets

    private fun repo(): NutritionRepository = nutritionRepoForTest()

    private fun executor(store: NutritionRepository): NutritionToolExecutor {
        widgets = RecordingWidgets()
        return nutritionExecutorForTest(
            repo = store,
            exportDir = tmp.newFolder(),
            widgets = widgets,
        )
    }

    private suspend fun run(
        exec: NutritionToolExecutor,
        name: String,
        args: String = "{}"
    ): ToolResultData = runNutritionTool(exec, name, args)

    private fun assertWithClock(prefix: String, text: String) {
        val marker = "Local time now:"
        val idx = text.indexOf(marker)
        assertTrue("expected a clock line in: $text", idx >= 0)
        assertEquals(prefix, text.take(idx))
        val clock = text.drop(idx)
        assertTrue(
            Regex("$marker \\S+ \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} \\(\\S+\\)\\. UTC now: \\S+\\.").matches(
                clock
            )
        )
    }

    @Test
    fun `set_timezone confirms and appends clock`() = runTest {
        val exec = executor(repo())
        val r =
            run(exec, "set_timezone", buildJsonObject { put("timezone", "Europe/Kiev") }.toString())
        assertFalse(r.isError)
        assertWithClock("Timezone set to Europe/Kiev. ", r.contentText)
    }

    @Test
    fun `set_timezone rejects unknown zone`() = runTest {
        val exec = executor(repo())
        val r = run(
            exec,
            "set_timezone",
            buildJsonObject { put("timezone", "Mars/Olympus") }.toString()
        )
        assertTrue(r.isError)
        assertEquals("Error: Unknown timezone: Mars/Olympus", r.contentText)
    }

    @Test
    fun `get_timezone is gone and get_current_time carries the zone id`() = runTest {
        val store = repo()
        store.updateSettings { it.copy(timezone = "Europe/Kiev") }
        val exec = executor(store)

        val gone = run(exec, "get_timezone")
        assertTrue(gone.isError)
        assertEquals("Error: unknown tool: get_timezone", gone.contentText)

        val clock = run(exec, "get_current_time").contentText
        assertFalse(clock, clock.isEmpty())
        assertTrue("zone id missing from: $clock", clock.contains("(Europe/Kiev)."))
    }

    @Test
    fun `get_current_time returns clock line`() = runTest {
        val exec = executor(repo())
        val r = run(exec, "get_current_time")
        assertFalse(r.isError)
        assertWithClock("", r.contentText)
    }

    @Test
    fun `widget display round trip uses the read-only echo`() = runTest {
        val exec = executor(repo())
        val off = run(exec, "set_widget_display", "{}").contentText
        assertEquals("In-chat widgets are disabled.", off)

        val enable =
            run(exec, "set_widget_display", buildJsonObject { put("enabled", true) }.toString())
        assertEquals(false, enable.isError)
        assertEquals("In-chat widgets enabled.", enable.contentText)
        assertEquals(true, widgets.lastSet)

        // An omitted enabled is a pure read: nothing is written.
        widgets.lastSet = null
        assertEquals("In-chat widgets are enabled.", run(exec, "set_widget_display", "{}").contentText)
        assertNull(widgets.lastSet)

        // An explicit null behaves the same way.
        assertEquals(
            "In-chat widgets are enabled.",
            run(exec, "set_widget_display", """{"enabled":null}""").contentText,
        )
        assertNull(widgets.lastSet)

        val disable =
            run(exec, "set_widget_display", buildJsonObject { put("enabled", false) }.toString())
        assertEquals("In-chat widgets disabled.", disable.contentText)
        assertEquals(false, widgets.lastSet)
    }

    @Test
    fun `get_widget_display is gone`() = runTest {
        val exec = executor(repo())
        assertFalse(exec.registry.defs().any { it.function.name == "get_widget_display" })
        val gone = run(exec, "get_widget_display")
        assertTrue(gone.isError)
        assertEquals("Error: unknown tool: get_widget_display", gone.contentText)
    }

    @Test
    fun `set_widget_display rejects a non-boolean enabled`() = runTest {
        val exec = executor(repo())
        val r = run(exec, "set_widget_display", """{"enabled":"yes"}""")
        assertTrue(r.isError)
        assertEquals("Error: enabled must be a boolean", r.contentText)
        assertNull(widgets.lastSet)
    }

    @Test
    fun `set_timezone description re-attributes stored water and weight days but pins meal days`() = runTest {
        val exec = executor(repo())
        val description = exec.registry.defs()
            .single { it.function.name == "set_timezone" }
            .function.description
        assertTrue(
            description,
            description.contains(
                "re-attributes which diary day already-stored water, weight and measurement entries fall on",
            ),
        )
        assertTrue(description, description.contains("Logged meals keep the diary day they were logged on"))
        assertFalse(description, description.contains("which diary day already-stored entries fall on"))
    }
}
