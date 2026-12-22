package app.frank.context

import app.frank.llm.ToolDef
import app.frank.llm.ToolFunctionDef
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class ContextUsageTest {

    private val counter = TokenCounter.approximate()

    private fun usage(total: Int, budget: Int?) = ContextUsage(
        personaTokens = 0,
        blockTokens = emptyMap(),
        userTokens = 0,
        assistantTokens = 0,
        toolResultTokens = 0,
        toolDefsTokens = 0,
        imageTokens = 0,
        total = total,
        budget = budget,
        percent = budget?.let { ((total.toFloat() / it) * 100).roundToInt().coerceIn(0, 100) },
    )

    private val png1x1 =
        "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="

    private fun message(role: String, text: String, images: Int = 0, dataUrls: List<String> = emptyList()) =
        ContextUsageMessage(
            role = role,
            text = text,
            imageCount = images,
            images = dataUrls.ifEmpty { List(images) { png1x1 } },
        )

    private fun compute(
        messages: List<ContextUsageMessage>,
        budget: Int? = null,
        personaPrompt: String = "",
    ) = computeContextUsage(
        counter = counter,
        personaPrompt = personaPrompt,
        templates = emptyMap(),
        vars = PromptVariables(),
        messages = messages,
        toolDefs = emptyList(),
        budget = budget,
    )

    @Test
    fun `roles are summed independently`() {
        val result = compute(
            listOf(
                message("user", "hello"),
                message("user", "again"),
                message("assistant", "hi"),
                message("tool", "result"),
            ),
        )
        assertEquals(counter.count("hello") + counter.count("again"), result.userTokens)
        assertEquals(counter.count("hi"), result.assistantTokens)
        assertEquals(counter.count("result"), result.toolResultTokens)
    }

    @Test
    fun `stored reasoning is not counted — it never goes on the wire`() {
        val without = compute(listOf(message("assistant", "hi")))
        val withReasoning = compute(listOf(message("assistant", "hi"), message("assistant", "")))
        assertEquals(without.assistantTokens, withReasoning.assistantTokens)
    }

    @Test
    fun `image tokens use the header-based estimate, not a flat per-photo cost`() {
        // Two 1x1 PNGs: w*h/750 + 85 overhead = 85 tokens each, NOT 2805 each —
        // the same estimate the wire path (MessageMapper) applies.
        val result = compute(listOf(message("user", "", images = 2)))
        assertEquals(170, result.imageTokens)
        // A message with a count but no image strings keeps the flat fallback.
        val countedOnly = compute(
            listOf(ContextUsageMessage(role = "user", text = "", imageCount = 1)),
        )
        assertEquals(2805, countedOnly.imageTokens)
    }

    @Test
    fun `total sums all components`() {
        val result = compute(
            listOf(message("user", "hello"), message("user", "", images = 1)),
            personaPrompt = "persona",
        )
        val expected = result.personaTokens + result.blockTokens.values.sum() +
            result.userTokens + result.assistantTokens + result.toolResultTokens +
            result.toolDefsTokens + result.imageTokens
        assertEquals(expected, result.total)
        assertEquals(counter.count("persona"), result.personaTokens)
    }

    @Test
    fun `percent clamped and null without budget`() {
        val big = usage(200, budget = 100)
        assertEquals(100, big.percent)
        assertEquals(50, usage(50, budget = 100).percent)
        assertNull(usage(200, budget = null).percent)
    }

    @Test
    fun `percent matches total over budget`() {
        val result = compute(listOf(message("user", "hello world")), budget = 10_000)
        val expected = ((result.total.toFloat() / 10_000) * 100).roundToInt()
        assertEquals(expected, result.percent)
    }

    @Test
    fun `percent rounds instead of truncating`() {
        // 79.6 % of the window used to read "79 %" while the 80 % warning was about
        // to fire; it now reads 80. The clamp still holds at both ends.
        assertEquals(80, usage(796, budget = 1000).percent)
        assertEquals(0, usage(4, budget = 1000).percent)
        assertEquals(100, usage(1001, budget = 1000).percent)
    }

    @Test
    fun `warn threshold is inclusive at eighty percent`() {
        assertFalse(shouldWarnContext(usage(79, budget = 100)))
        assertTrue(shouldWarnContext(usage(80, budget = 100)))
        assertTrue(shouldWarnContext(usage(120, budget = 100)))
        assertFalse(shouldWarnContext(usage(120, budget = null)))
    }

    @Test
    fun `disabled blocks cost zero tokens so the total matches the wire`() {
        val all = computeContextUsage(
            counter = counter,
            personaPrompt = "",
            templates = mapOf(ContextBlock.MEMORY to "Known facts: {{MEMORY}}"),
            vars = PromptVariables(),
            messages = emptyList(),
            toolDefs = emptyList(),
            budget = null,
            enabledBlocks = ContextBlock.entries.toSet(),
        )
        val someOff = computeContextUsage(
            counter = counter,
            personaPrompt = "",
            templates = mapOf(ContextBlock.MEMORY to "Known facts: {{MEMORY}}"),
            vars = PromptVariables(),
            messages = emptyList(),
            toolDefs = emptyList(),
            budget = null,
            enabledBlocks = setOf(ContextBlock.SYSTEM_DATA),
        )
        // Every block keeps a row (the sheet reads it by key) but only the enabled one
        // carries tokens.
        assertTrue(someOff.blockTokens.keys == ContextBlock.entries.toSet())
        assertEquals(0, someOff.blockTokens.getValue(ContextBlock.MEMORY))
        assertTrue(someOff.blockTokens.getValue(ContextBlock.SYSTEM_DATA) > 0)
        assertTrue(someOff.total < all.total)
        assertEquals(someOff.total, someOff.blockTokens.values.sum())
    }

    @Test
    fun `tool defs and custom block templates carry their own tokens`() {
        val tools = listOf(
            ToolDef(
                function = ToolFunctionDef(
                    name = "log_meal",
                    description = "Log a meal into the diary",
                    parameters = buildJsonObject { put("type", JsonPrimitive("object")) },
                ),
            ),
        )
        val result = computeContextUsage(
            counter = counter,
            personaPrompt = "",
            templates = mapOf(ContextBlock.MEMORY to "Known facts: {{MEMORY}}"),
            vars = PromptVariables(memoryBlock = "- [a1] Likes coffee."),
            messages = emptyList(),
            toolDefs = tools,
            budget = null,
        )
        assertEquals(counter.toolDefTokens(tools), result.toolDefsTokens)
        assertTrue("tool defs must cost tokens", result.toolDefsTokens > 0)
        assertTrue(
            "custom block template must cost tokens",
            result.blockTokens.getValue(ContextBlock.MEMORY) > 0,
        )
        assertTrue(
            "a token entry is produced for every context block",
            result.blockTokens.keys == ContextBlock.entries.toSet(),
        )
        assertTrue(
            "blocks total into the usage total",
            result.total >= result.toolDefsTokens + result.blockTokens.values.sum(),
        )
    }

    @Test
    fun `an enabled block with nothing to say costs no tokens`() {
        // Blank profile and no remembered facts: the composer sends no header for them,
        // so the sheet must not bill the sheet's own template either.
        val result = computeContextUsage(
            counter = counter,
            personaPrompt = "",
            templates = mapOf(ContextBlock.MEMORY to "Known facts: {{MEMORY}}"),
            vars = PromptVariables(),
            messages = emptyList(),
            toolDefs = emptyList(),
            budget = null,
            enabledBlocks = ContextBlock.entries.toSet(),
        )
        assertEquals(0, result.blockTokens.getValue(ContextBlock.MEMORY))
        assertEquals(0, result.blockTokens.getValue(ContextBlock.PROFILE))
        assertTrue(result.blockTokens.getValue(ContextBlock.SYSTEM_DATA) > 0)
    }

    @Test
    fun `block tokens are the composed text's own count`() {
        val templates = mapOf(ContextBlock.MEMORY to "Known facts: {{MEMORY}}")
        val vars = PromptVariables(username = "Alex", memoryBlock = "- [a1] Likes coffee.")
        val result = computeContextUsage(
            counter = counter,
            personaPrompt = "",
            templates = templates,
            vars = vars,
            messages = emptyList(),
            toolDefs = emptyList(),
            budget = null,
        )
        val composed = composedBlockTexts(templates, vars, ContextBlock.entries.toSet())
            .associate { (block, text) -> block to counter.count(text) }
        assertEquals(composed, result.blockTokens.filterValues { it > 0 })
    }
}
