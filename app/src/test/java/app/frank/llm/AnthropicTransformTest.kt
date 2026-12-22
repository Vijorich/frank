package app.frank.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnthropicTransformTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(body: String): JsonObject = json.parseToJsonElement(body) as JsonObject

    @Test
    fun `system message extracted to top-level cached text block`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessageDto.of("system", "You are helpful."),
                ChatMessageDto.of("user", "hi"),
            ),
        )
        val body = parse(toAnthropicJson(req))
        val system = body["system"]!!.jsonArray.single().jsonObject
        assertEquals("text", system["type"]?.jsonPrimitive?.content)
        assertEquals("You are helpful.", system["text"]?.jsonPrimitive?.content)
        assertEquals(
            "ephemeral",
            system["cache_control"]?.jsonObject?.get("type")?.jsonPrimitive?.content
        )
        val msgs = body["messages"]!!.jsonArray
        assertEquals(1, msgs.size)
        assertEquals("user", msgs[0].jsonObject["role"]?.jsonPrimitive?.content)
    }

    @Test
    fun `last user message array carries the conversation cache breakpoint`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hello")),
        )
        val body = parse(toAnthropicJson(req))
        val content = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals(1, content.size)
        val block = content[0].jsonObject
        assertEquals("text", block["type"]?.jsonPrimitive?.content)
        assertEquals("hello", block["text"]?.jsonPrimitive?.content)
        assertEquals(
            "ephemeral",
            block["cache_control"]?.jsonObject?.get("type")?.jsonPrimitive?.content,
        )
    }

    @Test
    fun `only the latest message turn carries the conversation cache breakpoint`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessageDto.of("user", "hi"),
                ChatMessageDto.of("assistant", "hello"),
                ChatMessageDto.of("user", "how are you?"),
            ),
        )
        val msgs = parse(toAnthropicJson(req))["messages"]!!.jsonArray
        assertEquals(JsonPrimitive("hi"), msgs[0].jsonObject["content"])
        val assistant = msgs[1].jsonObject["content"]!!.jsonArray.single().jsonObject
        assertEquals("hello", assistant["text"]?.jsonPrimitive?.content)
        assertNull(assistant["cache_control"])
        val last = msgs[2].jsonObject["content"]!!.jsonArray.single().jsonObject
        assertEquals("ephemeral", last["cache_control"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
    }

    @Test
    fun `gemini thought signature is not replayed as an anthropic thinking block`() {
        val msg = ChatMessageDto(
            role = "assistant",
            content = JsonPrimitive("plain"),
            toolCalls = listOf(
                ToolCallDto(
                    id = "tc1",
                    function = FunctionCallDto("search", "{}", thoughtSignature = "gem-sig"),
                ),
            ),
        )
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(msg),
        )
        val blocks = parse(toAnthropicJson(req))["messages"]!!.jsonArray[0]
            .jsonObject["content"]!!.jsonArray
        assertEquals(
            listOf("text", "tool_use"),
            blocks.map { it.jsonObject["type"]?.jsonPrimitive?.content },
        )
    }

    @Test
    fun `stored thinking blocks with a tool call replay as thinking blocks first`() {
        val msg = ChatMessageDto(
            role = "assistant",
            content = JsonPrimitive("checking"),
            toolCalls = listOf(
                ToolCallDto(
                    id = "tc1",
                    function = FunctionCallDto(
                        "search",
                        "{}",
                        thinkingBlocks = listOf(
                            ThinkingBlock("thinking", thinking = "weigh the options", signature = "sig-123"),
                        ),
                    ),
                ),
            ),
        )
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(msg),
        )
        val blocks = parse(toAnthropicJson(req))["messages"]!!.jsonArray[0]
            .jsonObject["content"]!!.jsonArray
        assertEquals(3, blocks.size)
        val thinking = blocks[0].jsonObject
        assertEquals("thinking", thinking["type"]?.jsonPrimitive?.content)
        assertEquals("weigh the options", thinking["thinking"]?.jsonPrimitive?.content)
        assertEquals("sig-123", thinking["signature"]?.jsonPrimitive?.content)
        assertEquals("text", blocks[1].jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals("tool_use", blocks[2].jsonObject["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun `multiple thinking and redacted blocks replay verbatim in order`() {
        val blocksIn = listOf(
            ThinkingBlock("thinking", thinking = "first", signature = "s1"),
            ThinkingBlock("redacted_thinking", data = "opaque-data"),
            ThinkingBlock("thinking", thinking = "second", signature = "s2"),
        )
        val msg = ChatMessageDto(
            role = "assistant",
            content = JsonPrimitive("checking"),
            toolCalls = listOf(
                ToolCallDto(
                    id = "tc1",
                    function = FunctionCallDto("search", "{}", thinkingBlocks = blocksIn),
                ),
            ),
        )
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(msg),
        )
        val blocks = parse(toAnthropicJson(req))["messages"]!!.jsonArray[0]
            .jsonObject["content"]!!.jsonArray
        assertEquals(
            listOf("thinking", "redacted_thinking", "thinking", "text", "tool_use"),
            blocks.map { it.jsonObject["type"]?.jsonPrimitive?.content },
        )
        assertEquals("first", blocks[0].jsonObject["thinking"]?.jsonPrimitive?.content)
        assertEquals("s1", blocks[0].jsonObject["signature"]?.jsonPrimitive?.content)
        assertEquals("opaque-data", blocks[1].jsonObject["data"]?.jsonPrimitive?.content)
        assertEquals("second", blocks[2].jsonObject["thinking"]?.jsonPrimitive?.content)
        assertEquals("s2", blocks[2].jsonObject["signature"]?.jsonPrimitive?.content)
    }

    @Test
    fun `anthropic thinking blocks never replay as Gemini signatures`() {
        val msg = ChatMessageDto(
            role = "assistant",
            content = JsonPrimitive("checking"),
            toolCalls = listOf(
                ToolCallDto(
                    id = "tc1",
                    function = FunctionCallDto(
                        "search",
                        "{}",
                        thinkingBlocks = listOf(
                            ThinkingBlock("thinking", thinking = "plan", signature = "anthropic-sig"),
                        ),
                    ),
                ),
            ),
        )
        val body = parse(
            toGeminiJson(
                ChatCompletionRequest(model = "gemini-3-flash", messages = listOf(msg))
            )
        )
        val parts = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
        val callPart = parts.map { it.jsonObject }.first { it.containsKey("functionCall") }
        assertEquals(
            "skip_thought_signature_validator",
            callPart["thoughtSignature"]?.jsonPrimitive?.content,
        )
    }

    @Test
    fun `user image_url rewritten to anthropic image block`() {
        val msg = ChatMessageDto.of(
            "user",
            listOf(
                ContentPart.text("what is this?"),
                ContentPart.image("data:image/jpeg;base64,AABBCC"),
            ),
        )
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(msg),
        )
        val body = parse(toAnthropicJson(req))
        val parts = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals(2, parts.size)

        val textBlock = parts[0].jsonObject
        assertEquals("text", textBlock["type"]?.jsonPrimitive?.content)
        assertEquals("what is this?", textBlock["text"]?.jsonPrimitive?.content)

        val imgBlock = parts[1].jsonObject
        assertEquals("image", imgBlock["type"]?.jsonPrimitive?.content)
        val source = imgBlock["source"]!!.jsonObject
        assertEquals("base64", source["type"]?.jsonPrimitive?.content)
        assertEquals("image/jpeg", source["media_type"]?.jsonPrimitive?.content)
        assertEquals("AABBCC", source["data"]?.jsonPrimitive?.content)
    }

    @Test
    fun `image png media_type preserved`() {
        val msg = ChatMessageDto.of(
            "user",
            listOf(ContentPart.image("data:image/png;base64,XYZ")),
        )
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(msg),
        )
        val body = parse(toAnthropicJson(req))
        val imgBlock =
            body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray[0].jsonObject
        val source = imgBlock["source"]!!.jsonObject
        assertEquals("image/png", source["media_type"]?.jsonPrimitive?.content)
        assertEquals("XYZ", source["data"]?.jsonPrimitive?.content)
    }

    @Test
    fun `max_tokens defaults to 8192`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hi")),
        )
        val body = parse(toAnthropicJson(req))
        assertEquals(JsonPrimitive(8192), body["max_tokens"])
    }

    @Test
    fun `max_tokens uses caller value when set`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hi")),
            maxTokens = 2048,
        )
        val body = parse(toAnthropicJson(req))
        assertEquals(JsonPrimitive(2048), body["max_tokens"])
    }

    @Test
    fun `temperature carried over when set and omitted when null`() {
        val with = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hi")),
            temperature = 0.3,
        )
        assertEquals(JsonPrimitive(0.3), parse(toAnthropicJson(with))["temperature"])

        val without = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hi")),
        )
        assertFalse(parse(toAnthropicJson(without)).containsKey("temperature"))
    }

    @Test
    fun `tool_choice required maps to anthropic any`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hi")),
            toolChoice = kotlinx.serialization.json.buildJsonObject {
                put("type", JsonPrimitive("required"))
            },
        )
        val choice = parse(toAnthropicJson(req))["tool_choice"]!!.jsonObject
        assertEquals("any", choice["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun `tool_choice function maps to anthropic tool by name`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hi")),
            toolChoice = kotlinx.serialization.json.buildJsonObject {
                put("type", JsonPrimitive("function"))
                put("function", kotlinx.serialization.json.buildJsonObject {
                    put("name", JsonPrimitive("search"))
                })
            },
        )
        val choice = parse(toAnthropicJson(req))["tool_choice"]!!.jsonObject
        assertEquals("tool", choice["type"]?.jsonPrimitive?.content)
        assertEquals("search", choice["name"]?.jsonPrimitive?.content)
    }

    @Test
    fun `tool_choice none is dropped`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hi")),
            toolChoice = kotlinx.serialization.json.buildJsonObject {
                put("type", JsonPrimitive("none"))
            },
        )
        assertFalse(parse(toAnthropicJson(req)).containsKey("tool_choice"))
    }

    @Test
    fun `stream is always true`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hi")),
        )
        val body = parse(toAnthropicJson(req))
        assertEquals(JsonPrimitive(true), body["stream"])
    }

    @Test
    fun `tool defs use input_schema instead of parameters`() {
        val params = JsonObject(mapOf("type" to JsonPrimitive("object")))
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hi")),
            tools = listOf(ToolDef(function = ToolFunctionDef("search", "Search web", params))),
        )
        val body = parse(toAnthropicJson(req))
        val tools = body["tools"]!!.jsonArray
        assertEquals(1, tools.size)
        val tool = tools[0].jsonObject
        assertEquals("search", tool["name"]?.jsonPrimitive?.content)
        assertEquals("Search web", tool["description"]?.jsonPrimitive?.content)
        assertNotNull(tool["input_schema"])
        assertNull(tool["parameters"])
        assertNull(tool["type"])
        assertEquals(
            "ephemeral",
            tool["cache_control"]?.jsonObject?.get("type")?.jsonPrimitive?.content
        )
    }

    @Test
    fun `only the last tool definition carries the cache breakpoint`() {
        val params = JsonObject(mapOf("type" to JsonPrimitive("object")))
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ChatMessageDto.of("user", "hi")),
            tools = listOf(
                ToolDef(function = ToolFunctionDef("a", "First", params)),
                ToolDef(function = ToolFunctionDef("b", "Second", params)),
            ),
        )
        val tools = parse(toAnthropicJson(req))["tools"]!!.jsonArray
        assertNull(tools[0].jsonObject["cache_control"])
        assertNotNull(tools[1].jsonObject["cache_control"])
    }

    @Test
    fun `assistant tool_calls become tool_use content blocks`() {
        val msg = ChatMessageDto(
            role = "assistant",
            content = JsonPrimitive("Let me check."),
            toolCalls = listOf(
                ToolCallDto(id = "tc1", function = FunctionCallDto("search", "{\"q\":\"kcal\"}")),
            ),
        )
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(msg),
        )
        val body = parse(toAnthropicJson(req))
        val blocks = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals(2, blocks.size)

        val textBlock = blocks[0].jsonObject
        assertEquals("text", textBlock["type"]?.jsonPrimitive?.content)
        assertEquals("Let me check.", textBlock["text"]?.jsonPrimitive?.content)

        val toolBlock = blocks[1].jsonObject
        assertEquals("tool_use", toolBlock["type"]?.jsonPrimitive?.content)
        assertEquals("tc1", toolBlock["id"]?.jsonPrimitive?.content)
        assertEquals("search", toolBlock["name"]?.jsonPrimitive?.content)
        assertTrue(toolBlock["input"] is JsonObject)
        assertEquals("kcal", toolBlock["input"]!!.jsonObject["q"]?.jsonPrimitive?.content)
    }

    @Test
    fun `tool result becomes user message with tool_result block`() {
        val msg = ChatMessageDto(
            role = "tool",
            content = JsonPrimitive("result text"),
            toolCallId = "tc1",
        )
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(msg),
        )
        val body = parse(toAnthropicJson(req))
        val msgJson = body["messages"]!!.jsonArray[0].jsonObject
        assertEquals("user", msgJson["role"]?.jsonPrimitive?.content)
        val block = msgJson["content"]!!.jsonArray[0].jsonObject
        assertEquals("tool_result", block["type"]?.jsonPrimitive?.content)
        assertEquals("tc1", block["tool_use_id"]?.jsonPrimitive?.content)
        assertEquals("result text", block["content"]?.jsonPrimitive?.content)
    }

    @Test
    fun `an error tool result carries the wire is_error flag`() {
        val ok = ChatMessageDto(
            role = "tool",
            content = JsonPrimitive("result text"),
            toolCallId = "tc1",
        )
        val failed = ChatMessageDto(
            role = "tool",
            content = JsonPrimitive("Error: No such meal: nope."),
            toolCallId = "tc2",
        )
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(ok, failed),
        )
        val blocks = parse(toAnthropicJson(req))["messages"]!!.jsonArray[0]
            .jsonObject["content"]!!.jsonArray
        assertNull(blocks[0].jsonObject["is_error"])
        assertEquals(true, blocks[1].jsonObject["is_error"]?.jsonPrimitive?.boolean)
    }

    @Test
    fun `consecutive tool results merge into one user message`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessageDto.of("user", "hi"),
                ChatMessageDto(
                    role = "assistant",
                    content = JsonPrimitive("checking"),
                    toolCalls = listOf(
                        ToolCallDto(id = "a", function = FunctionCallDto("f1", "{}")),
                        ToolCallDto(id = "b", function = FunctionCallDto("f2", "{}")),
                    ),
                ),
                ChatMessageDto(role = "tool", content = JsonPrimitive("r1"), toolCallId = "a"),
                ChatMessageDto(role = "tool", content = JsonPrimitive("r2"), toolCallId = "b"),
                ChatMessageDto.of("user", "next"),
            ),
        )
        val msgs = parse(toAnthropicJson(req))["messages"]!!.jsonArray
        // Roles must alternate on the wire: the tool-result turn and the following
        // user turn are the same speaker, so they arrive as ONE user turn whose
        // tool_result blocks come first and the text last.
        assertEquals(3, msgs.size)
        val merged = msgs[2].jsonObject
        assertEquals("user", merged["role"]?.jsonPrimitive?.content)
        val blocks = merged["content"]!!.jsonArray
        assertEquals(3, blocks.size)
        assertEquals("a", blocks[0].jsonObject["tool_use_id"]?.jsonPrimitive?.content)
        assertEquals("b", blocks[1].jsonObject["tool_use_id"]?.jsonPrimitive?.content)
        assertEquals("next", blocks[2].jsonObject["text"]?.jsonPrimitive?.content)
    }

    @Test
    fun `blank tool-call-free assistant rows are dropped and the user turns merge`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessageDto.of("user", "hi"),
                ChatMessageDto(role = "assistant", content = null),
                ChatMessageDto.of("user", "again"),
            ),
        )
        val msgs = parse(toAnthropicJson(req))["messages"]!!.jsonArray
        // The blank row is what a failed turn stores; dropping it used to leave two
        // user turns in a row, which the Messages API rejects with 400 (roles must
        // alternate) — the merged turn keeps both texts.
        assertEquals(1, msgs.size)
        val turn = msgs[0].jsonObject
        assertEquals("user", turn["role"]?.jsonPrimitive?.content)
        val texts =
            turn["content"]!!.jsonArray.map { it.jsonObject["text"]?.jsonPrimitive?.content }
        assertEquals(listOf("hi", "again"), texts)
    }

    @Test
    fun `full conversation preserves order without system`() {
        val req = ChatCompletionRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessageDto.of("system", "sys prompt"),
                ChatMessageDto.of("user", "hi"),
                ChatMessageDto.of("assistant", "hello"),
                ChatMessageDto.of("user", "how are you?"),
            ),
        )
        val body = parse(toAnthropicJson(req))
        val msgs = body["messages"]!!.jsonArray
        assertEquals(3, msgs.size)
        assertEquals("user", msgs[0].jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("assistant", msgs[1].jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("user", msgs[2].jsonObject["role"]?.jsonPrimitive?.content)
    }
}
