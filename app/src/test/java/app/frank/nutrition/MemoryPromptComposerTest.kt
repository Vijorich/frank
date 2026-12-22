package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryPromptComposerTest {

    private fun entry(
        text: String,
        createdAtIso: String,
        id: String = "12345678-aaaa-bbbb-cccc-ddddeeeeffff"
    ) =
        MemoryEntry(id = id, text = text, createdAtIso = createdAtIso)

    @Test
    fun `empty memory composes nothing`() {
        assertEquals("", MemoryPromptComposer.compose(emptyList()))
    }

    @Test
    fun `entries render newest first with short ids in brackets`() {
        val block = MemoryPromptComposer.compose(
            listOf(
                entry(
                    "newer fact",
                    "2026-08-02T10:00:00Z",
                    id = "87654321-0000-0000-0000-000000000000"
                ),
                entry(
                    "older fact",
                    "2026-08-01T10:00:00Z",
                    id = "12345678-0000-0000-0000-000000000000"
                ),
            ),
        )
        val newerIdx = block.indexOf("87654321")
        val olderIdx = block.indexOf("12345678")
        assertTrue(newerIdx in 0 until olderIdx)
        assertTrue(block.contains("- [87654321] newer fact"))
        assertTrue(block.contains("- [12345678] older fact"))
    }

    @Test
    fun `over budget drops the oldest whole entries instead of cutting a line`() {
        val entries = (60 downTo 1).map { i ->
            entry(
                "fact number $i with some padding text",
                String.format("2026-01-01T00:%02d:00Z", 61 - i)
            )
                .copy(id = String.format("%08x-0000-0000-0000-000000000000", i))
        }
        val block = MemoryPromptComposer.compose(entries)
        assertTrue(block.contains("fact number 60"))
        assertFalse(block.contains("fact number 1 with"))
        assertFalse(block.contains("\uFFFD"))
        assertTrue(block.length <= 4000 + 500)
        val rendered = MemoryPromptComposer.render(entries)
        assertEquals(block, rendered.text)
        assertEquals(60, rendered.totalCount)
        assertTrue("budget must drop entries", rendered.sentCount in 1 until 60)
        assertEquals(rendered.sentCount, MemoryPromptComposer.sentCount(entries))
    }

    @Test
    fun `sent count equals total when every fact fits`() {
        val entries = (1..3).map { i ->
            entry("fact $i", "2026-01-01T00:0$i:00Z")
                .copy(id = String.format("%08x-0000", i).padEnd(36, '0'))
        }
        val rendered = MemoryPromptComposer.render(entries)
        assertEquals(3, rendered.sentCount)
        assertEquals(3, rendered.totalCount)
        assertEquals(0, MemoryPromptComposer.sentCount(emptyList()))
    }

    @Test
    fun `total budget never exceeded by whole lines`() {
        val longText = "x".repeat(300)
        val entries = (1..30).map { i ->
            entry("$longText $i", "2026-01-01T00:00:00Z").copy(
                id = String.format("%08x-0000", i).padEnd(36, '0')
            )
        }
        val block = MemoryPromptComposer.compose(entries)
        assertTrue(block.length <= 4000)
    }

    @Test
    fun `control characters are stripped but text is not truncated under the cap`() {
        val fact = "likes\u200B oats\tand tea"
        val block = MemoryPromptComposer.compose(listOf(entry(fact, "2026-08-01T10:00:00Z")))
        assertTrue(block.contains("likes oats and tea"))
        val maxFact = "y".repeat(NutritionRepository.MAX_MEMORY_TEXT_LEN)
        assertTrue(
            MemoryPromptComposer.compose(listOf(entry(maxFact, "2026-08-01T10:00:00Z")))
                .contains(maxFact)
        )
    }

    @Test
    fun `block carries only fact lines - instructions live in the template`() {
        val block = MemoryPromptComposer.compose(listOf(entry("f", "2026-08-01T10:00:00Z")))
        assertTrue(block.startsWith("- ["))
        assertFalse(block.contains("remember_fact"))
        assertFalse(block.contains("forget_fact"))
        assertFalse(block.contains("update_fact"))
        assertFalse(block.contains("coach remembers"))
        assertFalse(block.endsWith("\n"))
    }
}
