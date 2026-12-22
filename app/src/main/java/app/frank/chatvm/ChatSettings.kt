package app.frank.chatvm

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.frank.SettingsDataStore
import app.frank.setOrRemove
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/** Complete, serializable view of [ChatSettings] for full backup/restore. */
@Serializable
data class ChatSettingsSnapshot(
    val systemPromptEnabled: Boolean = true,
    val householdTools: Boolean = true,
    val importExportTools: Boolean = true,
    val healthReads: Boolean = true,
    val customSuggestions: List<String> = emptyList(),
    val temperature: Float? = null,
    val maxTokens: Int? = null,
    val maxTurnTokens: Long? = null,
)

/**
 * Backed by a Preferences DataStore ("chat_settings"). The one-time blocking initial
 * read is acceptable for this tiny settings file; setters update the StateFlow
 * immediately and persist asynchronously. Setters and [replaceAll] share one lock so a
 * restore cannot interleave with a UI setting write.
 */
@SingleIn(AppScope::class)
@Inject
class ChatSettings(context: Context) {

    private val dataStore = SettingsDataStore.of(context.applicationContext, FILE_NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val lastWriteFailed: StateFlow<Boolean> = dataStore.lastWriteFailed

    private val seed = dataStore.readBlocking()

    private val _systemPromptEnabled = MutableStateFlow(seed[keySystemPrompt] ?: true)
    val systemPromptEnabled: StateFlow<Boolean> = _systemPromptEnabled

    /** Sampling temperature override; null sends no temperature (provider default). */
    private val _temperature = MutableStateFlow(seed[keyTemperature])
    val temperature: StateFlow<Float?> = _temperature

    /** Output token cap override; null lets each wire format apply its own default. */
    private val _maxTokens = MutableStateFlow(seed[keyMaxTokens])
    val maxTokens: StateFlow<Int?> = _maxTokens

    /** Soft per-turn budget in billed tokens (input + cache + output across all
     *  rounds of one turn); null = unlimited. */
    private val _maxTurnTokens = MutableStateFlow(seed[keyMaxTurnTokens])
    val maxTurnTokens: StateFlow<Long?> = _maxTurnTokens

    /** User-authored empty-chat suggestion texts; empty = use the dynamic defaults. */
    private val _customSuggestions = MutableStateFlow(parseSuggestions(seed[keySuggestions]))
    val customSuggestions: StateFlow<List<String>> = _customSuggestions

    /** Whether coach requests carry the household tools (menu plan, shopping list,
     *  recipes). Off = smaller requests for users who never use the kitchen. */
    private val _householdTools = MutableStateFlow(seed[keyHouseholdTools] ?: true)
    val householdTools: StateFlow<Boolean> = _householdTools

    /** Bulk import and full export tools. */
    private val _importExportTools = MutableStateFlow(seed[keyImportExportTools] ?: true)
    val importExportTools: StateFlow<Boolean> = _importExportTools

    /** Health Connect activity reads (activity summary, energy expenditure). */
    private val _healthReads = MutableStateFlow(seed[keyHealthReads] ?: true)
    val healthReads: StateFlow<Boolean> = _healthReads

    fun retryPersist() = dataStore.retryPersist(scope)

    fun setHouseholdTools(on: Boolean) = synchronized(this) {
        _householdTools.value = on
        dataStore.editAsync(scope) { it[keyHouseholdTools] = on }
    }

    fun setImportExportTools(on: Boolean) = synchronized(this) {
        _importExportTools.value = on
        dataStore.editAsync(scope) { it[keyImportExportTools] = on }
    }

    fun setHealthReads(on: Boolean) = synchronized(this) {
        _healthReads.value = on
        dataStore.editAsync(scope) { it[keyHealthReads] = on }
    }

    fun setCustomSuggestions(values: List<String>) = synchronized(this) {
        val sanitized = sanitizeSuggestions(values)
        _customSuggestions.value = sanitized
        dataStore.put(
            scope,
            keySuggestions,
            sanitized.takeIf { it.isNotEmpty() }?.joinToString("\n"),
        )
    }

    fun setSystemPromptEnabled(on: Boolean) = synchronized(this) {
        _systemPromptEnabled.value = on
        dataStore.editAsync(scope) { it[keySystemPrompt] = on }
    }

    fun setMaxTurnTokens(value: Long?) = synchronized(this) {
        val sanitized = value?.takeIf { it > 0 }
        _maxTurnTokens.value = sanitized
        dataStore.put(scope, keyMaxTurnTokens, sanitized)
    }

    fun setTemperature(value: Float?) = synchronized(this) {
        val sanitized = sanitizeTemperature(value)
        _temperature.value = sanitized
        dataStore.put(scope, keyTemperature, sanitized)
    }

    fun setMaxTokens(value: Int?) = synchronized(this) {
        val sanitized = value?.takeIf { it > 0 }
        _maxTokens.value = sanitized
        dataStore.put(scope, keyMaxTokens, sanitized)
    }

    fun snapshot(): ChatSettingsSnapshot = synchronized(this) {
        ChatSettingsSnapshot(
            systemPromptEnabled = _systemPromptEnabled.value,
            householdTools = _householdTools.value,
            importExportTools = _importExportTools.value,
            healthReads = _healthReads.value,
            customSuggestions = _customSuggestions.value,
            temperature = _temperature.value,
            maxTokens = _maxTokens.value,
            maxTurnTokens = _maxTurnTokens.value,
        )
    }

    fun replaceAll(s: ChatSettingsSnapshot) = synchronized(this) {
        val systemPrompt = s.systemPromptEnabled
        val household = s.householdTools
        val importExport = s.importExportTools
        val health = s.healthReads
        val suggestions = sanitizeSuggestions(s.customSuggestions)
        val temperature = sanitizeTemperature(s.temperature)
        val maxTokens = s.maxTokens?.takeIf { it > 0 }
        val maxTurnTokens = s.maxTurnTokens?.takeIf { it > 0 }
        dataStore.editAsync(scope) {
            it[keySystemPrompt] = systemPrompt
            it[keyHouseholdTools] = household
            it[keyImportExportTools] = importExport
            it[keyHealthReads] = health
            it.setOrRemove(
                keySuggestions,
                suggestions.takeIf { it.isNotEmpty() }?.joinToString("\n"),
            )
            it.setOrRemove(keyTemperature, temperature)
            it.setOrRemove(keyMaxTokens, maxTokens)
            it.setOrRemove(keyMaxTurnTokens, maxTurnTokens)
        }
        _systemPromptEnabled.value = systemPrompt
        _householdTools.value = household
        _importExportTools.value = importExport
        _healthReads.value = health
        _customSuggestions.value = suggestions
        _temperature.value = temperature
        _maxTokens.value = maxTokens
        _maxTurnTokens.value = maxTurnTokens
    }

    companion object {
        // The accepted temperature bounds, public so CoachScreen's parse rules are
        // DERIVED from the store instead of restating its sanitizer (a bound change
        // here must not silently re-open the accepted-here-clamped-there gap).
        const val TEMPERATURE_MIN = 0f
        const val TEMPERATURE_MAX = 2f
        const val MAX_CUSTOM_SUGGESTIONS = 6
        const val MAX_SUGGESTION_CHARS = 80

        private const val KEY_SYSTEM_PROMPT = "system_prompt_enabled"
        private const val KEY_HOUSEHOLD_TOOLS = "household_tools_enabled"
        private const val KEY_IMPORT_EXPORT_TOOLS = "import_export_tools_enabled"
        private const val KEY_HEALTH_READS = "health_reads_enabled"
        private const val KEY_SUGGESTIONS = "custom_suggestions"
        private const val KEY_TEMPERATURE = "temperature"
        private const val KEY_MAX_TOKENS = "max_tokens"
        private const val KEY_MAX_TURN_TOKENS = "max_turn_tokens"
        private const val FILE_NAME = "chat_settings"
        private val keySystemPrompt = booleanPreferencesKey(KEY_SYSTEM_PROMPT)
        private val keyHouseholdTools = booleanPreferencesKey(KEY_HOUSEHOLD_TOOLS)
        private val keyImportExportTools = booleanPreferencesKey(KEY_IMPORT_EXPORT_TOOLS)
        private val keyHealthReads = booleanPreferencesKey(KEY_HEALTH_READS)
        private val keyTemperature = floatPreferencesKey(KEY_TEMPERATURE)
        private val keyMaxTokens = intPreferencesKey(KEY_MAX_TOKENS)
        private val keyMaxTurnTokens = longPreferencesKey(KEY_MAX_TURN_TOKENS)
        private val keySuggestions = stringPreferencesKey(KEY_SUGGESTIONS)

        internal fun sanitizeSuggestions(values: List<String>): List<String> =
            values.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_CUSTOM_SUGGESTIONS)
                .map { it.take(MAX_SUGGESTION_CHARS) }
                .toList()

        private fun sanitizeTemperature(value: Float?): Float? =
            value?.takeIf { it.isFinite() }?.coerceIn(TEMPERATURE_MIN, TEMPERATURE_MAX)

        private fun parseSuggestions(raw: String?): List<String> =
            sanitizeSuggestions(raw?.split('\n').orEmpty())
    }
}
