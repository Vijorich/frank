package app.frank.llm

import app.cash.turbine.test
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiWireTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(body: String): JsonObject = json.parseToJsonElement(body) as JsonObject

    @Test
    fun `system message extracted to systemInstruction`() {
        val req = ChatCompletionRequest(
            model = "gemini-2.5-flash",
            messages = listOf(
                ChatMessageDto.of("system", "You are a coach."),
                ChatMessageDto.of("user", "hi"),
            ),
        )
        val body = parse(toGeminiJson(req))
        val system = body["systemInstruction"]!!.jsonObject
        assertEquals(
            "You are a coach.",
            system["parts"]!!.jsonArray[0].jsonObject["text"]?.jsonPrimitive?.content
        )
        val contents = body["contents"]!!.jsonArray
        assertEquals(1, contents.size)
        assertEquals("user", contents[0].jsonObject["role"]?.jsonPrimitive?.content)
    }

    @Test
    fun `captured thought signature rides its own function call part`() {
        val req = ChatCompletionRequest(
            model = "gemini-3-flash-preview",
            messages = listOf(
                ChatMessageDto.of("user", "log lunch and set my goal"),
                ChatMessageDto(
                    role = "assistant",
                    toolCalls = listOf(
                        ToolCallDto(
                            id = "c1",
                            function = FunctionCallDto("log_meal", "{}", thoughtSignature = "sig-1"),
                        ),
                        ToolCallDto(id = "c2", function = FunctionCallDto("set_nutrition_goals", "{}")),
                    ),
                ),
                ChatMessageDto(role = "tool", content = JsonPrimitive("ok"), toolCallId = "c1"),
                ChatMessageDto(role = "tool", content = JsonPrimitive("ok"), toolCallId = "c2"),
            ),
        )
        val parts = parse(toGeminiJson(req))["contents"]!!.jsonArray[1]
            .jsonObject["parts"]!!.jsonArray
        assertEquals("sig-1", parts[0].jsonObject["thoughtSignature"]?.jsonPrimitive?.content)
        // Sibling calls of a parallel batch stay unsigned, as the model returned them.
        assertNull(parts[1].jsonObject["thoughtSignature"])
    }

    @Test
    fun `unsigned tool turn carries the bypass sentinel on its first call only`() {
        val req = ChatCompletionRequest(
            model = "gemini-3-flash-preview",
            messages = listOf(
                ChatMessageDto.of("user", "log lunch"),
                ChatMessageDto(
                    role = "assistant",
                    toolCalls = listOf(
                        ToolCallDto(id = "c1", function = FunctionCallDto("log_meal", "{}")),
                        ToolCallDto(id = "c2", function = FunctionCallDto("set_nutrition_goals", "{}")),
                    ),
                ),
                ChatMessageDto(role = "tool", content = JsonPrimitive("ok"), toolCallId = "c1"),
                ChatMessageDto(role = "tool", content = JsonPrimitive("ok"), toolCallId = "c2"),
            ),
        )
        val parts = parse(toGeminiJson(req))["contents"]!!.jsonArray[1]
            .jsonObject["parts"]!!.jsonArray
        assertEquals(
            "skip_thought_signature_validator",
            parts[0].jsonObject["thoughtSignature"]?.jsonPrimitive?.content,
        )
        assertNull(parts[1].jsonObject["thoughtSignature"])
    }

    @Test
    fun `gemini signature never reaches the openai-shaped request body`() {
        val req = ChatCompletionRequest(
            model = "gpt-x",
            messages = listOf(
                ChatMessageDto(
                    role = "assistant",
                    toolCalls = listOf(
                        ToolCallDto(
                            id = "c1",
                            function = FunctionCallDto("log_meal", "{}", thoughtSignature = "sig-1"),
                        )
                    ),
                ),
            ),
        )
        val body = LlmClient.json.encodeToString(
            ChatCompletionRequest.serializer(),
            req,
        )
        assertTrue(body.contains("\"log_meal\""))
        assertTrue(!body.contains("thoughtSignature"))
    }

    @Test
    fun `tool result resolved to the function name through the assistant call`() {
        val req = ChatCompletionRequest(
            model = "gemini-2.5-flash",
            messages = listOf(
                ChatMessageDto.of("user", "log my lunch"),
                ChatMessageDto(
                    role = "assistant",
                    toolCalls = listOf(
                        ToolCallDto(
                            id = "call_7",
                            function = FunctionCallDto("log_meal", "{\"desc\":\"soup\"}")
                        )
                    ),
                ),
                ChatMessageDto(
                    role = "tool",
                    content = kotlinx.serialization.json.JsonPrimitive("logged"),
                    toolCallId = "call_7",
                ),
            ),
        )
        val body = parse(toGeminiJson(req))
        val contents = body["contents"]!!.jsonArray
        // user, model (functionCall), user (functionResponse)
        assertEquals(3, contents.size)
        val call = contents[1].jsonObject["parts"]!!.jsonArray[0].jsonObject
        assertEquals(
            "log_meal",
            call["functionCall"]!!.jsonObject["name"]?.jsonPrimitive?.content
        )
        assertEquals(
            "soup",
            call["functionCall"]!!.jsonObject["args"]!!
                .jsonObject["desc"]?.jsonPrimitive?.content
        )
        val response = contents[2].jsonObject["parts"]!!.jsonArray[0].jsonObject
        assertEquals(
            "log_meal",
            response["functionResponse"]!!.jsonObject["name"]?.jsonPrimitive?.content
        )
        assertEquals(
            "logged",
            response["functionResponse"]!!.jsonObject["response"]!!
                .jsonObject["result"]?.jsonPrimitive?.content
        )
    }

    @Test
    fun `schema types uppercased and unsupported keys dropped`() {
        val schema = buildJsonObject {
            put("type", kotlinx.serialization.json.JsonPrimitive("object"))
            put("description", kotlinx.serialization.json.JsonPrimitive("params"))
            put("additionalProperties", kotlinx.serialization.json.JsonPrimitive(false))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "name",
                        buildJsonObject {
                            put("type", kotlinx.serialization.json.JsonPrimitive("string"))
                        }
                    )
                    put(
                        "count",
                        buildJsonObject {
                            put("type", kotlinx.serialization.json.JsonPrimitive("integer"))
                        }
                    )
                }
            )
        }
        val converted = geminiSchema(schema).jsonObject
        assertEquals("OBJECT", converted["type"]?.jsonPrimitive?.content)
        assertNull(converted["additionalProperties"])
        val props = converted["properties"]!!.jsonObject
        assertEquals("STRING", props["name"]!!.jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals("INTEGER", props["count"]!!.jsonObject["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun `nullable type union keeps scalar type and sets nullable`() {
        val schema = buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "weight_kg",
                        buildJsonObject {
                            put(
                                "type",
                                buildJsonArray {
                                    add(JsonPrimitive("number"))
                                    add(JsonPrimitive("null"))
                                }
                            )
                        }
                    )
                }
            )
        }
        val prop = geminiSchema(schema).jsonObject["properties"]!!
            .jsonObject["weight_kg"]!!.jsonObject
        assertEquals("NUMBER", prop["type"]?.jsonPrimitive?.content)
        assertEquals("true", prop["nullable"]?.jsonPrimitive?.content)
    }

    @Test
    fun `enum JsonNull member dropped and becomes nullable`() {
        val schema = buildJsonObject {
            put("type", JsonPrimitive("string"))
            put(
                "enum",
                buildJsonArray {
                    add(JsonPrimitive("breakfast"))
                    add(JsonPrimitive("lunch"))
                    add(JsonNull)
                }
            )
        }
        val converted = geminiSchema(schema).jsonObject
        assertEquals(
            listOf("breakfast", "lunch"),
            converted["enum"]!!.jsonArray.map { it.jsonPrimitive.content }
        )
        assertEquals("true", converted["nullable"]?.jsonPrimitive?.content)
    }

    @Test
    fun `minimum maximum and maxItems pass through`() {
        val schema = buildJsonObject {
            put("type", JsonPrimitive("array"))
            put("minimum", JsonPrimitive(0))
            put("maximum", JsonPrimitive(10))
            put("maxItems", JsonPrimitive(3))
            put("items", buildJsonObject { put("type", JsonPrimitive("integer")) })
        }
        val converted = geminiSchema(schema).jsonObject
        assertEquals("0", converted["minimum"]?.jsonPrimitive?.content)
        assertEquals("10", converted["maximum"]?.jsonPrimitive?.content)
        assertEquals("3", converted["maxItems"]?.jsonPrimitive?.content)
    }

    @Test
    fun `exclusive bounds are dropped`() {
        val schema = buildJsonObject {
            put("type", JsonPrimitive("number"))
            put("exclusiveMinimum", JsonPrimitive(0))
            put("exclusiveMaximum", JsonPrimitive(10))
        }
        val converted = geminiSchema(schema).jsonObject
        assertNull(converted["exclusiveMinimum"])
        assertNull(converted["exclusiveMaximum"])
        assertEquals("NUMBER", converted["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun `image data url becomes inlineData`() {
        val msg = ChatMessageDto.of(
            "user",
            listOf(
                ContentPart.text("what is this"),
                ContentPart.image("data:image/jpeg;base64,QUJD"),
            )
        )
        val req = ChatCompletionRequest(model = "m", messages = listOf(msg))
        val body = parse(toGeminiJson(req))
        val part = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[1].jsonObject
        val inline = part["inlineData"]!!.jsonObject
        assertEquals("image/jpeg", inline["mimeType"]?.jsonPrimitive?.content)
        assertEquals("QUJD", inline["data"]?.jsonPrimitive?.content)
    }

    @Test
    fun `consecutive tool results merge into one user turn`() {
        val req = ChatCompletionRequest(
            model = "m",
            messages = listOf(
                ChatMessageDto(
                    role = "assistant",
                    toolCalls = listOf(
                        ToolCallDto("c1", function = FunctionCallDto("f1", "{}")),
                        ToolCallDto("c2", function = FunctionCallDto("f2", "{}")),
                    ),
                ),
                ChatMessageDto(
                    role = "tool",
                    content = kotlinx.serialization.json.JsonPrimitive("r1"),
                    toolCallId = "c1",
                ),
                ChatMessageDto(
                    role = "tool",
                    content = kotlinx.serialization.json.JsonPrimitive("r2"),
                    toolCallId = "c2",
                ),
            ),
        )
        val body = parse(toGeminiJson(req))
        val contents = body["contents"]!!.jsonArray
        assertEquals(2, contents.size)
        val parts = contents[1].jsonObject["parts"]!!.jsonArray
        assertEquals(2, parts.size)
        assertEquals("f1", parts[0].jsonObject["functionResponse"]!!.jsonObject["name"]?.jsonPrimitive?.content)
        assertEquals("f2", parts[1].jsonObject["functionResponse"]!!.jsonObject["name"]?.jsonPrimitive?.content)
    }
}

class GeminiEventsTest {

    private fun lines(vararg data: String) =
        kotlinx.coroutines.flow.flow<String?> { data.forEach { emit(it) } }

    @Test
    fun `text chunks then finishReason produce Done`() = runTest {
        geminiEvents(
            lines(
                """{"candidates":[{"content":{"parts":[{"text":"Hel"}],"role":"model"}}]}""",
                """{"candidates":[{"content":{"parts":[{"text":"lo"}],"role":"model"},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5}}""",
            )
        ).test {
            assertEquals(ChatEvent.Token("Hel"), awaitItem())
            assertEquals(ChatEvent.Token("lo"), awaitItem())
            val usage = awaitItem() as ChatEvent.Usage
            assertEquals(10, usage.inputTokens)
            assertEquals(5, usage.outputTokens)
            val done = awaitItem() as ChatEvent.Done
            assertEquals("Hello", done.content)
            assertEquals("stop", done.finishReason)
            awaitComplete()
        }
    }

    @Test
    fun `functionCall part yields complete tool call and tool_calls finish`() = runTest {
        geminiEvents(
            lines(
                """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"log_meal","args":{"desc":"soup"}}}],"role":"model"},"finishReason":"STOP"}]}""",
            )
        ).test {
            val delta = awaitItem() as ChatEvent.ToolCallDelta
            assertEquals("log_meal", delta.toolName)
            val done = awaitItem() as ChatEvent.Done
            assertEquals(1, done.toolCalls.size)
            assertEquals("log_meal", done.toolCalls[0].function.name)
            assertEquals("tool_calls", done.finishReason)
            awaitComplete()
        }
    }

    @Test
    fun `functionCall thought signature is captured on the call`() = runTest {
        geminiEvents(
            lines(
                """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"log_meal","args":{}},"thoughtSignature":"sig-a"},{"functionCall":{"name":"set_nutrition_goals","args":{}}}],"role":"model"},"finishReason":"STOP"}]}""",
            )
        ).test {
            assertEquals("log_meal", (awaitItem() as ChatEvent.ToolCallDelta).toolName)
            assertEquals("set_nutrition_goals", (awaitItem() as ChatEvent.ToolCallDelta).toolName)
            val done = awaitItem() as ChatEvent.Done
            assertEquals("sig-a", done.toolCalls[0].function.thoughtSignature)
            assertNull(done.toolCalls[1].function.thoughtSignature)
            awaitComplete()
        }
    }

    @Test
    fun `signature in a trailing chunk attaches to the unsigned call`() = runTest {
        geminiEvents(
            lines(
                """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"log_meal","args":{}}}],"role":"model"}}]}""",
                """{"candidates":[{"content":{"parts":[{"thoughtSignature":"sig-late"}],"role":"model"},"finishReason":"STOP"}]}""",
            )
        ).test {
            assertEquals("log_meal", (awaitItem() as ChatEvent.ToolCallDelta).toolName)
            val done = awaitItem() as ChatEvent.Done
            assertEquals("sig-late", done.toolCalls[0].function.thoughtSignature)
            awaitComplete()
        }
    }

    @Test
    fun `thought parts stream as reasoning and fold into output usage`() = runTest {
        geminiEvents(
            lines(
                """{"candidates":[{"content":{"parts":[{"text":"thinking","thought":true}],"role":"model"}}]}""",
                """{"candidates":[{"content":{"parts":[{"text":"hi"}],"role":"model"},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":3,"candidatesTokenCount":2,"thoughtsTokenCount":4}}""",
            )
        ).test {
            assertEquals(ChatEvent.Reasoning("thinking"), awaitItem())
            assertEquals(ChatEvent.Token("hi"), awaitItem())
            val usage = awaitItem() as ChatEvent.Usage
            assertEquals(6, usage.outputTokens)
            val done = awaitItem() as ChatEvent.Done
            assertEquals("hi", done.content)
            awaitComplete()
        }
    }

    @Test
    fun `error frame is terminal`() = runTest {
        geminiEvents(
            lines("""{"error":{"code":429,"message":"quota exceeded"}}""")
        ).test {
            val err = awaitItem() as ChatEvent.Error
            assertEquals(ProviderErrorKind.PROVIDER, err.kind)
            assertEquals("quota exceeded", err.detail)
            awaitComplete()
        }
    }

    @Test
    fun `no finish reason surfaces truncation not a done`() = runTest {
        geminiEvents(
            lines("""{"candidates":[{"content":{"parts":[{"text":"partial"}],"role":"model"}}]}""")
        ).test {
            assertEquals(ChatEvent.Token("partial"), awaitItem())
            val err = awaitItem() as ChatEvent.Error
            assertEquals(ProviderErrorKind.TRUNCATED_STREAM, err.kind)
            awaitComplete()
        }
    }

    @Test
    fun `no events at all is a non-retryable configuration error`() = runTest {
        geminiEvents(flowOf<String?>()).test {
            val err = awaitItem() as ChatEvent.Error
            assertEquals(ProviderErrorKind.NON_STREAMING, err.kind)
            assertTrue(!err.retryable)
            awaitComplete()
        }
    }
}
