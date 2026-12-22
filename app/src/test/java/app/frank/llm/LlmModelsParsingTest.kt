package app.frank.llm

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class LlmModelsParsingTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `error body parses message`() {
        val body = """{"error":{"message":"Invalid API key","type":"auth","code":"bad_key"}}"""
        val parsed = json.decodeFromString<ErrorBody>(body)
        assertEquals("Invalid API key", parsed.error.message)
        assertEquals("bad_key", parsed.error.code)
    }

    @Test
    fun `chunk with tool call partial parses`() {
        val body =
            """{"id":"c1","choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"fn","arguments":"{\"a\":"}}]},"finish_reason":null}]}"""
        val chunk = json.decodeFromString<ChatCompletionChunk>(body)
        val tc = chunk.choices[0].delta.toolCalls!![0]
        assertEquals(0, tc.index)
        assertEquals("call_1", tc.id)
        assertEquals("fn", tc.function?.name)
    }
}
