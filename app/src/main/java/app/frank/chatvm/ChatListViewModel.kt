package app.frank.chatvm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.chat.ChatSession
import app.frank.chat.ChatStore
import app.frank.chat.isUnstarted
import app.frank.personas.Persona
import app.frank.personas.PersonaRepository
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface IoHop {
    suspend operator fun <T> invoke(block: () -> T): T

    /** Same hop for suspend blocks (tool execution, stream-adjacent IO). */
    suspend fun <T> invokeSuspend(block: suspend () -> T): T

    object Default : IoHop {
        override suspend operator fun <T> invoke(block: () -> T): T =
            withContext(Dispatchers.IO) { block() }

        override suspend fun <T> invokeSuspend(block: suspend () -> T): T =
            withContext(Dispatchers.IO) { block() }
    }

    object Direct : IoHop {
        override suspend operator fun <T> invoke(block: () -> T): T = block()

        override suspend fun <T> invokeSuspend(block: suspend () -> T): T = block()
    }
}

data class ChatListDeps(
    val store: ChatStore,
    /** Present in production; deleting a chat must also release its run session. */
    val runManager: ChatRunManager? = null,
) {
    companion object {
        fun preview(store: ChatStore): ChatListDeps = ChatListDeps(store)
    }
}

/** Pops an empty chat when its route leaves the back stack, without requiring the
 *  list screen's ViewModel to be Activity-scoped. */
internal fun dropEmptyChatOnLeave(
    deps: ChatListDeps,
    scope: CoroutineScope,
    id: String,
    onIo: IoHop = IoHop.Default,
) {
    scope.launch {
        if (onIo { deps.store.deleteIfEmpty(id) }) deps.runManager?.dropSession(id)
    }
}

/** One-shot events the chat-list shell renders outside the state. */
sealed interface ChatListEffect {
    /** Chat soft-deleted; the snackbar's undo restores it until the next-launch sweep. */
    @Immutable
    data class ChatDeleted(val id: String) : ChatListEffect
}

sealed interface ChatListError {
    @Immutable data object Search : ChatListError
    @Immutable data object Create : ChatListError
    @Immutable data class Delete(val id: String) : ChatListError
    @Immutable data class UndoDelete(val id: String) : ChatListError
    @Immutable data class Rename(val id: String, val title: String) : ChatListError
}

@Immutable
data class ChatListUiState(
    val sessions: ImmutableList<ChatSession> = persistentListOf(),
    val contentHits: ImmutableMap<String, String> = persistentMapOf(),
    val personas: ImmutableList<Persona> = persistentListOf(),
    val currentPersona: Persona? = null,
    val error: ChatListError? = null,
) {
    /** The same fallback as ChatRouter: an assigned persona wins, including its
     *  current edits; an unassigned or missing persona follows current(). */
    fun personaFor(session: ChatSession): Persona? =
        session.personaId?.let { id -> personas.firstOrNull { it.id == id } } ?: currentPersona
}

class ChatListViewModel(
    private val deps: ChatListDeps,
    execScope: CoroutineScope? = null,
    private val onIo: IoHop = IoHop.Default,
    private val personaRepo: PersonaRepository? = null,
) : ViewModel() {
    private val scope = execScope ?: viewModelScope

    // Serializes the sweep+create pair: two concurrent createChat calls could otherwise
    // interleave as A.sweep -> A.create -> B.sweep -> B.create, where B's sweep deletes
    // A's freshly created (still empty) chat and A navigates into a deleted chat.
    private val createMutex = Mutex()

    private val query = MutableStateFlow("")
    private val searchRetries = MutableStateFlow(0)
    private val error = MutableStateFlow<ChatListError?>(null)

    private val _effects = Channel<ChatListEffect>(Channel.BUFFERED)

    /** One-shot events for the screen shell (undo snackbars). */
    val effects: Flow<ChatListEffect> = _effects.receiveAsFlow()

    @OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val contentHits: Flow<Map<String, String>> = combine(query, searchRetries) { q, _ -> q }
        // Clearing search is immediate; only typing pays the debounce.
        .debounce { q -> if (q.isBlank()) 0L else 250L }
        .mapLatest { q ->
            if (q.isBlank()) {
                clearError(ChatListError.Search)
                emptyMap()
            } else {
                storeCall(ChatListError.Search) { onIo { deps.store.searchContent(q) } }
                    .getOrDefault(emptyMap())
            }
        }

    private val personaList: Flow<List<Persona>> = personaRepo?.personas ?: flowOf(emptyList())
    private val currentPersona: Flow<Persona?> = personaRepo?.let { repo ->
        // current() depends on both streams: selection changes and persona renames
        // must produce a fresh fallback for every unassigned chat.
        combine(repo.personas, repo.selected) { _, _ -> repo.current() }
    } ?: flowOf(null)

    val state: StateFlow<ChatListUiState> = combine(
        deps.store.sessions,
        contentHits,
        personaList,
        currentPersona,
        error,
    ) { sessions, hits, personas, current, failure ->
        ChatListUiState(
            // Unstarted sessions stay out of the list: a chat born from "New chat"
            // becomes a list row only when its first message lands.
            sessions = sessions.filterNot { it.isUnstarted }.toImmutableList(),
            contentHits = hits.toImmutableMap(),
            personas = personas.toImmutableList(),
            currentPersona = current,
            error = failure,
        )
    }.stateIn(
        scope,
        SharingStarted.Eagerly,
        ChatListUiState(
            sessions = deps.store.sessions.value.filterNot { it.isUnstarted }.toImmutableList(),
            personas = personaRepo?.personas?.value.orEmpty().toImmutableList(),
            currentPersona = personaRepo?.current(),
        ),
    )

    private fun clearError(failure: ChatListError) {
        error.update { current -> if (current == failure) null else current }
    }

    private suspend fun <T> storeCall(
        failure: ChatListError,
        block: suspend () -> T,
    ): Result<T> = try {
        Result.success(block()).also { clearError(failure) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        error.value = failure
        Result.failure(e)
    }

    fun onQueryChange(value: String) {
        query.value = value
    }

    fun retry(failure: ChatListError, onCreated: (String) -> Unit) {
        when (failure) {
            ChatListError.Search -> searchRetries.update { it + 1 }
            ChatListError.Create -> createChat(onCreated)
            is ChatListError.Delete -> deleteChat(failure.id)
            is ChatListError.UndoDelete -> undoDeleteChat(failure.id)
            is ChatListError.Rename -> renameChat(failure.id, failure.title)
        }
    }

    fun createChat(onCreated: (String) -> Unit) {
        scope.launch {
            createMutex.withLock {
                storeCall(ChatListError.Create) {
                    onIo { deps.store.deleteEmptySessions() }.forEach { deps.runManager?.dropSession(it) }
                    onIo { deps.store.create().id }
                }.onSuccess(onCreated)
            }
        }
    }

    fun onChatLeft(id: String) {
        dropEmptyChatOnLeave(deps, scope, id, onIo)
    }

    fun deleteChat(id: String) {
        scope.launch {
            storeCall(ChatListError.Delete(id)) {
                // Release the run session BEFORE the soft delete: an in-flight turn must
                // see the drop first, not write into an already-deleted chat.
                deps.runManager?.dropSession(id)
                onIo { deps.store.delete(id) }
            }.onSuccess { _effects.trySend(ChatListEffect.ChatDeleted(id)) }
        }
    }

    fun undoDeleteChat(id: String) {
        scope.launch {
            storeCall(ChatListError.UndoDelete(id)) { onIo { deps.store.undoDelete(id) } }
        }
    }

    fun renameChat(id: String, title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            storeCall(ChatListError.Rename(id, trimmed)) { onIo { deps.store.rename(id, trimmed) } }
        }
    }
}
