package app.frank.chatvm

import app.frank.context.ContextBlock
import app.frank.context.ContextTemplates
import app.frank.context.PromptVariables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPromptComposerTest {

    private fun defaults() = ContextBlock.entries.associateWith { ContextTemplates.defaultFor(it) }

    private fun vars(
        username: String = "Alex",
        allergies: List<String> = listOf("peanuts"),
        memoryBlock: String = "- [a1] Likes coffee.",
        weeklySnapshot: String? = "Week avg 2100 kcal",
        widgetsStatus: String = "User enabled in-chat widgets: render ui cards",
    ) = PromptVariables(
        username = username,
        allergies = allergies,
        memoryBlock = memoryBlock,
        weeklySnapshot = weeklySnapshot,
        widgetsStatus = widgetsStatus,
    )

    private fun compose(
        templates: Map<ContextBlock, String> = defaults(),
        vars: PromptVariables = vars(),
        enabled: Set<ContextBlock> = ContextBlock.entries.toSet(),
    ) = SystemPromptComposer.compose(templates, vars, enabled)

    @Test
    fun `with every block disabled nothing is composed`() {
        assertEquals("", compose(enabled = emptySet()))
    }

    @Test
    fun `disabled blocks are excluded while enabled ones render`() {
        val out = compose(enabled = setOf(ContextBlock.PROFILE))
        assertTrue(out.contains("About the user"))
        assertTrue(out.contains("Allergies: peanuts"))
        assertFalse(out.contains("Today is"))
        assertFalse(out.contains("What the coach remembers"))
        assertFalse(out.contains("Current weekly nutrition summary"))
    }

    @Test
    fun `enabled block without content does not leak its header`() {
        val out = compose(
            enabled = setOf(ContextBlock.MEMORY, ContextBlock.PROFILE),
            vars = PromptVariables(),
        )
        assertFalse(out.contains("What the coach remembers"))
        assertFalse(out.contains("About the user"))
        assertEquals("", out)
    }

    @Test
    fun `template resolving to blank is dropped`() {
        val out = compose(
            templates = defaults() + (ContextBlock.WEEKLY to "{{WEEKLY_SNAPSHOT}}"),
            vars = vars(weeklySnapshot = null, widgetsStatus = ""),
        )
        assertFalse(out.contains("Current weekly nutrition summary"))
    }

    @Test
    fun `weekly block composes the snapshot while widget status rides with system data`() {
        val out = compose(enabled = setOf(ContextBlock.WEEKLY))
        assertTrue(out.contains("Current weekly nutrition summary"))
        assertTrue(out.contains("Week avg 2100 kcal"))
        // Widget mode must not depend on the weekly toggle — it lives in SYSTEM_DATA.
        assertFalse(out.contains("User enabled in-chat widgets: render ui cards"))

        val system = compose(enabled = setOf(ContextBlock.SYSTEM_DATA))
        assertTrue(system.contains("User enabled in-chat widgets: render ui cards"))
    }

    @Test
    fun `stable blocks come first and the volatile date block last`() {
        val out = compose()
        val p = out.indexOf("About the user")
        val m = out.indexOf("What the coach remembers")
        val w = out.indexOf("Current weekly nutrition summary")
        val s = out.indexOf("Today is")
        assertTrue(p in 0 until m && m < w && w < s)
    }

    @Test
    fun `blank sections are skipped so no leading or trailing separators remain`() {
        val out = compose(enabled = setOf(ContextBlock.MEMORY))
        assertFalse(out.startsWith("\n\n"))
        assertFalse(out.endsWith("\n\n"))
    }
}
