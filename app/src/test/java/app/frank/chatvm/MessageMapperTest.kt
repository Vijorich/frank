package app.frank.chatvm

import app.frank.chat.StoredMessage
import app.frank.context.TokenCounter
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageMapperTest {

    @Test
    fun `system prompt is passed through verbatim`() {
        val api = MessageMapper.chatFileToApi(emptyList(), "Today is 2026-08-02")
        assertEquals("system", api[0].role)
        assertEquals(JsonPrimitive("Today is 2026-08-02"), api[0].content)
    }

    @Test
    fun `user msg with text and image becomes parts array`() {
        val m =
            StoredMessage(role = "user", text = "hi", images = listOf("data:image/jpeg;base64,AA"))
        val api = MessageMapper.chatFileToApi(listOf(m), "sys")
        val user = api[1]
        assertEquals("user", user.role)
        val arr = user.content as JsonArray
        assertEquals(2, arr.size)
        assertEquals("text", (arr[0] as JsonObject)["type"].let { (it as JsonPrimitive).content })
        assertEquals(
            "image_url",
            (arr[1] as JsonObject)["type"].let { (it as JsonPrimitive).content })
    }

    @Test
    fun `assistant with toolCalls maps wire fields`() {
        val call =
            ToolCall(id = "c1", function = FunctionCall("get_weather", "{\"city\":\"Paris\"}"))
        val m = StoredMessage(role = "assistant", text = "looking", toolCalls = listOf(call))
        val api = MessageMapper.chatFileToApi(listOf(m), "sys")
        val a = api[1]
        assertEquals("assistant", a.role)
        assertEquals(JsonPrimitive("looking"), a.content)
        assertNotNull(a.toolCalls)
        assertEquals(1, a.toolCalls!!.size)
        assertEquals("c1", a.toolCalls[0].id)
        assertEquals("get_weather", a.toolCalls[0].function.name)
    }

    @Test
    fun `assistant tool call keeps the captured thought signature`() {
        val call = ToolCall(
            id = "c1",
            function = FunctionCall("get_weather", "{}", thoughtSignature = "sig-1"),
        )
        val m = StoredMessage(role = "assistant", text = "looking", toolCalls = listOf(call))
        val api = MessageMapper.chatFileToApi(listOf(m), "sys")
        assertEquals("sig-1", api[1].toolCalls!![0].function.thoughtSignature)
    }

    @Test
    fun `tool role maps toolCallId and name`() {
        val ask = StoredMessage(
            role = "assistant",
            text = "checking",
            toolCalls = listOf(ToolCall(id = "c7", function = FunctionCall("get_weather", "{}"))),
        )
        val m = StoredMessage(
            role = "tool",
            toolCallId = "c7",
            toolName = "get_weather",
            text = "sunny",
            widgetUri = "ui://weather/card",
        )
        val api = MessageMapper.chatFileToApi(listOf(ask, m), "sys")
        val t = api[2]
        assertEquals("tool", t.role)
        assertEquals("c7", t.toolCallId)
        assertEquals("get_weather", t.name)
        assertEquals(JsonPrimitive("sunny"), t.content)
    }

    @Test
    fun `widgetUri not sent to api`() {
        val ask = StoredMessage(
            role = "assistant",
            toolCalls = listOf(ToolCall(id = "c1", function = FunctionCall("t", "{}"))),
        )
        val m = StoredMessage(
            role = "tool",
            toolCallId = "c1",
            toolName = "t",
            text = "x",
            widgetUri = "ui://a"
        )
        val api = MessageMapper.chatFileToApi(listOf(ask, m), "sys")[2]
        assertTrue(api.content.toString().contains("ui://").not())
    }

    @Test
    fun `assistant empty text emits null content`() {
        val m = StoredMessage(
            role = "assistant",
            text = "",
            toolCalls = listOf(ToolCall(id = "c", function = FunctionCall("f", "{}")))
        )
        val api = MessageMapper.chatFileToApi(listOf(m), "sys")[1]
        assertNull(api.content)
        assertNotNull(api.toolCalls)
    }

    @Test
    fun `tool message without toolCallId is dropped`() {
        val m = StoredMessage(role = "tool", toolName = "f", text = "x")
        val api = MessageMapper.chatFileToApi(listOf(m), "sys")
        assertEquals(1, api.size)
    }

    @Test
    fun `widget-only message skipped when toolCallId missing`() {
        val m = StoredMessage(role = "tool", text = "", widgetUri = "ui://only")
        val api = MessageMapper.chatFileToApi(listOf(m), "sys")
        assertEquals(1, api.size)
    }

    @Test
    fun `blank assistant without toolCalls is dropped from the wire`() {
        val m = StoredMessage(role = "assistant", text = "", isError = true)
        val api = MessageMapper.chatFileToApi(listOf(m), "sys")
        assertEquals(1, api.size)
    }

    @Test
    fun `reasoning is never echoed onto the wire`() {
        val m = StoredMessage(role = "assistant", text = "ans", reasoning = "cot")
        val mapped = MessageMapper.chatFileToApi(listOf(m), "sys")[1]
        assertFalse(mapped.toString().contains("cot"))
    }

    @Test
    fun `trimCloudHistory drops oldest rounds atomically and keeps the tail`() {
        val sys = app.frank.llm.ChatMessageDto.of("system", "s")
        val oldUser = app.frank.llm.ChatMessageDto.of("user", "old ".repeat(2000))
        val oldAssistant = app.frank.llm.ChatMessageDto(
            role = "assistant",
            content = JsonPrimitive("old answer ".repeat(2000)),
            toolCalls = listOf(
                app.frank.llm.ToolCallDto(
                    id = "c1",
                    function = app.frank.llm.FunctionCallDto("fn", "{}"),
                ),
            ),
        )
        val oldTool = app.frank.llm.ChatMessageDto(
            role = "tool",
            content = JsonPrimitive("result ".repeat(2000)),
            toolCallId = "c1",
        )
        val newUser = app.frank.llm.ChatMessageDto.of("user", "new")
        val all = listOf(sys, oldUser, oldAssistant, oldTool, newUser)
        val counter = TokenCounter.approximate()
        val trimmed =
            MessageMapper.trimCloudHistory(all, budgetTokens = 100, counter = counter).messages
        assertEquals(listOf("system", "user"), trimmed.map { it.role })
        assertEquals("new", (trimmed[1].content as JsonPrimitive).content)
        assertEquals(
            5,
            MessageMapper.trimCloudHistory(
                all,
                budgetTokens = 100_000,
                counter = counter
            ).messages.size
        )
    }

    @Test
    fun `trimCloudHistory exposes the dropped prefix for the fold`() {
        val sys = app.frank.llm.ChatMessageDto.of("system", "s")
        val oldUser = app.frank.llm.ChatMessageDto.of("user", "old ".repeat(2000))
        val newUser = app.frank.llm.ChatMessageDto.of("user", "new")
        val all = listOf(sys, oldUser, newUser)
        val counter = TokenCounter.approximate()
        val trimmed = MessageMapper.trimCloudHistory(all, budgetTokens = 100, counter = counter)
        assertEquals(listOf("system", "user"), trimmed.messages.map { it.role })
        assertEquals(1, trimmed.dropped.size)
        assertEquals(
            "old ".repeat(2000),
            (trimmed.dropped.single().content as JsonPrimitive).content
        )
        // Nothing trimmed — nothing to fold.
        assertTrue(
            MessageMapper.trimCloudHistory(all, budgetTokens = 100_000, counter = counter)
                .dropped.isEmpty()
        )
    }

    @Test
    fun `toolResultToMessage maps fields`() {
        val res = ToolResultData(
            idFor = "c9",
            name = "log_meal",
            contentText = "ok",
            isError = false,
            widgetUri = "ui://m"
        )
        val m = MessageMapper.toolResultToMessage(res)
        assertEquals("tool", m.role)
        assertEquals("c9", m.toolCallId)
        assertEquals("log_meal", m.toolName)
        assertEquals("ok", m.text)
        assertEquals("ui://m", m.widgetUri)
    }

    @Test
    fun `toolResultToMessage serializes structuredContent`() {
        val sc = kotlinx.serialization.json.buildJsonObject { put("kcal", JsonPrimitive(2000)) }
        val res = ToolResultData(
            idFor = "c10",
            name = "get_trends",
            contentText = "ok",
            isError = false,
            structuredContent = sc
        )
        val m = MessageMapper.toolResultToMessage(res)
        assertEquals("""{"kcal":2000}""", m.structuredContent)
    }

    @Test
    fun `toolResultToMessage default structuredContent is blank`() {
        val res = ToolResultData(idFor = "c11", name = "f", contentText = "ok", isError = false)
        val m = MessageMapper.toolResultToMessage(res)
        assertEquals("", m.structuredContent)
    }

    @Test
    fun `image data url contributes mass so image messages are trimmed`() {
        val sys = app.frank.llm.ChatMessageDto.of("system", "s")
        val imgUrl = "data:image/jpeg;base64," + "A".repeat(4000)
        val bigUser = app.frank.llm.ChatMessageDto.of(
            "user",
            listOf(app.frank.llm.ContentPart.text("pic"), app.frank.llm.ContentPart.image(imgUrl)),
        )
        val newUser = app.frank.llm.ChatMessageDto.of("user", "new")
        val all = listOf(sys, bigUser, newUser)
        val trimmed = MessageMapper.trimCloudHistory(
            all,
            budgetTokens = 700,
            counter = TokenCounter.approximate()
        ).messages
        assertEquals(listOf("system", "user"), trimmed.map { it.role })
        assertEquals("new", (trimmed[1].content as JsonPrimitive).content)
    }

    @Test
    fun `image and text parts both count toward mass`() {
        val sys = app.frank.llm.ChatMessageDto.of("system", "s")
        val imgUrl = "data:image/jpeg;base64," + "A".repeat(2000)
        val mixed = app.frank.llm.ChatMessageDto.of(
            "user",
            listOf(
                app.frank.llm.ContentPart.text("pic ".repeat(500)),
                app.frank.llm.ContentPart.image(imgUrl),
            ),
        )
        val newUser = app.frank.llm.ChatMessageDto.of("user", "new")
        val all = listOf(sys, mixed, newUser)
        val trimmed = MessageMapper.trimCloudHistory(
            all,
            budgetTokens = 800,
            counter = TokenCounter.approximate()
        ).messages
        assertEquals(listOf("system", "user"), trimmed.map { it.role })
        assertEquals("new", (trimmed[1].content as JsonPrimitive).content)
    }

    @Test
    fun `malformed image part without url contributes zero mass`() {
        val sys = app.frank.llm.ChatMessageDto.of("system", "s")
        val malformed = app.frank.llm.ChatMessageDto(
            role = "user",
            content = JsonArray(
                listOf(JsonObject(mapOf("type" to JsonPrimitive("image_url")))),
            ),
        )
        val newUser = app.frank.llm.ChatMessageDto.of("user", "new")
        val all = listOf(sys, malformed, newUser)
        val trimmed = MessageMapper.trimCloudHistory(
            all,
            budgetTokens = 100,
            counter = TokenCounter.approximate()
        ).messages
        assertEquals(3, trimmed.size)
    }

    @Test
    fun `budget uses the real model context when advertised`() {
        assertEquals(
            32_768 - 8_192,
            MessageMapper.cloudBudgetTokens(
                app.frank.connections.ProviderKind.OPENAI_COMPAT,
                32_768
            ),
        )
        // No advertised context (or a nonsensically small one) falls back to the kind default.
        assertEquals(
            128_000 - 8_192,
            MessageMapper.cloudBudgetTokens(app.frank.connections.ProviderKind.OPENAI_COMPAT, null),
        )
        assertEquals(
            128_000 - 8_192,
            MessageMapper.cloudBudgetTokens(app.frank.connections.ProviderKind.OPENAI_COMPAT, 100),
        )
        assertEquals(
            200_000 - 8_192,
            MessageMapper.cloudBudgetTokens(app.frank.connections.ProviderKind.ANTHROPIC_COMPAT),
        )
    }

    @Test
    fun `history budget subtracts the static prefix and never goes below the floor`() {
        assertEquals(
            32_768 - 8_192 - 5_000,
            MessageMapper.cloudHistoryBudget(
                app.frank.connections.ProviderKind.OPENAI_COMPAT,
                32_768,
                5_000
            ),
        )
        assertEquals(
            1_024,
            MessageMapper.cloudHistoryBudget(
                app.frank.connections.ProviderKind.OPENAI_COMPAT,
                9_000,
                20_000
            ),
        )
    }

    @Test
    fun `a larger output override reserves more context headroom`() {
        assertEquals(
            65_536 - 8_192,
            MessageMapper.cloudBudgetTokens(
                app.frank.connections.ProviderKind.OPENAI_COMPAT,
                65_536,
                maxOutputTokens = 8_192,
            ),
        )
        assertEquals(
            65_536 - 32_768,
            MessageMapper.cloudBudgetTokens(
                app.frank.connections.ProviderKind.OPENAI_COMPAT,
                65_536,
                maxOutputTokens = 32_768,
            ),
        )
        assertEquals(
            65_536 - 32_768 - 5_000,
            MessageMapper.cloudHistoryBudget(
                app.frank.connections.ProviderKind.OPENAI_COMPAT,
                65_536,
                5_000,
                maxOutputTokens = 32_768,
            ),
        )
    }

    @Test
    fun `an output cap above the window is clamped instead of falling back to a larger window`() {
        assertEquals(
            1024,
            MessageMapper.cloudBudgetTokens(
                app.frank.connections.ProviderKind.OPENAI_COMPAT,
                65_536,
                maxOutputTokens = 200_000,
            ),
        )
        assertEquals(
            65_536 - 1_024,
            MessageMapper.clampOutputTokens(
                app.frank.connections.ProviderKind.OPENAI_COMPAT,
                65_536,
                200_000,
            ),
        )
    }

    @Test
    fun `oversized newest group is kept so user input is never dropped silently`() {
        val sys = app.frank.llm.ChatMessageDto.of("system", "s")
        val mid = app.frank.llm.ChatMessageDto.of("user", "mid")
        val hugeLast = app.frank.llm.ChatMessageDto.of("user", "x".repeat(4_000))
        val trimmed = MessageMapper.trimCloudHistory(
            listOf(sys, mid, hugeLast),
            budgetTokens = 100,
            counter = TokenCounter.approximate(),
        ).messages
        assertEquals(listOf("system", "user"), trimmed.map { it.role })
        assertEquals(hugeLast.content, trimmed[1].content)
    }

    @Test
    fun `an oversized newest tool round keeps its text but drops the payload`() {
        val sys = app.frank.llm.ChatMessageDto.of("system", "s")
        val user = app.frank.llm.ChatMessageDto.of("user", "read the whole year")
        val assistant = app.frank.llm.ChatMessageDto(
            role = "assistant",
            content = JsonPrimitive("checking"),
            toolCalls = listOf(callDto("c1", "get_trends")),
        )
        val tool = app.frank.llm.ChatMessageDto(
            role = "tool",
            content = JsonPrimitive("x".repeat(20_000)),
            toolCallId = "c1",
            name = "get_trends",
        )
        val trimmed = MessageMapper.trimCloudHistory(
            listOf(sys, user, assistant, tool),
            budgetTokens = 200,
            counter = TokenCounter.approximate(),
        )
        assertEquals(
            listOf("system", "user", "assistant", "tool"),
            trimmed.messages.map { it.role },
        )
        // The question and the reply survive verbatim ...
        assertEquals("read the whole year", (trimmed.messages[1].content as JsonPrimitive).content)
        assertEquals("checking", (trimmed.messages[2].content as JsonPrimitive).content)
        // ... only the tool payload is replaced, keeping the call/result pairing.
        val stub = trimmed.messages[3]
        assertEquals(
            "[tool result dropped: too large for the context window]",
            (stub.content as JsonPrimitive).content,
        )
        assertEquals("c1", stub.toolCallId)
        // The trimmed mass is what remains on the wire.
        assertTrue(trimmed.tokens < 200)
    }

    @Test
    fun `error tool results carry the stable error prefix on the wire`() {
        val assistant = StoredMessage(
            role = "assistant",
            text = "checking",
            toolCalls = listOf(
                ToolCall(id = "c1", type = "function", function = FunctionCall("fn", "{}")),
            ),
        )
        val flagged = StoredMessage(
            role = "tool",
            toolCallId = "c1",
            toolName = "fn",
            text = "No such item: nope.",
            isError = true,
        )
        val wire = MessageMapper.chatFileToApi(listOf(assistant, flagged), "sys")
        assertEquals(listOf("system", "assistant", "tool"), wire.map { it.role })
        assertEquals(
            app.frank.tools.ToolSchemas.ERROR_PREFIX + "No such item: nope.",
            (wire[2].content as JsonPrimitive).content,
        )
        // Already-prefixed text is not prefixed twice.
        val marked = MessageMapper.toolResultToMessage(
            ToolResultData(
                idFor = "c2",
                name = "fn",
                contentText = app.frank.tools.ToolSchemas.ERROR_PREFIX + "boom",
                isError = true,
            ),
        )
        assertEquals(app.frank.tools.ToolSchemas.ERROR_PREFIX + "boom", marked.text)
    }

    @Test
    fun `trim budget is enforced with the provided tokenizer`() {
        val counter = TokenCounter.approximate()
        val sys = app.frank.llm.ChatMessageDto.of("system", "s")
        val tail = app.frank.llm.ChatMessageDto.of("user", "new")
        val first = app.frank.llm.ChatMessageDto.of("user", "x".repeat(400))
        val second = app.frank.llm.ChatMessageDto.of("user", "y".repeat(400))
        val budget = counter.count("y".repeat(400)) + counter.count("new") + 2
        val trimmed = MessageMapper.trimCloudHistory(
            listOf(sys, first, second, tail),
            budgetTokens = budget,
            counter = counter,
        ).messages
        assertEquals(3, trimmed.size)
        assertEquals("y".repeat(400), (trimmed[1].content as JsonPrimitive).content)
    }

    private fun callDto(id: String, name: String = "fn") =
        app.frank.llm.ToolCallDto(id = id, function = app.frank.llm.FunctionCallDto(name, "{}"))

    @Test
    fun `unanswered tool call gets a placeholder result so the next request validates`() {
        val assistant = app.frank.llm.ChatMessageDto(
            role = "assistant",
            content = JsonPrimitive("checking"),
            toolCalls = listOf(callDto("c1")),
        )
        val repaired = MessageMapper.repairToolRounds(listOf(assistant))
        assertEquals(listOf("assistant", "tool"), repaired.map { it.role })
        assertEquals("c1", repaired[1].toolCallId)
        assertEquals("fn", repaired[1].name)
    }

    @Test
    fun `answered calls are left untouched`() {
        val assistant = app.frank.llm.ChatMessageDto(
            role = "assistant",
            toolCalls = listOf(callDto("c1"), callDto("c2")),
        )
        val answer = app.frank.llm.ChatMessageDto(
            role = "tool",
            content = JsonPrimitive("ok"),
            toolCallId = "c1",
        )
        val repaired = MessageMapper.repairToolRounds(listOf(assistant, answer))
        assertEquals(3, repaired.size)
        assertEquals("c2", repaired[2].toolCallId)
    }

    @Test
    fun `orphaned tool reply with no persisted request is dropped`() {
        val orphan = app.frank.llm.ChatMessageDto(
            role = "tool",
            content = JsonPrimitive("late"),
            toolCallId = "cX",
        )
        val user = app.frank.llm.ChatMessageDto.of("user", "hi")
        val repaired = MessageMapper.repairToolRounds(listOf(orphan, user))
        assertEquals(listOf("user"), repaired.map { it.role })
    }

    @Test
    fun `placeholder inserted before a following user message`() {
        val assistant =
            app.frank.llm.ChatMessageDto(role = "assistant", toolCalls = listOf(callDto("c1")))
        val user = app.frank.llm.ChatMessageDto.of("user", "and now?")
        val repaired = MessageMapper.repairToolRounds(listOf(assistant, user))
        assertEquals(listOf("assistant", "tool", "user"), repaired.map { it.role })
    }
}
