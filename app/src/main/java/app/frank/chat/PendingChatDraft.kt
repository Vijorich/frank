package app.frank.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A photo the draft carries into the fresh chat: the temp camera file survives
 *  until the chat pane encodes it, then deletes it (the URI is a FileProvider
 *  grant into our own cache, never persisted anywhere). */
data class PendingChatPhoto(
    val uri: String,
    val tempPath: String,
)

/**
 * One-shot bridge from a deep link/notification to a fresh chat. The list pane
 * claims the request (creating exactly one chat), and the chat pane consumes the
 * payload into its composer draft (photo attached and queued for encoding).
 */
object PendingChatDraft {
    private val _request = MutableStateFlow(0L)
    val request: StateFlow<Long> = _request

    private var payload: Payload? = null
    private var claimed = false

    fun offer(value: String, photo: PendingChatPhoto? = null) {
        payload = Payload(value, photo)
        claimed = false
        _request.value = _request.value + 1
    }

    /** True exactly once per offered draft, so recomposition cannot spawn chats. */
    fun claim(): Boolean {
        if (claimed || payload == null) return false
        claimed = true
        return true
    }

    fun consume(): Payload? = payload.also { payload = null }

    data class Payload(val text: String, val photo: PendingChatPhoto?)
}
