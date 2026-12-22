package app.frank.chatvm

import app.frank.chat.testChatRuntime
import app.frank.personas.DEFAULT_SYSTEM_PROMPT
import app.frank.personas.IMMUTABLE_SAFETY_POLICY
import app.frank.personas.composeCoachPrompt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TurnRequestPolicyTest {

    @Test
    fun `token account includes the immutable policy when the system prompt toggle is off`() {
        val runtime = testChatRuntime()
        runtime.chatSettings.setSystemPromptEnabled(false)
        val off = TurnRequest.usage(runtime, chatPersonaId = null, messages = emptyList())
        assertTrue(off.personaTokens > 0)
        assertEquals(0, off.blockTokens.values.sum())

        val on = TurnRequest.usage(
            runtime,
            chatPersonaId = null,
            messages = emptyList(),
            systemPromptEnabled = true,
        )
        assertTrue(on.personaTokens > off.personaTokens)
    }

    @Test
    fun `composed prompt always starts with the immutable policy`() = runBlocking {
        val runtime = testChatRuntime()
        val prompt = TurnRequest.systemPrompt(runtime, DEFAULT_SYSTEM_PROMPT)
        assertTrue(prompt.startsWith(IMMUTABLE_SAFETY_POLICY))
        assertTrue(prompt.contains(DEFAULT_SYSTEM_PROMPT))
        assertEquals(IMMUTABLE_SAFETY_POLICY, composeCoachPrompt(""))
    }
}
