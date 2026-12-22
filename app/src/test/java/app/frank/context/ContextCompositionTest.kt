package app.frank.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The seam the wire and the token sheet share: which context blocks compose, and in what
 * order. The prompt composer test pins the joined text; this pins the list [ContextUsage]
 * counts.
 */
class ContextCompositionTest {

    private fun defaults() = ContextBlock.entries.associateWith { ContextTemplates.defaultFor(it) }

    private fun blocks(
        vars: PromptVariables = PromptVariables(),
        enabled: Set<ContextBlock> = ContextBlock.entries.toSet(),
    ) = composedBlockTexts(defaults(), vars, enabled)

    @Test
    fun `stable blocks come first and the volatile date block last`() {
        val vars = PromptVariables(
            username = "Alex",
            memoryBlock = "- [a1] Likes coffee.",
            weeklySnapshot = "Week avg 2100 kcal",
        )
        assertEquals(
            listOf(
                ContextBlock.PROFILE,
                ContextBlock.MEMORY,
                ContextBlock.WEEKLY,
                ContextBlock.SYSTEM_DATA,
            ),
            blocks(vars).map { it.first },
        )
    }

    @Test
    fun `an enabled block with nothing to say is not composed`() {
        // Blank profile and no remembered facts: only the two blocks that always have
        // text survive. The sheet counts from this list, so no stray header is billed.
        assertEquals(
            listOf(ContextBlock.WEEKLY, ContextBlock.SYSTEM_DATA),
            blocks().map { it.first },
        )
    }

    @Test
    fun `a disabled block never composes`() {
        val vars = PromptVariables(username = "Alex", memoryBlock = "- [a1] Likes coffee.")
        assertTrue(blocks(vars, enabled = emptySet()).isEmpty())
        assertEquals(
            listOf(ContextBlock.MEMORY),
            blocks(vars, enabled = setOf(ContextBlock.MEMORY)).map { it.first },
        )
    }

    @Test
    fun `a template that resolves to blank is dropped`() {
        val templates = defaults() + (ContextBlock.WEEKLY to "{{WEEKLY_SNAPSHOT}}")
        assertTrue(
            composedBlockTexts(templates, PromptVariables(), setOf(ContextBlock.WEEKLY)).isEmpty(),
        )
    }

    @Test
    fun `composed text carries no unresolved placeholder`() {
        val text = blocks(PromptVariables(username = "Alex")).joinToString("\n\n") { it.second }
        assertFalse(text.contains("{{"))
        assertTrue(text.contains("Alex"))
    }
}
