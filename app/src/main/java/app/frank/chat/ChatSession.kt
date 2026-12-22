package app.frank.chat

import androidx.compose.runtime.Immutable
import androidx.room3.Entity
import androidx.room3.Index
import app.frank.llm.ToolCall
import kotlinx.serialization.Serializable
import java.util.UUID

@Immutable
@Serializable
@Entity(tableName = "chat_sessions", primaryKeys = ["id"], indices = [Index("updatedAt")])
data class ChatSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = DEFAULT_TITLE,
    val personaId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val preview: String = "",
    /** Soft-delete marker: set by ChatStore.delete, cleared by undoDelete, rows and
     *  photos are swept for good on the next launch. */
    val deletedAt: Long? = null,
    /** Rolling fold of the history the per-turn trim dropped, written by TurnRunner:
     *  the folded wire-message prefix is injected into the system block so early
     *  coaching context survives trimming. */
    val summary: String = "",
    /** Number of wire messages [summary] covers; the fold extends once the trim
     *  boundary moves past it. */
    val summaryUpTo: Int = 0,
) {
    companion object {
        const val DEFAULT_TITLE = "New chat"
    }
}

/** True while no user/assistant message has ever been committed to the session.
 *  The preview row query never filters on text (photo markers included), so the
 *  first user/assistant row always sets [ChatSession.preview], and the first user
 *  message also lifts [ChatSession.title] off the default via auto-title — default
 *  title + empty preview is therefore exactly the message-less state. The chat
 *  list hides these sessions: a "New chat" joins the list only after its first
 *  message.
 *
 *  Two deliberate boundaries, kept apart on purpose: the composer's blank-send
 *  gate ([ChatComposer]) is what makes this predicate sound — a blank text-only
 *  user row would otherwise look unstarted, and no app write path can commit one.
 *  And this VISIBILITY predicate intentionally differs from the store's CLEANUP
 *  predicates ([ChatStore.deleteIfEmpty]/[ChatStore.deleteEmptySessions], which
 *  key on message rows): a renamed-but-message-less chat stays listed yet is
 *  still swept as empty. Do not harmonize one to match the other. */
val ChatSession.isUnstarted: Boolean
    get() = title == ChatSession.DEFAULT_TITLE && preview.isEmpty()

@Immutable
@Serializable
data class StoredMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val text: String = "",
    val images: List<String> = emptyList(),
    val evictedPhotos: Int = 0,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val widgetUri: String? = null,
    val reasoning: String = "",
    val structuredContent: String = "",
    val isError: Boolean = false,
    /** Localized user-facing headline of the failed turn's provider error; persisted
     *  with the message so the error card (and Copy) survive a restart. Never mapped
     *  into wire history — the model never sees it. */
    val errorHeadline: String? = null,
    /** Raw technical detail behind [errorHeadline] (HTTP code + provider body or
     *  exception message), shown in the Details disclosure and included in Copy. */
    val errorDetail: String? = null,
    val interrupted: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    /** Provider-reported usage of the request that produced this message, flat for Room. */
    val usageInputTokens: Int? = null,
    val usageCachedReadTokens: Int? = null,
    val usageCacheWriteTokens: Int? = null,
    val usageOutputTokens: Int? = null,
) {
    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
        const val ROLE_TOOL = "tool"
    }
}

/** The flat usage columns of [StoredMessage] as one value object, or null when absent
 *  or provider-reported as all zeros. */
val StoredMessage.usage: MessageUsage?
    get() = if (usageInputTokens == null && usageCachedReadTokens == null &&
        usageCacheWriteTokens == null && usageOutputTokens == null
    ) {
        null
    } else {
        MessageUsage(
            inputTokens = usageInputTokens ?: 0,
            cachedReadTokens = usageCachedReadTokens ?: 0,
            cacheWriteTokens = usageCacheWriteTokens ?: 0,
            outputTokens = usageOutputTokens ?: 0,
        ).takeIf { it.isPresent }
    }

/** Full text for the error card's Copy action: the localized headline plus the raw
 *  technical detail, so a pasted report carries everything the provider said.
 *  Messages saved before the error fields existed fall back to the partial reply
 *  text; an empty result means there is nothing worth copying. */
val StoredMessage.fullErrorForCopy: String
    get() = listOfNotNull(
        errorHeadline?.takeIf { it.isNotBlank() },
        errorDetail?.takeIf { it.isNotBlank() },
    ).joinToString("\n\n").ifBlank { text }

/**
 * Provider-reported tokens split by billing class, so cache reads/writes can be
 * told apart from uncached input on the context sheet.
 */
@Immutable
data class MessageUsage(
    /** Uncached input tokens. */
    override val inputTokens: Int = 0,
    /** Input tokens served from the provider's prompt cache. */
    override val cachedReadTokens: Int = 0,
    /** Input tokens written into the prompt cache (Anthropic). */
    override val cacheWriteTokens: Int = 0,
    override val outputTokens: Int = 0,
) : app.frank.models.ModelPrices.Usage4 {
    val isPresent: Boolean
        get() = inputTokens > 0 || cachedReadTokens > 0 || cacheWriteTokens > 0 || outputTokens > 0

    val totalInputTokens: Int
        get() = inputTokens + cachedReadTokens + cacheWriteTokens
}

@Serializable
data class ChatFile(
    val session: ChatSession,
    val messages: List<StoredMessage> = emptyList(),
)