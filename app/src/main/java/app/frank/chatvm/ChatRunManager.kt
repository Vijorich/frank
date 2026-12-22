package app.frank.chatvm

import app.frank.chat.ChatStore
import app.frank.chat.StoredMessage
import app.frank.models.ModelRef
import app.frank.connections.ConnectionStatus
import app.frank.context.PromptVariables
import app.frank.context.formatOneDecimal
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.bmiOf
import app.frank.llm.LlmClient
import app.frank.llm.ToolDef
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class ChatRunManager(
    internal val store: ChatStore,
    internal val runtime: Lazy<ChatRuntime>,
    val scope: CoroutineScope,
    internal val ioHop: IoHop = IoHop.Default,
    internal val tokenFlushIntervalMs: Long = 150L,
    /** Stream chunk-parse dispatcher (see TurnRunner.parseDispatcher). */
    internal val parseDispatcher: CoroutineDispatcher = Dispatchers.IO,
    internal val llmOverride: LlmClient? = null,
    internal val toolsOverride: ToolExecutorPort? = null,
    internal val toolDefsOverride: (() -> List<ToolDef>)? = null,
    internal val toolServerNameOverride: ((String) -> String?)? = null,
) {
    private val sessions = ConcurrentHashMap<String, Session>()
    private val accessLock = Any()
    private val accessOrder = ArrayDeque<String>()

    private val _anyActive = MutableStateFlow(false)
    val anyActive: StateFlow<Boolean> = _anyActive.asStateFlow()

    /** Chats whose turn was deferred because no backend was reachable; every one of
     *  them is retried automatically once a provider becomes Connected again — a set,
     *  because two chats can fail backend resolution before the next connection. The
     *  failure mode per chat is kept alongside: a model-missing chat only self-heals
     *  on a fresh connection transition, while a connectivity-pending chat must fire
     *  on the current snapshot too (a later model-missing waiter's drop(1) would
     *  otherwise discard a heal that already landed and strand the connectivity
     *  chats forever). */
    private val pendingAutoRetry = MutableStateFlow<Set<String>>(emptySet())
    private val pendingRetryModelMissing = HashMap<String, Boolean>()

    /** Fire cycles consumed per chat (each re-registration, busy/evicted re-arm and
     *  failed retry counts): bounds the retry budget per offline message. */
    private val pendingRetryAttempts = HashMap<String, Int>()
    private var autoRetryJob: Job? = null

    fun session(chatId: String): Session {
        val session = sessions.getOrPut(chatId) { Session(chatId) }
        var evicted = false
        synchronized(accessLock) {
            accessOrder.remove(chatId)
            accessOrder.addLast(chatId)
            // LRU cap on live sessions: every Session holds a transcript copy and a
            // photo cache, so idle ones beyond the cap are dropped (never active or
            // busy ones — busy covers e.g. a message edit whose sendJob is in flight).
            while (sessions.size > MAX_LIVE_SESSIONS) {
                val victim = accessOrder.firstOrNull { id ->
                    // chatId itself is excluded: it is the session this call is about to
                    // return, and evicting it would orphan the caller's turns and
                    // pending retries while still handing the dead object out.
                    id != chatId && sessions[id]?.let { !it.activeNow && !it.busy } == true
                } ?: break
                accessOrder.remove(victim)
                sessions.remove(victim)?.let {
                    it.close()
                    evicted = true
                }
            }
        }
        if (evicted) refreshActive()
        return session
    }

    /** Releases the session for a deleted chat (transcript, runner, caches). */
    fun dropSession(chatId: String) {
        synchronized(accessLock) {
            accessOrder.remove(chatId)
            sessions.remove(chatId)?.let { s ->
                if (s.activeNow) s.cancel()
                s.close()
            }
        }
        pendingRetryAttempts.remove(chatId)
        if (chatId in pendingAutoRetry.value) {
            pendingRetryModelMissing.remove(chatId)
            pendingAutoRetry.value = pendingAutoRetry.value - chatId
            if (pendingAutoRetry.value.isEmpty()) {
                autoRetryJob?.cancel()
                autoRetryJob = null
            }
        }
        refreshActive()
    }

    /** Releases every session at once (the chat wipe in Diary data): the same
     *  contract as [dropSession], applied BEFORE the store rows go, so no
     *  in-flight turn keeps streaming into an already-deleted chat and no
     *  session leaks in the map after a wholesale clear. */
    fun dropAll() {
        synchronized(accessLock) {
            accessOrder.clear()
            sessions.values.forEach { s ->
                if (s.activeNow) s.cancel()
                s.close()
            }
            sessions.clear()
        }
        pendingRetryAttempts.clear()
        pendingRetryModelMissing.clear()
        if (pendingAutoRetry.value.isNotEmpty()) {
            pendingAutoRetry.value = emptySet()
            autoRetryJob?.cancel()
            autoRetryJob = null
        }
        refreshActive()
    }

    internal fun markPendingAutoRetry(chatId: String, modelMissing: Boolean) {
        // One attempt is consumed per (re)registration: the first fire is immediate,
        // later ones back off — without this, a chat whose provider stays broken under
        // a healthy second provider would hot-loop network validations forever.
        val attempts = (pendingRetryAttempts[chatId] ?: 0) + 1
        if (attempts > MAX_AUTO_RETRY_ATTEMPTS) {
            // Give up: the transcript already carries the failed turn; retrying forever
            // just burns battery, traffic and DB writes.
            Timber.w("auto-retry for chat %s abandoned after %d attempts", chatId, attempts - 1)
            pendingRetryAttempts.remove(chatId)
            pendingRetryModelMissing.remove(chatId)
            pendingAutoRetry.value = pendingAutoRetry.value - chatId
            if (pendingAutoRetry.value.isEmpty()) {
                autoRetryJob?.cancel()
                autoRetryJob = null
            }
            return
        }
        pendingRetryAttempts[chatId] = attempts
        pendingRetryModelMissing[chatId] = modelMissing
        val backoffMs = retryBackoffMs(attempts)
        pendingAutoRetry.value = pendingAutoRetry.value + chatId
        autoRetryJob?.cancel()
        // A connectivity-pending chat must also fire on the conflated current snapshot;
        // only an exclusively model-missing pending set can safely wait for a transition.
        val anyConnectivityPending = pendingRetryModelMissing.values.any { !it }
        autoRetryJob = scope.launch {
            if (backoffMs > 0) delay(backoffMs)
            val connections = runtime.value.registry.connections
            if (modelMissing && !anyConnectivityPending) {
                // Only a TRANSITION to Connected fires the retry: the connection is
                // already up (the failure was "pick a model"), and retrying on the
                // current snapshot would hot-loop.
                connections
                    .drop(1)
                    .first { list -> list.any { (_, s) -> s is ConnectionStatus.Connected } }
            } else {
                // Connectivity failure: the current snapshot counts. The Connected
                // write reaches this stateIn flow on a dispatch that can land after
                // resolveReadyBackend's re-read but before this subscription — with
                // drop(1) that initial emission would be discarded and the waiter
                // would park forever on a value that never re-emits.
                connections
                    .first { list -> list.any { (_, s) -> s is ConnectionStatus.Connected } }
            }
            firePendingRetry(coroutineContext.job)
        }
    }

    /**
     * Fires retryLastTurn for every chat whose send failed without a backend.
     *
     * An offline burst (several consecutive unanswered user messages in one chat) is
     * deliberately answered by ONE turn: the retry regenerates from the newest message
     * with the whole burst visible in history, so the single answer covers all of it.
     * Answering earlier messages individually is impossible without destroying
     * content — editUserMessage(regenerate) truncates the transcript after its target,
     * and inserting answers out of order would mean re-sequencing the append-only
     * transcript.
     */
    private fun firePendingRetry(self: Job? = null) {
        // A superseded (cancelled) waiter can still be resumed past its last suspension
        // point; only the current owner may drain the pending set, or it would retry
        // ids just added for the replacement waiter under the wrong strategy and orphan
        // the replacement job by nulling autoRetryJob.
        if (self != null && autoRetryJob !== self) return
        pendingRetryModelMissing.clear()
        val pending = pendingAutoRetry.value
        pendingAutoRetry.value = emptySet()
        autoRetryJob = null
        val rearm = mutableListOf<String>()
        for (id in pending) {
            val session = sessions[id]
            if (session == null) {
                // Evicted while pending: re-queue so the retry still fires when the
                // chat is opened again (or the attempts budget ends it).
                rearm += id
                continue
            }
            // A busy session may be running a NON-turn job (e.g. a message-edit write):
            // re-queue instead of dropping, or the deferred message strands silently.
            if (session.busy) {
                rearm += id
                continue
            }
            if (!session.retryLastTurn()) {
                // Nothing retryable (the turn was answered while pending): stale entry.
                pendingRetryAttempts.remove(id)
            }
        }
        rearm.forEach { markPendingAutoRetry(it, modelMissing = false) }
    }

    internal fun clearPendingAutoRetry(chatId: String) {
        pendingRetryAttempts.remove(chatId)
        if (chatId in pendingAutoRetry.value) {
            pendingRetryModelMissing.remove(chatId)
            pendingAutoRetry.value = pendingAutoRetry.value - chatId
            if (pendingAutoRetry.value.isEmpty()) {
                autoRetryJob?.cancel()
                autoRetryJob = null
            }
        }
    }

    internal fun refreshActive() {
        _anyActive.value = sessions.values.any { it.activeNow }
    }

    inner class Session(internal val chatId: String) {
        internal val store get() = this@ChatRunManager.store
        internal val runtime get() = this@ChatRunManager.runtime.value
        internal val scope get() = this@ChatRunManager.scope
        internal val ioHop get() = this@ChatRunManager.ioHop
        internal val tokenFlushIntervalMs get() = this@ChatRunManager.tokenFlushIntervalMs
        internal val parseDispatcher get() = this@ChatRunManager.parseDispatcher
        internal val llmOverride get() = this@ChatRunManager.llmOverride
        internal val toolsOverride get() = this@ChatRunManager.toolsOverride
        internal val toolDefsOverride get() = this@ChatRunManager.toolDefsOverride
        internal val toolServerNameOverride get() = this@ChatRunManager.toolServerNameOverride

        internal fun refreshActive() = this@ChatRunManager.refreshActive()

        internal val persist = TurnPersist(this)
        internal val tools = ToolRound(this)
        internal val loop = StreamLoop(this)

        fun activeCloudModel(): String? = loop.activeModelId()

        val messages: StateFlow<List<StoredMessage>> = persist.messages
        /** Bumps after every transcript write lands (per-token streaming flushes
         *  included — the context-usage effect's running guard turns those bumps
         *  into no-op restarts). For direct observers the ordering holds: the
         *  [messages] write precedes its bump on the same coroutine, so a new
         *  revision value always implies the settled transcript is already set.
         *  The UiState combine does NOT consume this flow and [messages]
         *  separately — it reads [transcript], which carries the pair as one
         *  atomic value, so a bumped revision can never re-combine with a stale
         *  transcript downstream. */
        val transcriptRevision: StateFlow<Long> = persist.transcriptRevision
        internal val transcript: StateFlow<TranscriptSnapshot> = persist.transcript
        val loaded: StateFlow<Boolean> = persist.loaded
        val streamingMessageId: StateFlow<String?> = loop.streamingMessageId
        val runStatus: StateFlow<RunStatus> = loop.runStatus
        val isRunning: StateFlow<Boolean> = loop.isRunning
        val error: StateFlow<String?> = loop.error
        val canContinue: StateFlow<Boolean> = loop.canContinue

        val sendJob: Job?
            get() = loop.sendJob

        internal val activeNow: Boolean
            get() = loop.activeNow

        val busy: Boolean
            get() = loop.busy

        fun clearError() {
            loop.clearError()
        }

        suspend fun loadTranscript(allowOverwrite: Boolean = false) {
            persist.loadTranscript(allowOverwrite)
        }

        fun send(
            text: String,
            images: List<String> = emptyList(),
            model: () -> String? = loop::activeModelId,
            override: ModelRef.Cloud? = null,
        ) {
            if (loop.guardRunning()) return
            loop.startTurn(text, images, model, override)
        }

        fun editUserMessage(
            id: String,
            newText: String,
            regenerate: Boolean = false,
            model: () -> String? = loop::activeModelId,
            override: ModelRef.Cloud? = null,
        ) {
            if (loop.guardRunning()) return
            val trimmed = newText.trim()
            val msgs = messages.value
            if (msgs.none { it.id == id && it.role == "user" }) return
            if (trimmed.isEmpty()) {
                // A photo-only message has blank text: an edit cannot blank it, but a
                // regenerate only needs the id (same as retryLastTurn). Refusing here
                // returned a silent success that stranded the failed turn.
                if (regenerate) loop.startRegenerate(id, "", model, override)
                return
            }
            if (!regenerate) {
                persist.updateUserText(id, trimmed)
                return
            }
            loop.startRegenerate(id, trimmed, model, override)
        }

        /** Deletes the user turn (plus its replies) and returns what was removed, so
         *  the caller can offer an undo that splices it back ([restoreUserTurn]). */
        suspend fun deleteUserMessage(id: String): UserTurnRemoval? {
            if (loop.guardRunning()) return null
            return persist.removeUserTurn(id)
        }

        fun restoreUserTurn(removal: UserTurnRemoval) {
            persist.restoreUserTurn(removal)
        }

        fun retryFailedAssistant(
            assistantMessageId: String,
            model: () -> String? = loop::activeModelId,
            override: ModelRef.Cloud? = null,
        ): Boolean {
            if (loop.guardRunning()) return false
            val msgs = messages.value
            val idx =
                msgs.indexOfFirst { it.id == assistantMessageId && it.role == "assistant" && it.isError }
            if (idx < 0) return false
            val user = msgs.subList(0, idx).lastOrNull { it.role == "user" } ?: return false
            editUserMessage(user.id, user.text, regenerate = true, model = model, override = override)
            return true
        }

        fun retryLastTurn(
            model: () -> String? = loop::activeModelId,
            override: ModelRef.Cloud? = null,
        ): Boolean {
            if (loop.guardRunning()) return false
            val msgs = messages.value
            val lastUserIdx = msgs.indexOfLast { it.role == "user" }
            if (lastUserIdx < 0) return false
            val lastUser = msgs[lastUserIdx]
            val trailing = msgs.subList(lastUserIdx + 1, msgs.size)
            val failed = trailing.lastOrNull { it.role == "assistant" && it.isError }
            if (failed != null) return retryFailedAssistant(failed.id, model, override)
            if (trailing.any { it.role == "assistant" && !it.isError }) return false
            // A photo-only message has blank text; editUserMessage starts the
            // regeneration from the id alone.
            editUserMessage(lastUser.id, lastUser.text, regenerate = true, model = model, override = override)
            return true
        }

        fun cancel() {
            loop.cancel()
        }

        /** Continues a reply the provider truncated with finish_reason=length. */
        fun continueGeneration(model: () -> String? = loop::activeModelId) {
            if (!loop.canContinue.value) return
            if (loop.guardRunning()) return
            loop.startContinue(model)
        }

        internal fun markPendingAutoRetry() =
            this@ChatRunManager.markPendingAutoRetry(chatId, tools.lastResolveWasModelMissing)

        internal fun clearPendingAutoRetry() = this@ChatRunManager.clearPendingAutoRetry(chatId)

        internal fun close() {
            loop.close()
        }
    }

    companion object {
        internal const val MAX_LIVE_SESSIONS = 8

        /** Auto-retry budget per offline message: the first fire is immediate, every
         *  later one backs off exponentially, and the message is abandoned (its failed
         *  turn stays visible in the transcript) after this many fire cycles. */
        private const val MAX_AUTO_RETRY_ATTEMPTS = 6
        private const val RETRY_BACKOFF_BASE_MS = 15_000L
        private const val RETRY_BACKOFF_MAX_MS = 4L * 60_000

        private fun retryBackoffMs(attempts: Int): Long =
            if (attempts <= 1) 0L else minOf(
                RETRY_BACKOFF_BASE_MS shl (attempts - 2),
                RETRY_BACKOFF_MAX_MS
            )
    }
}

internal fun profileVars(
    profile: HealthProfile,
    currentWeightKg: Float?,
    targetWeightKg: Float?,
    weeklyWeightChangeKg: Double?,
    today: LocalDate,
): PromptVariables = PromptVariables(
    username = profile.name,
    age = profile.ageAt(today),
    heightCm = profile.heightCm,
    weightKg = currentWeightKg,
    bmi = promptBmi(profile.heightCm, currentWeightKg),
    sex = profile.sex?.let(::displayWord) ?: "",
    activityLevel = profile.activityLevel?.let(::displayWord) ?: "",
    goalSentence = goalSentence(profile.goalDirection, targetWeightKg, weeklyWeightChangeKg),
    targetWeightKg = targetWeightKg,
    diet = profile.dietStyle?.let(::displayWord) ?: "",
    allergies = profile.allergies,
    healthConditions = profile.diseases,
    likedFoods = profile.likedFoods,
    dislikedFoods = profile.dislikedFoods,
)

internal fun goalSentence(
    direction: GoalDirection?,
    targetWeightKg: Float?,
    weeklyWeightChangeKg: Double?,
): String? {
    val d = direction ?: return null
    val pace = weeklyWeightChangeKg?.takeIf { it != 0.0 }
    return when {
        targetWeightKg != null && pace != null ->
            "Goal: ${displayWord(d)} (target ${formatOneDecimal(targetWeightKg)} kg, ${
                formatOneDecimal(
                    abs(pace).toFloat()
                )
            } kg/week)"

        targetWeightKg != null ->
            "Goal: ${displayWord(d)} (target ${formatOneDecimal(targetWeightKg)} kg)"

        pace != null ->
            "Goal: ${displayWord(d)} (${formatOneDecimal(abs(pace).toFloat())} kg/week)"

        else -> "Goal: ${displayWord(d)}"
    }
}

internal fun promptBmi(heightCm: Float?, weightKg: Float?): Float? {
    val h = heightCm ?: return null
    val w = weightKg ?: return null
    if (h <= 0f) return null
    val bmi = bmiOf(h, w)
    return bmi.takeIf { it.isFinite() && it in MIN_BMI..MAX_BMI }
}

internal fun displayWord(value: Enum<*>): String = value.name.lowercase().replace('_', ' ')

private const val MIN_BMI = 1f
private const val MAX_BMI = 200f
