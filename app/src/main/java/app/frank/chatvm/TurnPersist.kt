package app.frank.chatvm

import app.frank.chat.StoredMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

/** What a removed user turn carried, so an undo can splice it back: the id of the
 *  message that preceded it (null = it opened the transcript) and the removed
 *  messages themselves (user message plus its replies), in order. */
data class UserTurnRemoval(
    val afterId: String?,
    val messages: List<StoredMessage>,
)

/** The transcript and its revision published as ONE value: the UiState
 *  combine reads this single flow for both fields, so no emission can ever
 *  pair a bumped revision with the pre-write transcript (re-combining two
 *  separate flows transiently does exactly that). */
internal data class TranscriptSnapshot(
    val messages: List<StoredMessage>,
    val revision: Long,
)

internal class TurnPersist(private val session: ChatRunManager.Session) {
    private val chatId get() = session.chatId
    private val store get() = session.store
    private val ioHop get() = session.ioHop

    val messages = MutableStateFlow(emptyList<StoredMessage>())
    val loaded = MutableStateFlow(false)

    /** Bumped after every [messages] mutation lands. Ordering invariant: the
     *  transcript write happens first, on the same coroutine, so any observer
     *  that sees a new revision value is guaranteed the matching [messages] value
     *  is already set. The context-usage recompute in ChatScreen keys on this
     *  instead of message content (which would restart per streaming token
     *  flush) or a settle delay (which would race the store write it waits for).
     *  Consumers that need the revision AND the transcript together (the UiState
     *  combine) must read [transcript] instead: only that flow guarantees the
     *  pairing survives a combine chain. */
    private val revision = MutableStateFlow(0L)
    val transcriptRevision: StateFlow<Long> = revision.asStateFlow()

    /** The (messages, revision) pair, updated as one atomic value per mutation.
     *  Every value this flow ever emits is internally consistent — a revision is
     *  never visible without the transcript it reports. */
    private val _transcript = MutableStateFlow(TranscriptSnapshot(emptyList(), 0L))
    val transcript: StateFlow<TranscriptSnapshot> = _transcript.asStateFlow()

    /** The single mutation path for the in-memory transcript: the [messages]
     *  write, the revision bump and the [transcript] pair publication, all in
     *  one step. Unchanged content publishes nothing, so a no-op load does not
     *  bump the revision. Every writer must go through this so the revision is
     *  a complete signal of settled transcript state. */
    internal fun mutate(transform: (MutableList<StoredMessage>) -> MutableList<StoredMessage>) {
        var published: TranscriptSnapshot? = null
        _transcript.update { cur ->
            // Reset per CAS attempt: a failed iteration's capture must not
            // survive into a retry that turns out to be a no-op, or the
            // mirrors below would be written from a stale snapshot.
            published = null
            val next = transform(cur.messages.toMutableList())
            if (next == cur.messages) cur
            else TranscriptSnapshot(next, cur.revision + 1).also { published = it }
        }
        val snap = published ?: return
        messages.value = snap.messages
        revision.value = snap.revision
    }

    suspend fun loadTranscript(allowOverwrite: Boolean = false) {
        try {
            val loadedMessages = ioHop { store.get(chatId)?.messages } ?: emptyList()
            mutate { current ->
                if (allowOverwrite || current.isEmpty()) loadedMessages.toMutableList() else current
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "loadTranscript failed for chat %s", chatId)
        } finally {
            loaded.value = true
        }
    }

    suspend fun appendUserMessage(text: String, images: List<String>): StoredMessage {
        val base = StoredMessage(role = StoredMessage.ROLE_USER, text = text)
        val userMsg = if (images.isEmpty()) base else ioHop {
            base.copy(images = store.persistPhotos(chatId, base.id, images))
        }
        appendMessage(userMsg)
        return userMsg
    }

    // ---- Message writes: persist and mirror in one step ----
    //
    // Every message write is a store call plus a transcript mutation. Hand-rolling
    // that pair at each call site leaves a window between them: a cancellation (a
    // stop tap, an evicted scope) can land the store write without the mirror, or
    // the reverse, and the transcript then disagrees with the DB until the next
    // load. These three helpers ARE the pair, taken once per write.

    suspend fun appendMessage(msg: StoredMessage) {
        ioHop { store.appendMessage(chatId, msg) }
        mutate { (it + msg).toMutableList() }
    }

    /** Patches one message. [patch] must be a pure field patch: it is applied to
     *  the stored row and to the current in-memory copy, so concurrent field
     *  changes to other columns survive on both sides. A patch that changes nothing
     *  writes nothing (a settle that adds no new field stays a no-op). */
    suspend fun updateMessage(id: String, patch: (StoredMessage) -> StoredMessage) {
        // Read the atomic snapshot, not the [messages] mirror: [mutate] publishes the
        // snapshot first and the mirror after, so a concurrent mutator can leave the
        // mirror a row behind and a skip decision taken on it could drop a real write.
        val current = _transcript.value.messages.firstOrNull { it.id == id } ?: return
        if (patch(current) == current) return
        ioHop { store.updateMessage(chatId, id, patch) }
        mutate { list -> list.map { if (it.id == id) patch(it) else it }.toMutableList() }
    }

    suspend fun removeMessage(id: String) {
        ioHop { store.removeMessage(chatId, id) }
        mutate { list -> list.filterNot { it.id == id }.toMutableList() }
    }

    fun updateUserText(id: String, trimmed: String) {
        session.loop.launchSendJob {
            updateMessage(id) { it.copy(text = trimmed) }
        }
    }

    suspend fun updateUserTextAndTruncate(id: String, trimmed: String) {
        updateMessage(id) { it.copy(text = trimmed) }
        ioHop { store.truncateAfter(chatId, id) }
        loadTranscript(allowOverwrite = true)
    }

    suspend fun removeUserTurn(id: String): UserTurnRemoval? {
        val msgs = messages.value
        val idx = msgs.indexOfFirst { it.id == id && it.role == StoredMessage.ROLE_USER }
        if (idx < 0) return null
        val nextUser =
            msgs.subList(idx + 1, msgs.size).indexOfFirst { it.role == StoredMessage.ROLE_USER }
        val keepUntil = if (nextUser < 0) msgs.size else idx + 1 + nextUser
        val removal = UserTurnRemoval(
            afterId = msgs.getOrNull(idx - 1)?.id,
            messages = msgs.subList(idx, keepUntil).toList(),
        )
        ioHop { store.removeTurn(chatId, id) }
        mutate { list -> list.filterIndexed { i, _ -> i !in idx until keepUntil }.toMutableList() }
        return removal
    }

    fun restoreUserTurn(removal: UserTurnRemoval) {
        session.loop.launchSendJob {
            runCatching {
                ioHop { store.restoreTurn(chatId, removal.afterId, removal.messages) }
                mutate { list ->
                    val anchorIdx = list.indexOfFirst { it.id == removal.afterId }
                    val insertAt = when {
                        removal.afterId == null -> 0
                        anchorIdx >= 0 -> anchorIdx + 1
                        else -> list.size
                    }
                    list.toMutableList().apply { addAll(insertAt, removal.messages) }
                }
            }.onFailure {
                Timber.e(it, "restoreUserTurn failed for chat %s", chatId)
            }
        }
    }

    fun persistInterrupted(id: String) {
        session.scope.launch {
            runCatching {
                ioHop {
                    store.updateMessage(
                        chatId,
                        id
                    ) { it.copy(interrupted = true) }
                }
            }
                .onFailure {
                    Timber.e(
                        it,
                        "persistInterrupted failed for chat %s message %s",
                        chatId,
                        id
                    )
                }
        }
    }
}
