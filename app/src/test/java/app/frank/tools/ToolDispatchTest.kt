package app.frank.tools

import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.llm.ToolDef
import app.frank.llm.ToolFunctionDef
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one dispatch path both executors delegate to: the refusal ladder is pinned
 *  here so a confirmation-policy change cannot regress independently per executor. */
class ToolDispatchTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun call(args: String, name: String = "log_meal") =
        ToolCall(id = "t1", type = "function", function = FunctionCall(name, args))

    private fun fakeTool(
        name: String,
        schema: JsonObject = ToolSchemas.obj(
            "confirm" to ToolSchemas.bool("confirm"),
            "id" to ToolSchemas.str("id"),
            "a" to ToolSchemas.str("a"),
            "amount" to ToolSchemas.num("amount"),
        ),
    ): Tool =
        object : Tool {
            override val name = name
            override val def = ToolDef(function = ToolFunctionDef(name, name, schema))
            override suspend fun execute(args: JsonObject) = ToolResult("ok")
        }

    private fun toolFor(name: String): Tool = fakeTool(name)

    @Test
    fun `happy path runs the tool and maps every result field`() = runTest {
        val outcome = dispatchToolCall(
            call = call("""{"a":1}"""),
            gate = ConfirmationGateState(),
            json = json,
            awaitReady = {},
            toolFor = { name -> if (name == "log_meal") fakeTool(name) else null },
            executeTool = { tool, args ->
                assertEquals("log_meal", tool.name)
                ToolCallOutcome("ok", isError = false, widgetUri = "w://x", structuredContent = args)
            },
        )
        assertEquals("ok", outcome.text)
        assertFalse(outcome.isError)
        assertEquals("w://x", outcome.widgetUri)
        assertTrue(outcome.structuredContent is JsonObject)
    }

    @Test
    fun `a self-confirm after a refusal in the same turn never reaches the tool`() = runTest {
        val gate = ConfirmationGateState()
        gate.onUserTurnStart()
        gate.markRefused(ToolSchemas.pendingRequest("log_meal", JsonObject(emptyMap())))
        var executed = false
        val outcome = dispatchToolCall(
            call = call("""{"confirm": true}"""),
            gate = gate,
            json = json,
            awaitReady = {},
            toolFor = { fakeTool(it) },
            executeTool = { _, _ -> executed = true; ToolCallOutcome("ran", isError = false) },
        )
        assertTrue(outcome.isError)
        assertEquals(ToolSchemas.ERROR_PREFIX + ToolSchemas.SELF_CONFIRM_REFUSAL, outcome.text)
        assertFalse(executed)
    }

    @Test
    fun `a direct confirm is refused until the next user turn`() = runTest {
        val gate = ConfirmationGateState()
        gate.onUserTurnStart()
        var executed = 0
        val execute = suspend { tool: Tool, args: JsonObject ->
            executed++
            ToolCallOutcome("ran", isError = false)
        }
        val first = dispatchToolCall(
            call = call("""{"confirm": true}"""),
            gate = gate,
            json = json,
            awaitReady = {},
            toolFor = ::toolFor,
            executeTool = execute,
        )
        assertTrue(first.isError)
        assertEquals(ToolSchemas.ERROR_PREFIX + ToolSchemas.SELF_CONFIRM_REFUSAL, first.text)
        assertEquals(0, executed)
        assertTrue(gate.isRefused())

        gate.onUserTurnStart()
        val second = dispatchToolCall(
            call = call("""{"confirm": true}"""),
            gate = gate,
            json = json,
            awaitReady = {},
            toolFor = ::toolFor,
            executeTool = execute,
        )
        assertFalse(second.isError)
        assertEquals(1, executed)
    }

    @Test
    fun `confirmation only matches the same destruction from the previous turn`() = runTest {
        val gate = ConfirmationGateState()
        gate.onUserTurnStart()
        var executed = false
        val execute = suspend { _: Tool, _: JsonObject ->
            executed = true
            ToolCallOutcome("ran", isError = false)
        }
        val first = dispatchToolCall(
            call = call("""{"id":"a"}"""),
            gate = gate,
            json = json,
            awaitReady = {},
            toolFor = ::toolFor,
            executeTool = { _, _ -> throw DestructiveRefusal("ask first") },
        )
        assertTrue(first.isError)
        gate.onUserTurnStart()
        val different = dispatchToolCall(
            call = call("""{"id":"b","confirm":true}"""),
            gate = gate,
            json = json,
            awaitReady = {},
            toolFor = ::toolFor,
            executeTool = execute,
        )
        assertTrue(different.isError)
        assertEquals(ToolSchemas.ERROR_PREFIX + ToolSchemas.SELF_CONFIRM_REFUSAL, different.text)
        assertFalse(executed)

        val exactGate = ConfirmationGateState()
        exactGate.onUserTurnStart()
        assertTrue(
            dispatchToolCall(
                call = call("""{"id":"a"}"""),
                gate = exactGate,
                json = json,
                awaitReady = {},
                toolFor = ::toolFor,
                executeTool = { _, _ -> throw DestructiveRefusal("ask first") },
            ).isError
        )
        exactGate.onUserTurnStart()
        val exact = dispatchToolCall(
            call = call("""{"id":"a","confirm":true}"""),
            gate = exactGate,
            json = json,
            awaitReady = {},
            toolFor = ::toolFor,
            executeTool = execute,
        )
        assertFalse(exact.isError)
        assertTrue(executed)
    }

    @Test
    fun `numeric reserialization still matches the pending confirmation`() = runTest {
        val gate = ConfirmationGateState()
        gate.onUserTurnStart()
        var executed = false
        val execute = suspend { _: Tool, _: JsonObject ->
            executed = true
            ToolCallOutcome("ran", isError = false)
        }
        val requested = dispatchToolCall(
            call = call("""{"id":"a","amount":250}"""),
            gate = gate,
            json = json,
            awaitReady = {},
            toolFor = ::toolFor,
            executeTool = { _, _ -> throw DestructiveRefusal("ask first") },
        )
        assertTrue(requested.isError)
        gate.onUserTurnStart()
        val confirmed = dispatchToolCall(
            call = call("""{"id":"a","amount":250.0,"confirm":true}"""),
            gate = gate,
            json = json,
            awaitReady = {},
            toolFor = ::toolFor,
            executeTool = execute,
        )
        assertFalse(confirmed.text, confirmed.isError)
        assertTrue(executed)
    }

    @Test
    fun `stray confirm on a non-destructive tool is an unknown argument and does not poison the gate`() =
        runTest {
            val gate = ConfirmationGateState()
            gate.onUserTurnStart()
            var executed = false
            val readSchema = ToolSchemas.obj("a" to ToolSchemas.str("A"))
            val outcome = dispatchToolCall(
                call = call("""{"a":"x","confirm":true}"""),
                gate = gate,
                json = json,
                awaitReady = {},
                toolFor = { fakeTool("get_day", readSchema) },
                executeTool = { _, _ -> executed = true; ToolCallOutcome("ran", isError = false) },
            )
            assertTrue(outcome.isError)
            assertEquals(
                ToolSchemas.ERROR_PREFIX +
                    "Unknown argument: confirm. Use only the documented fields for this tool.",
                outcome.text,
            )
            assertFalse(executed)
            assertFalse(gate.isRefused())
        }

    @Test
    fun `unknown arguments are rejected before the tool runs`() = runTest {
        val schema = ToolSchemas.obj("a" to ToolSchemas.str("A"))
        var executed = false
        val gate = ConfirmationGateState()
        val outcome = dispatchToolCall(
            call = call("""{"a":"x","bogus":1}"""),
            gate = gate,
            json = json,
            awaitReady = {},
            toolFor = { fakeTool("log_meal", schema) },
            executeTool = { _, _ -> executed = true; ToolCallOutcome("ran", isError = false) },
        )
        assertTrue(outcome.isError)
        assertEquals(
            ToolSchemas.ERROR_PREFIX +
                "Unknown argument: bogus. Use only the documented fields for this tool.",
            outcome.text,
        )
        assertFalse(executed)
        assertFalse(gate.isRefused())

        val known = dispatchToolCall(
            call = call("""{"a":"x"}"""),
            gate = ConfirmationGateState(),
            json = json,
            awaitReady = {},
            toolFor = { fakeTool("log_meal", schema) },
            executeTool = { _, _ -> executed = true; ToolCallOutcome("ran", isError = false) },
        )
        assertFalse(known.isError)
        assertTrue(executed)
    }

    @Test
    fun `a destructive refusal marks the gate for the rest of the turn`() = runTest {
        val gate = ConfirmationGateState()
        gate.onUserTurnStart()
        assertFalse(gate.isRefused())
        val outcome = dispatchToolCall(
            call = call("{}"),
            gate = gate,
            json = json,
            awaitReady = {},
            toolFor = ::toolFor,
            executeTool = { _, _ -> throw DestructiveRefusal("nope") },
        )
        assertTrue(outcome.isError)
        assertEquals(ToolSchemas.ERROR_PREFIX + "nope", outcome.text)
        assertTrue(gate.isRefused())
    }

    @Test
    fun `broken arguments and unknown tools fail without throwing`() = runTest {
        val broken = dispatchToolCall(
            call = call("""{not json"""),
            gate = ConfirmationGateState(),
            json = json,
            awaitReady = {},
            toolFor = ::toolFor,
            executeTool = { _, _ -> ToolCallOutcome("never", isError = false) },
        )
        assertTrue(broken.isError)
        assertTrue(broken.text.startsWith(ToolSchemas.ERROR_PREFIX + "invalid arguments JSON"))

        val unknown = dispatchToolCall(
            call = call("{}", name = "no_such_tool"),
            gate = ConfirmationGateState(),
            json = json,
            awaitReady = {},
            toolFor = { if (it == "no_such_tool") null else fakeTool(it) },
            executeTool = { _, _ -> ToolCallOutcome("never", isError = false) },
        )
        assertTrue(unknown.isError)
        assertEquals(ToolSchemas.ERROR_PREFIX + "unknown tool: no_such_tool", unknown.text)
    }

    @Test
    fun `an oversized tool result is capped with an omission footer`() = runTest {
        val huge = "x".repeat(MAX_TOOL_RESULT_CHARS + 500)
        val outcome = dispatchToolCall(
            call = call("{}"),
            gate = ConfirmationGateState(),
            json = json,
            awaitReady = {},
            toolFor = { fakeTool(it) },
            executeTool = { _, _ -> ToolCallOutcome(huge, isError = false) },
        )
        assertFalse(outcome.isError)
        assertTrue(outcome.text.startsWith("x".repeat(1_000)))
        assertTrue(outcome.text.length < huge.length)
        assertTrue(outcome.text.endsWith("[500 more characters omitted — narrow the range or query]"))
        // A result under the cap is untouched.
        val small = dispatchToolCall(
            call = call("{}"),
            gate = ConfirmationGateState(),
            json = json,
            awaitReady = {},
            toolFor = { fakeTool(it) },
            executeTool = { _, _ -> ToolCallOutcome("ok", isError = false) },
        )
        assertEquals("ok", small.text)
    }

    @Test
    fun `the error prefix is applied once, never stacked`() = runTest {
        val outcome = dispatchToolCall(
            call = call("{}"),
            gate = ConfirmationGateState(),
            json = json,
            awaitReady = {},
            toolFor = { fakeTool(it) },
            executeTool = { _, _ ->
                ToolCallOutcome(ToolSchemas.ERROR_PREFIX + "already marked", isError = true)
            },
        )
        assertEquals(ToolSchemas.ERROR_PREFIX + "already marked", outcome.text)
    }
}
