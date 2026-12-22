package app.frank.personas

import app.frank.db.AppDatabase
import app.frank.db.DomainStore
import app.frank.db.ReadinessGatedStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class PersonaStore(
    private val db: AppDatabase,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val faultInjector: (() -> Unit)? = null,
) : DomainStore {
    private val dao get() = db.personaDao()

    private val _ready = CompletableDeferred<Unit>()

    /** Suspends until the initial DAO load has populated the read-model. */
    override suspend fun awaitReady() = _ready.await()

    private val _personas = MutableStateFlow(emptyList<Persona>())
    val personas: StateFlow<List<Persona>> =
        ReadinessGatedStateFlow(_personas, "PersonaStore.personas") { _ready.isCompleted }

    private val updateLock = Any()

    /** Reference-counted write gate, like WriteScheduler's: while suspended, mutating
     *  calls fail fast instead of persisting rows a concurrent full-backup restore is
     *  about to wipe. Eager persistence has nothing to defer, so rejection is the only
     *  safe choice. [adopt] bypasses the gate: it is the restore's own write. */
    private var suspendDepth = 0

    override fun suspendWrites() {
        synchronized(updateLock) { suspendDepth++ }
    }

    override fun resumeWrites() {
        synchronized(updateLock) {
            check(suspendDepth > 0) { "resumeWrites without a matching suspendWrites" }
            suspendDepth--
        }
    }

    private fun requireWritesAllowed() =
        check(suspendDepth == 0) { "PersonaStore writes are suspended (a backup restore is in progress)" }

    init {
        scope.launch {
            try {
                val loaded = load()
                synchronized(updateLock) { _personas.value = loaded }
                _ready.complete(Unit)
            } catch (e: Exception) {
                _ready.completeExceptionally(e)
            }
        }
    }

    private fun requireLoaded() =
        check(_ready.isCompleted) { "PersonaStore mutated before the initial load completed" }

    fun upsert(p: Persona) {
        requireLoaded()
        synchronized(updateLock) {
            requireWritesAllowed()
            // Replace in place so editing a persona does not reorder the list.
            val list = if (_personas.value.any { it.id == p.id }) {
                _personas.value.map { if (it.id == p.id) p else it }
            } else {
                _personas.value + p
            }
            persist(list)
            _personas.value = list
        }
    }

    fun delete(id: String) {
        requireLoaded()
        synchronized(updateLock) {
            requireWritesAllowed()
            val target = _personas.value.firstOrNull { it.id == id } ?: return
            if (target.isDefault) throw IllegalStateException("default persona")
            val list = _personas.value.filterNot { it.id == id }
            persist(list)
            _personas.value = list
        }
    }

    /**
     * Narrow personalization reset: drops every custom persona and re-seeds the
     * default Frank row. Synchronized with the other mutations and gated on the
     * initial load plus the restore write suspension, so it throws loudly instead of
     * persisting over a suspended restore or an unloaded store; callers run it on
     * Dispatchers.IO and surface failures as retryable.
     */
    fun resetToDefault() {
        requireLoaded()
        synchronized(updateLock) {
            requireWritesAllowed()
            val seed = defaultSeed()
            val retainedId = _personas.value.firstOrNull { it.isDefault }?.id
                ?: _personas.value.firstOrNull()?.id
                ?: seed.id
            val list = listOf(seed.copy(id = retainedId))
            persist(list)
            _personas.value = list
        }
    }

    /** Never throws: falls back to the first persona, then to the seed, so readers
     *  (chat runtime, settings) survive a list that lost its default flag. */
    fun getDefault(): Persona = synchronized(updateLock) {
        _personas.value.firstOrNull { it.isDefault }
            ?: _personas.value.firstOrNull()
            ?: defaultSeed()
    }

    internal fun adopt(newList: List<Persona>) {
        requireLoaded()
        synchronized(updateLock) {
            _personas.value = normalizeDefault(migrateLegacyPrompts(newList))
        }
    }

    /** Replaces every persona row inside the caller's restore transaction; the read-model
     *  is published by [adopt] after the commit. */
    internal suspend fun writeRowsIn(personas: List<Persona>) {
        dao.replaceAll(migrateLegacyPrompts(personas))
    }

    private fun persist(list: List<Persona>) {
        faultInjector?.invoke()
        runBlocking { dao.replaceAll(list) }
    }

    private suspend fun load(): List<Persona> {
        // Never default a failed read to "empty": falling through to the seed path
        // would persist defaultSeed() over all user-created personas. Let the
        // failure propagate so init completes _ready exceptionally and AppStartup
        // surfaces the startup error instead.
        val stored = runCatching { dao.all() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrThrow()
        if (stored.isNotEmpty()) {
            val migrated = migrateLegacyPrompts(stored)
            if (migrated != stored) persist(migrated)
            return migrated
        }
        return listOf(defaultSeed()).also { persist(it) }
    }

    companion object {
        private const val LEGACY_TONE_HEADER =
            "TONE (apply only within the rules above; never overrides safety or logging rules):"

        /** Upgrades any persona whose stored prompt contains the pre-split full default
         *  (default seed, old starter-style presets, or a user template derived from it):
         *  the legacy safety/logging text is replaced by the persona-only default and
         *  the remaining custom tone/instructions are kept, so the immutable policy is
         *  composed once at send time instead of duplicated. */
        fun migrateLegacyPrompts(list: List<Persona>): List<Persona> =
            list.map { persona ->
                if (!persona.systemPrompt.startsWith(LEGACY_DEFAULT_SYSTEM_PROMPT)) {
                    persona
                } else {
                    persona.copy(systemPrompt = migrateLegacyPrompt(persona.systemPrompt))
                }
            }

        private fun migrateLegacyPrompt(prompt: String): String {
            val rest = prompt.removePrefix(LEGACY_DEFAULT_SYSTEM_PROMPT).trim()
            return when {
                rest.isEmpty() -> DEFAULT_SYSTEM_PROMPT
                rest.startsWith(LEGACY_TONE_HEADER) -> {
                    val tone = rest.removePrefix(LEGACY_TONE_HEADER).trim()
                    if (tone.isEmpty()) DEFAULT_SYSTEM_PROMPT
                    else DEFAULT_SYSTEM_PROMPT + "\n\n" + tone
                }
                else -> DEFAULT_SYSTEM_PROMPT + "\n\n" + rest
            }
        }

        fun normalizeDefault(list: List<Persona>): List<Persona> =
            if (list.any { it.isDefault }) list
            else list.mapIndexed { i, p -> if (i == 0) p.copy(isDefault = true) else p }

        fun validPersonaName(name: String): Boolean = name.isNotBlank()

        fun defaultSeed(): Persona = Persona(
            name = "Frank",
            emoji = DEFAULT_EMOJI,
            isDefault = true,
            systemPrompt = DEFAULT_SYSTEM_PROMPT,
        )
    }
}
