package app.frank.chat

import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTurnGroupingTest {

    private fun msg(
        role: String,
        text: String = "",
        reasoning: String = "",
        widgetUri: String? = null,
        toolCalls: List<ToolCall> = emptyList(),
        isError: Boolean = false,
        interrupted: Boolean = false,
        createdAt: Long = 0L,
    ) = StoredMessage(
        role = role,
        text = text,
        reasoning = reasoning,
        widgetUri = widgetUri,
        toolCalls = toolCalls,
        isError = isError,
        interrupted = interrupted,
        createdAt = createdAt,
    )

    @Test
    fun `a completed tool turn keeps widgets and the final answer, hides process`() {
        val user = msg(StoredMessage.ROLE_USER, "Lunch?", createdAt = 1_000)
        val toolRound = msg(StoredMessage.ROLE_ASSISTANT, reasoning = "Looking up food", createdAt = 2_000)
        val tool = msg(
            StoredMessage.ROLE_TOOL,
            text = "Meal logged",
            widgetUri = "ui://meal",
            createdAt = 3_000,
        )
        val final = msg(StoredMessage.ROLE_ASSISTANT, "Logged.", createdAt = 4_000)

        val turn = chatTurns(listOf(user, toolRound, tool, final), running = false).single()

        assertTrue(turn.hasProcess)
        assertEquals(final.id, turn.finalAssistantId)
        assertEquals(toolRound.id, turn.summaryAnchorId)
        assertEquals(setOf(toolRound.id, tool.id), turn.processIds)
        assertEquals(setOf(tool.id), turn.widgetIds)
        assertEquals(3_000L, turn.durationMs)
        assertFalse(turn.isRunning)
        assertFalse(turn.hasError)
    }

    @Test
    fun `an assistant tool-call round is process, not the final answer`() {
        val user = msg(StoredMessage.ROLE_USER, "Log it", createdAt = 1_000)
        val call = msg(
            StoredMessage.ROLE_ASSISTANT,
            text = "Let me check",
            toolCalls = listOf(
                ToolCall(
                    id = "call-1",
                    function = FunctionCall(name = "log_meal", arguments = "{}"),
                )
            ),
            createdAt = 2_000,
        )
        val tool = msg(StoredMessage.ROLE_TOOL, "Logged", createdAt = 3_000)
        val final = msg(StoredMessage.ROLE_ASSISTANT, "Done", createdAt = 4_000)

        val turn = chatTurns(listOf(user, call, tool, final), running = false).single()

        assertEquals(final.id, turn.finalAssistantId)
        assertTrue(turn.processIds.contains(call.id))
        assertEquals(call.id, turn.summaryAnchorId)
    }

    @Test
    fun `the running turn is not collapsed`() {
        val user = msg(StoredMessage.ROLE_USER, "Lunch?", createdAt = 1_000)
        val tool = msg(StoredMessage.ROLE_TOOL, "Working", createdAt = 2_000)

        val turn = chatTurns(listOf(user, tool), running = true).single()

        assertTrue(turn.isRunning)
        assertTrue(turn.hasProcess)
    }

    @Test
    fun `a reasoning-only reply anchors the summary on the final assistant`() {
        val user = msg(StoredMessage.ROLE_USER, "Hmm", createdAt = 1_000)
        val reply = msg(StoredMessage.ROLE_ASSISTANT, reasoning = "Let me think", createdAt = 2_000)

        val turn = chatTurns(listOf(user, reply), running = false).single()

        assertTrue(turn.hasProcess)
        assertEquals(reply.id, turn.finalAssistantId)
        assertEquals(reply.id, turn.summaryAnchorId)
        assertEquals(emptySet<String>(), turn.processIds)
    }

    @Test
    fun `each user message starts a new turn`() {
        val firstUser = msg(StoredMessage.ROLE_USER, "One", createdAt = 1_000)
        val firstReply = msg(StoredMessage.ROLE_ASSISTANT, "First", createdAt = 2_000)
        val secondUser = msg(StoredMessage.ROLE_USER, "Two", createdAt = 3_000)
        val secondReply = msg(StoredMessage.ROLE_ASSISTANT, "Second", createdAt = 4_000)

        val turns = chatTurns(listOf(firstUser, firstReply, secondUser, secondReply), running = false)

        assertEquals(2, turns.size)
        assertEquals(firstReply.id, turns[0].finalAssistantId)
        assertEquals(secondReply.id, turns[1].finalAssistantId)
        assertTrue(turns[0].processIds.isEmpty())
        assertNull(turns[0].summaryAnchorId)
    }

    @Test
    fun `error and interruption are carried to the summary`() {
        val user = msg(StoredMessage.ROLE_USER, "Try", createdAt = 1_000)
        val tool = msg(StoredMessage.ROLE_TOOL, "Failed", isError = true, createdAt = 2_000)
        val final = msg(
            StoredMessage.ROLE_ASSISTANT,
            "Stopped",
            isError = true,
            interrupted = true,
            createdAt = 3_000,
        )

        val turn = chatTurns(listOf(user, tool, final), running = false).single()

        assertTrue(turn.hasError)
        assertTrue(turn.interrupted)
        assertEquals(tool.id, turn.summaryAnchorId)
    }
}
