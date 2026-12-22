package app.frank.context

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.frank.SettingsDataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import timber.log.Timber

@Serializable
data class ContextSettingsSnapshot(
    val profileEnabled: Boolean = true,
    val memoryEnabled: Boolean = true,
    val systemDataEnabled: Boolean = true,
    val weeklyEnabled: Boolean = true,
    val systemDataTemplate: String = ContextTemplates.SYSTEM_DATA,
    val profileTemplate: String = ContextTemplates.PROFILE,
    val memoryTemplate: String = ContextTemplates.MEMORY,
    val weeklyTemplate: String = ContextTemplates.WEEKLY,
)

/**
 * Backed by a Preferences DataStore ("context_settings"). Constructed at app start on
 * the main thread, so the one-time blocking initial read is acceptable; setters update
 * the StateFlow immediately and persist asynchronously.
 */
@SingleIn(AppScope::class)
@Inject
class ContextSettings(context: Context) {

    private val dataStore = SettingsDataStore.of(context.applicationContext, FILE_NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val lastWriteFailed: StateFlow<Boolean> = dataStore.lastWriteFailed

    private val initial = dataStore.readBlocking()

    private val _profileContextEnabled = MutableStateFlow(initial[keyProfileContext] ?: true)
    val profileContextEnabled: StateFlow<Boolean> = _profileContextEnabled

    private val _memoryContextEnabled = MutableStateFlow(initial[keyMemoryContext] ?: true)
    val memoryContextEnabled: StateFlow<Boolean> = _memoryContextEnabled

    private val _systemDataContextEnabled = MutableStateFlow(initial[keySystemDataContext] ?: true)
    val systemDataContextEnabled: StateFlow<Boolean> = _systemDataContextEnabled

    private val _weeklyContextEnabled = MutableStateFlow(initial[keyWeeklyContext] ?: true)
    val weeklyContextEnabled: StateFlow<Boolean> = _weeklyContextEnabled

    private val _systemDataTemplate =
        MutableStateFlow(initial[keyTemplateSystemData] ?: ContextTemplates.SYSTEM_DATA)
    val systemDataTemplate: StateFlow<String> = _systemDataTemplate

    private val _profileTemplate =
        MutableStateFlow(initial[keyTemplateProfile] ?: ContextTemplates.PROFILE)
    val profileTemplate: StateFlow<String> = _profileTemplate

    private val _memoryTemplate =
        MutableStateFlow(initial[keyTemplateMemory] ?: ContextTemplates.MEMORY)
    val memoryTemplate: StateFlow<String> = _memoryTemplate

    private val _weeklyTemplate =
        MutableStateFlow(initial[keyTemplateWeekly] ?: ContextTemplates.WEEKLY)
    val weeklyTemplate: StateFlow<String> = _weeklyTemplate

    // Serialized memory+queue mutations: replaceAll (restore, on IO) must not
    // interleave with setters (main) or memory and disk can disagree until restart.
    fun retryPersist() = dataStore.retryPersist(scope)

    fun setProfileContextEnabled(on: Boolean) = synchronized(this) {
        _profileContextEnabled.value = on
        dataStore.editAsync(scope) { it[keyProfileContext] = on }
    }

    fun setMemoryContextEnabled(on: Boolean) = synchronized(this) {
        _memoryContextEnabled.value = on
        dataStore.editAsync(scope) { it[keyMemoryContext] = on }
    }

    fun setSystemDataContextEnabled(on: Boolean) = synchronized(this) {
        _systemDataContextEnabled.value = on
        dataStore.editAsync(scope) { it[keySystemDataContext] = on }
    }

    fun setWeeklyContextEnabled(on: Boolean) = synchronized(this) {
        _weeklyContextEnabled.value = on
        dataStore.editAsync(scope) { it[keyWeeklyContext] = on }
    }

    fun setSystemDataTemplate(text: String) = setTemplate(ContextBlock.SYSTEM_DATA, text)

    fun setProfileTemplate(text: String) = setTemplate(ContextBlock.PROFILE, text)

    fun setMemoryTemplate(text: String) = setTemplate(ContextBlock.MEMORY, text)

    fun setWeeklyTemplate(text: String) = setTemplate(ContextBlock.WEEKLY, text)

    private fun restoredTemplate(label: String, text: String): String {
        if (text.length > ContextTemplates.MAX_TEMPLATE_LENGTH) {
            Timber.w(
                "ContextSettings: restored %s template is %d chars (> %d); keeping it intact",
                label,
                text.length,
                ContextTemplates.MAX_TEMPLATE_LENGTH,
            )
        }
        return text
    }

    private fun setTemplate(block: ContextBlock, text: String) = synchronized(this) {
        val (key, flow) = when (block) {
            ContextBlock.SYSTEM_DATA -> keyTemplateSystemData to _systemDataTemplate
            ContextBlock.PROFILE -> keyTemplateProfile to _profileTemplate
            ContextBlock.MEMORY -> keyTemplateMemory to _memoryTemplate
            ContextBlock.WEEKLY -> keyTemplateWeekly to _weeklyTemplate
        }
        val capped = text.take(ContextTemplates.MAX_TEMPLATE_LENGTH)
        flow.value = capped
        dataStore.editAsync(scope) { it[key] = capped }
    }

    fun snapshot(): ContextSettingsSnapshot = ContextSettingsSnapshot(
        profileEnabled = _profileContextEnabled.value,
        memoryEnabled = _memoryContextEnabled.value,
        systemDataEnabled = _systemDataContextEnabled.value,
        weeklyEnabled = _weeklyContextEnabled.value,
        systemDataTemplate = _systemDataTemplate.value,
        profileTemplate = _profileTemplate.value,
        memoryTemplate = _memoryTemplate.value,
        weeklyTemplate = _weeklyTemplate.value,
    )

    fun replaceAll(s: ContextSettingsSnapshot) = synchronized(this) {
        val systemData = restoredTemplate("system_data", s.systemDataTemplate)
        val profile = restoredTemplate("profile", s.profileTemplate)
        val memory = restoredTemplate("memory", s.memoryTemplate)
        val weekly = restoredTemplate("weekly", s.weeklyTemplate)
        dataStore.editAsync(scope) {
            it[keyProfileContext] = s.profileEnabled
            it[keyMemoryContext] = s.memoryEnabled
            it[keySystemDataContext] = s.systemDataEnabled
            it[keyWeeklyContext] = s.weeklyEnabled
            it[keyTemplateSystemData] = systemData
            it[keyTemplateProfile] = profile
            it[keyTemplateMemory] = memory
            it[keyTemplateWeekly] = weekly
        }
        _profileContextEnabled.value = s.profileEnabled
        _memoryContextEnabled.value = s.memoryEnabled
        _systemDataContextEnabled.value = s.systemDataEnabled
        _weeklyContextEnabled.value = s.weeklyEnabled
        _systemDataTemplate.value = systemData
        _profileTemplate.value = profile
        _memoryTemplate.value = memory
        _weeklyTemplate.value = weekly
    }

    companion object {
        private const val FILE_NAME = "context_settings"
        private const val KEY_PROFILE_CONTEXT = "profile_context_enabled"
        private const val KEY_MEMORY_CONTEXT = "memory_context_enabled"
        private const val KEY_SYSTEM_DATA_CONTEXT = "system_data_context_enabled"
        private const val KEY_WEEKLY_CONTEXT = "weekly_context_enabled"
        private const val KEY_TEMPLATE_SYSTEM_DATA = "template_system_data"
        private const val KEY_TEMPLATE_PROFILE = "template_profile"
        private const val KEY_TEMPLATE_MEMORY = "template_memory"
        private const val KEY_TEMPLATE_WEEKLY = "template_weekly"

        private val keyProfileContext = booleanPreferencesKey(KEY_PROFILE_CONTEXT)
        private val keyMemoryContext = booleanPreferencesKey(KEY_MEMORY_CONTEXT)
        private val keySystemDataContext = booleanPreferencesKey(KEY_SYSTEM_DATA_CONTEXT)
        private val keyWeeklyContext = booleanPreferencesKey(KEY_WEEKLY_CONTEXT)
        private val keyTemplateSystemData = stringPreferencesKey(KEY_TEMPLATE_SYSTEM_DATA)
        private val keyTemplateProfile = stringPreferencesKey(KEY_TEMPLATE_PROFILE)
        private val keyTemplateMemory = stringPreferencesKey(KEY_TEMPLATE_MEMORY)
        private val keyTemplateWeekly = stringPreferencesKey(KEY_TEMPLATE_WEEKLY)
    }
}
