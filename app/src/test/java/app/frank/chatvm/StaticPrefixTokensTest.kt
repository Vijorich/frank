package app.frank.chatvm

import app.frank.llm.ToolDef
import app.frank.llm.ToolFunctionDef
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class StaticPrefixTokensTest {

    private fun def(name: String) = ToolDef(
        function = ToolFunctionDef(name = name, description = name, parameters = buildJsonObject {}),
    )

    private val logMeal = def("log_meal")
    private val remember = def("remember_fact")

    @Test
    fun `an unchanged prompt and tool set is counted once`() = runTest {
        val memo = StaticPrefixTokens()
        var calls = 0
        repeat(3) {
            val tokens = memo.count("prompt", listOf(logMeal)) { _, _ -> calls++; 42 }
            assertEquals(42, tokens)
        }
        assertEquals(1, calls)
    }

    @Test
    fun `a grown prompt is re-counted — a mid-turn remember_fact must not stay stale`() = runTest {
        val memo = StaticPrefixTokens()
        var calls = 0
        memo.count("short", listOf(logMeal)) { _, _ -> calls++; 10 }
        val grown = memo.count("short\n\nKnown facts: likes oats", listOf(logMeal)) { _, _ ->
            calls++
            99
        }
        assertEquals(99, grown)
        assertEquals(2, calls)
        // And the refresh is memoized again for the rounds after it.
        memo.count("short\n\nKnown facts: likes oats", listOf(logMeal)) { _, _ -> calls++; 0 }
        assertEquals(2, calls)
    }

    @Test
    fun `a changed tool set is re-counted`() = runTest {
        val memo = StaticPrefixTokens()
        var calls = 0
        memo.count("prompt", listOf(logMeal)) { _, _ -> calls++; 10 }
        val afterToggle = memo.count("prompt", listOf(logMeal, remember)) { _, _ -> calls++; 25 }
        assertEquals(25, afterToggle)
        assertEquals(2, calls)
    }

    @Test
    fun `reset starts a new turn`() = runTest {
        val memo = StaticPrefixTokens()
        var calls = 0
        memo.count("prompt", listOf(logMeal)) { _, _ -> calls++; 10 }
        memo.reset()
        memo.count("prompt", listOf(logMeal)) { _, _ -> calls++; 11 }
        assertEquals(2, calls)
    }
}
