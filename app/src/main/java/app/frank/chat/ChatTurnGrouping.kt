package app.frank.chat

/**
 * One user turn: the user message plus every assistant/tool message it produced.
 *
 * [processIds] are the technical messages hidden when the turn is collapsed:
 * assistant rounds, tool results and the assistant's reasoning. [widgetIds] stay
 * visible after completion because they are data panels, not process detail.
 * [summaryAnchorId] is the first technical message, where the one-line summary is
 * rendered; it is also the final assistant when that reply only has reasoning.
 */
internal data class ChatTurn(
    val key: String,
    val userMessageId: String?,
    val messageIds: Set<String>,
    val processIds: Set<String>,
    val widgetIds: Set<String>,
    val finalAssistantId: String?,
    val summaryAnchorId: String?,
    val durationMs: Long,
    val isRunning: Boolean,
    val hasError: Boolean,
    val interrupted: Boolean,
) {
    val hasProcess: Boolean get() = summaryAnchorId != null
}

/**
 * Splits a flat transcript into user turns. A turn starts at each user message;
 * assistant/tool rows before the first user message form their own turn so a
 * partially restored history is still renderable.
 *
 * Pure and cheap: the list is walked once, and the result depends only on message
 * identity/role/text presence, not on streaming token text.
 */
internal fun chatTurns(messages: List<StoredMessage>, running: Boolean): List<ChatTurn> {
    if (messages.isEmpty()) return emptyList()

    val segments = mutableListOf<MutableList<StoredMessage>>()
    var current = mutableListOf<StoredMessage>()
    for (message in messages) {
        if (message.role == StoredMessage.ROLE_USER && current.isNotEmpty()) {
            segments += current
            current = mutableListOf()
        }
        current += message
    }
    if (current.isNotEmpty()) segments += current

    return segments.mapIndexed { index, segment ->
        val user = segment.firstOrNull { it.role == StoredMessage.ROLE_USER }
        val nonUser = segment.filter { it.role != StoredMessage.ROLE_USER }
        val finalAssistant = nonUser
            .lastOrNull {
                it.role == StoredMessage.ROLE_ASSISTANT &&
                    it.toolCalls.isEmpty() &&
                    (it.text.isNotBlank() || it.images.isNotEmpty())
            }
            ?: nonUser.lastOrNull {
                it.role == StoredMessage.ROLE_ASSISTANT && it.toolCalls.isEmpty()
            }
        val process = nonUser.filter { it.id != finalAssistant?.id }
        val finalHasReasoning = finalAssistant?.reasoning?.isNotBlank() == true
        val anchor = process.firstOrNull()?.id
            ?: finalAssistant?.id?.takeIf { finalHasReasoning }
        val start = user?.createdAt ?: segment.first().createdAt
        val end = finalAssistant?.createdAt ?: segment.last().createdAt
        ChatTurn(
            key = user?.id ?: segment.first().id,
            userMessageId = user?.id,
            messageIds = segment.map { it.id }.toSet(),
            processIds = process.map { it.id }.toSet(),
            widgetIds = segment.filter { it.widgetUri != null }.map { it.id }.toSet(),
            finalAssistantId = finalAssistant?.id,
            summaryAnchorId = anchor,
            durationMs = (end - start).coerceAtLeast(0),
            isRunning = running && index == segments.lastIndex,
            hasError = finalAssistant?.isError == true ||
                (finalAssistant == null && nonUser.any { it.isError }),
            interrupted = finalAssistant?.interrupted == true,
        )
    }
}
