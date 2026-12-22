package app.frank.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryableLastTurnTest {

    private fun msg(id: String, role: String, isError: Boolean = false) =
        StoredMessage(id = id, role = role, isError = isError)

    @Test
    fun `empty transcript has nothing to retry`() {
        assertFalse(retryableLastTurn(emptyList()))
    }

    @Test
    fun `orphaned user message is retryable`() {
        assertTrue(retryableLastTurn(listOf(msg("u1", "user"))))
    }

    @Test
    fun `errored assistant reply is retryable`() {
        assertTrue(
            retryableLastTurn(
                listOf(
                    msg("u1", "user"),
                    msg("a1", "assistant", isError = true)
                )
            )
        )
    }

    @Test
    fun `healthy assistant reply is not retryable`() {
        assertFalse(retryableLastTurn(listOf(msg("u1", "user"), msg("a1", "assistant"))))
    }

    @Test
    fun `older error behind a healthy later turn is not retryable`() {
        assertFalse(
            retryableLastTurn(
                listOf(
                    msg("u1", "user"),
                    msg("a1", "assistant", isError = true),
                    msg("u2", "user"),
                    msg("a2", "assistant"),
                ),
            ),
        )
    }

    @Test
    fun `errored assistant with trailing tool messages is retryable`() {
        assertTrue(
            retryableLastTurn(
                listOf(
                    msg("u1", "user"),
                    msg("a1", "assistant", isError = true),
                    msg("t1", "tool"),
                ),
            ),
        )
    }

    @Test
    fun `canRetryNow is false while busy even when the turn is retryable`() {
        assertFalse(canRetryNow(listOf(msg("u1", "user")), busy = true))
        assertFalse(
            canRetryNow(
                listOf(msg("u1", "user"), msg("a1", "assistant", isError = true)),
                busy = true
            )
        )
    }

    @Test
    fun `canRetryNow is true for a retryable turn while idle`() {
        assertTrue(canRetryNow(listOf(msg("u1", "user")), busy = false))
    }

    @Test
    fun `canRetryNow is false when no retryable turn exists, busy or idle`() {
        assertFalse(canRetryNow(emptyList(), busy = false))
        assertFalse(canRetryNow(listOf(msg("u1", "user"), msg("a1", "assistant")), busy = false))
        assertFalse(canRetryNow(listOf(msg("u1", "user"), msg("a1", "assistant")), busy = true))
    }
}
