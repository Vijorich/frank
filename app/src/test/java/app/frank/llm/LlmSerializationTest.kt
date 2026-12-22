package app.frank.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmSerializationTest {

    private val json = Json { encodeDefaults = true; explicitNulls = false }

    private fun simpleRequest() = ChatCompletionRequest(
        model = "gpt-4o",
        messages = listOf(ChatMessageDto.of("user", "hi")),
    )

    @Test
    fun `request round trip preserves fields`() {
        val req = simpleRequest().copy(temperature = 0.5, maxTokens = 100)
        val back = json.decodeFromString<ChatCompletionRequest>(
            json.encodeToString(
                ChatCompletionRequest.serializer(),
                req
            )
        )
        assertEquals(req, back)
    }

    @Test
    fun `stream defaults to true and is serialized`() {
        val el =
            json.encodeToJsonElement(ChatCompletionRequest.serializer(), simpleRequest()).jsonObject
        assertEquals(JsonPrimitive(true), el["stream"])
    }

    @Test
    fun `openai-compat requests ask for the usage chunk`() {
        val el =
            json.encodeToJsonElement(ChatCompletionRequest.serializer(), simpleRequest()).jsonObject
        val opts = el["stream_options"]!!.jsonObject
        assertEquals(JsonPrimitive(true), opts["include_usage"])
    }

    @Test
    fun `tool def serializes as function object`() {
        val req = simpleRequest().copy(
            tools = listOf(
                ToolDef(
                    function = ToolFunctionDef(
                        "get_weather",
                        "Get weather",
                        JsonObject(emptyMap())
                    )
                )
            ),
        )
        val el = json.encodeToJsonElement(ChatCompletionRequest.serializer(), req).jsonObject
        val tool = el["tools"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonObject
        assertEquals("function", tool["type"]!!.jsonPrimitive.content)
        assertEquals("get_weather", tool["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `content parts array shape`() {
        val msg = ChatMessageDto.of(
            "user",
            listOf(ContentPart.text("look"), ContentPart.image("data:image/jpeg;base64,AAA")),
        )
        val el = json.encodeToJsonElement(ChatMessageDto.serializer(), msg).jsonObject
        val parts = el["content"] as kotlinx.serialization.json.JsonArray
        val textPart = parts[0].jsonObject
        val imgPart = parts[1].jsonObject
        assertEquals("text", textPart["type"]!!.jsonPrimitive.content)
        assertEquals("look", textPart["text"]!!.jsonPrimitive.content)
        assertEquals("image_url", imgPart["type"]!!.jsonPrimitive.content)
        assertEquals(
            "data:image/jpeg;base64,AAA",
            imgPart["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `string content serializes as plain string`() {
        val msg = ChatMessageDto.of("user", "hello")
        val el = json.encodeToJsonElement(ChatMessageDto.serializer(), msg).jsonObject
        assertTrue(el["content"]!!.jsonPrimitive.content == "hello")
    }

    @Test
    fun `assistant messages never carry reasoning_content on the wire`() {
        // Strict providers reject reasoning echoes, so the field is gone from the DTO.
        val el = json.encodeToJsonElement(
            ChatMessageDto.serializer(),
            ChatMessageDto(role = "assistant"),
        ).jsonObject
        assertTrue(!el.containsKey("reasoning_content"))
    }

    @Test
    fun `parallel_tool_calls false serializes only when set`() {
        val off = json.encodeToJsonElement(
            ChatCompletionRequest.serializer(),
            simpleRequest().copy(parallelToolCalls = false),
        ).jsonObject
        assertEquals(JsonPrimitive(false), off["parallel_tool_calls"])
        val unset = json.encodeToJsonElement(
            ChatCompletionRequest.serializer(),
            simpleRequest(),
        ).jsonObject
        assertFalse(unset.containsKey("parallel_tool_calls"))
    }

    @Test
    fun `tool call serialized under tool_calls key`() {
        val msg = ChatMessageDto(
            role = "assistant",
            toolCalls = listOf(ToolCallDto(id = "tc1", function = FunctionCallDto("f", "{}"))),
        )
        val el = json.encodeToJsonElement(ChatMessageDto.serializer(), msg).jsonObject
        assertTrue(el.containsKey("tool_calls"))
    }
}
