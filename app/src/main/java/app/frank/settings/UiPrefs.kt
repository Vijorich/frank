package app.frank.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.frank.SettingsDataStore
import app.frank.setOrRemove
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.util.WeakHashMap

@Serializable
data class UiPrefsSnapshot(
    val widgetsEnabled: Boolean = true,
    /** Master switch for every LLM/coach/chat surface: off hides chats, AI
     *  settings, photo estimation and disables background AI work. */
    val aiFeaturesEnabled: Boolean = true,
    val useDynamicColor: Boolean = false,
    val theme: String = ThemeMode.SYSTEM.name,
    val palette: String = ThemePalette.FOREST.name,
    /** Opt-in pure-black dark base; ignored in light mode; layers over wallpaper colors. */
    val amoledDark: Boolean = false,
    val useSystemFont: Boolean = false,
    val keepScreenOn: String = KeepScreenOnMode.WHILE_RUN.name,
    val startDestination: String = StartDestination.HEALTH.name,
    val navLabels: String = NavLabelMode.ALL.name,
    /** Base64-encoded local profile photo bytes; null/blank uses the generated avatar. */
    val avatarJpegBase64: String? = null,
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Fixed hand-precomputed appearance palettes; [FOREST] is the brand default. */
enum class ThemePalette { FOREST, OCEAN, AMBER, BERRY }

enum class KeepScreenOnMode { OFF, WHILE_RUN, ON_CHAT, ALWAYS }

enum class StartDestination { HEALTH, CHATS }

/** Navigation label visibility: labels on every item, or icons only. */
enum class NavLabelMode { ALL, NONE }

/**
 * Backed by a Preferences DataStore ("ui_prefs"). Construction runs a one-time blocking
 * seed read, so hot UI paths (hint gates, list rows) must use [get], which caches one
 * instance per Application — like [SettingsDataStore] caches its handles. The instance
 * joins in-flight writes from other instances, so read-your-writes across instances
 * holds (and is trivial within the shared one).
 * Setters update the StateFlow immediately and persist asynchronously.
 */
class UiPrefs(context: Context, scope: CoroutineScope? = null) {

    // The instance must not retain the Application: it is the key of the [get] cache
    // (a WeakHashMap), and a strong value->key path would pin every Application forever.
    private val dataStore = SettingsDataStore.of(context.applicationContext, FILE_NAME)
    private val editScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val lastWriteFailed: StateFlow<Boolean> = dataStore.lastWriteFailed

    private val initial = dataStore.readBlocking()

    private val _widgetsEnabled = MutableStateFlow(initial[widgetsKey] ?: true)
    val widgetsEnabled: StateFlow<Boolean> = _widgetsEnabled

    private val _aiFeaturesEnabled = MutableStateFlow(initial[aiFeaturesKey] ?: true)
    val aiFeaturesEnabled: StateFlow<Boolean> = _aiFeaturesEnabled

    private val _useDynamicColor = MutableStateFlow(initial[dynamicColorKey] ?: false)
    val useDynamicColor: StateFlow<Boolean> = _useDynamicColor

    private val _theme = MutableStateFlow(parseEnum(initial[themeKey], ThemeMode.SYSTEM))
    val theme: StateFlow<ThemeMode> = _theme

    private val _palette = MutableStateFlow(parsePalette(initial[paletteKey]))
    val palette: StateFlow<ThemePalette> = _palette

    private val _amoledDark = MutableStateFlow(initial[amoledDarkKey] ?: false)
    val amoledDark: StateFlow<Boolean> = _amoledDark

    private val _useSystemFont = MutableStateFlow(initial[useSystemFontKey] ?: false)
    val useSystemFont: StateFlow<Boolean> = _useSystemFont

    private val _keepScreenOn =
        MutableStateFlow(parseEnum(initial[keepScreenOnKey], KeepScreenOnMode.WHILE_RUN))
    val keepScreenOn: StateFlow<KeepScreenOnMode> = _keepScreenOn

    private val _startDestination =
        MutableStateFlow(parseEnum(initial[startDestinationKey], StartDestination.HEALTH))
    val startDestination: StateFlow<StartDestination> = _startDestination

    private val _navLabels = MutableStateFlow(parseEnum(initial[navLabelsKey], NavLabelMode.ALL))
    val navLabels: StateFlow<NavLabelMode> = _navLabels

    private val _avatarJpegBase64 = MutableStateFlow(initial[avatarJpegKey]?.takeIf { it.isNotBlank() })
    val avatarJpegBase64: StateFlow<String?> = _avatarJpegBase64

    // Serialized memory+queue mutations: replaceAll (restore, on IO) must not
    // interleave with setters (main) or memory and disk can disagree until restart.
    private fun <T> set(flow: MutableStateFlow<T>, key: Preferences.Key<T>, value: T) =
        synchronized(this) {
            flow.value = value
            dataStore.editAsync(editScope) { it[key] = value }
        }

    private fun <T : Enum<T>> setEnum(
        flow: MutableStateFlow<T>,
        key: Preferences.Key<String>,
        value: T,
    ) = synchronized(this) {
        flow.value = value
        dataStore.editAsync(editScope) { it[key] = value.name }
    }

    fun setWidgetsEnabled(on: Boolean) = set(_widgetsEnabled, widgetsKey, on)

    fun setAiFeaturesEnabled(on: Boolean) = set(_aiFeaturesEnabled, aiFeaturesKey, on)

    fun setUseDynamicColor(on: Boolean) = set(_useDynamicColor, dynamicColorKey, on)

    fun setTheme(mode: ThemeMode) = setEnum(_theme, themeKey, mode)

    fun setPalette(palette: ThemePalette) = setEnum(_palette, paletteKey, palette)

    fun setAmoledDark(on: Boolean) = set(_amoledDark, amoledDarkKey, on)

    fun setUseSystemFont(on: Boolean) = set(_useSystemFont, useSystemFontKey, on)

    fun setKeepScreenOn(mode: KeepScreenOnMode) = setEnum(_keepScreenOn, keepScreenOnKey, mode)

    fun setStartDestination(dest: StartDestination) =
        setEnum(_startDestination, startDestinationKey, dest)

    fun setNavLabels(mode: NavLabelMode) = setEnum(_navLabels, navLabelsKey, mode)

    fun setAvatarJpegBase64(value: String?) = synchronized(this) {
        val next = value?.takeIf { it.isNotBlank() }
        _avatarJpegBase64.value = next
        dataStore.put(editScope, avatarJpegKey, next)
    }

    fun retryPersist() = dataStore.retryPersist(editScope)

    fun snapshot(): UiPrefsSnapshot = UiPrefsSnapshot(
        widgetsEnabled = _widgetsEnabled.value,
        aiFeaturesEnabled = _aiFeaturesEnabled.value,
        useDynamicColor = _useDynamicColor.value,
        theme = _theme.value.name,
        palette = _palette.value.name,
        amoledDark = _amoledDark.value,
        useSystemFont = _useSystemFont.value,
        keepScreenOn = _keepScreenOn.value.name,
        startDestination = _startDestination.value.name,
        navLabels = _navLabels.value.name,
        avatarJpegBase64 = _avatarJpegBase64.value,
    )

    fun replaceAll(s: UiPrefsSnapshot) = synchronized(this) {
        val theme = runCatching { ThemeMode.valueOf(s.theme) }.getOrDefault(ThemeMode.SYSTEM)
        val palette = parsePalette(s.palette)
        val keepScreenOn =
            runCatching { KeepScreenOnMode.valueOf(s.keepScreenOn) }.getOrDefault(KeepScreenOnMode.WHILE_RUN)
        val startDestination =
            runCatching { StartDestination.valueOf(s.startDestination) }.getOrDefault(
                StartDestination.HEALTH
            )
        val navLabels =
            runCatching { NavLabelMode.valueOf(s.navLabels) }.getOrDefault(NavLabelMode.ALL)
        val avatar = s.avatarJpegBase64?.takeIf { it.isNotBlank() }
        dataStore.editAsync(editScope) {
            it[widgetsKey] = s.widgetsEnabled
            it[aiFeaturesKey] = s.aiFeaturesEnabled
            it[dynamicColorKey] = s.useDynamicColor
            it[themeKey] = theme.name
            it[paletteKey] = palette.name
            it[amoledDarkKey] = s.amoledDark
            it[useSystemFontKey] = s.useSystemFont
            it[keepScreenOnKey] = keepScreenOn.name
            it[startDestinationKey] = startDestination.name
            it[navLabelsKey] = navLabels.name
            it.setOrRemove(avatarJpegKey, avatar)
        }
        _widgetsEnabled.value = s.widgetsEnabled
        _aiFeaturesEnabled.value = s.aiFeaturesEnabled
        _useDynamicColor.value = s.useDynamicColor
        _theme.value = theme
        _palette.value = palette
        _amoledDark.value = s.amoledDark
        _useSystemFont.value = s.useSystemFont
        _keepScreenOn.value = keepScreenOn
        _startDestination.value = startDestination
        _navLabels.value = navLabels
        _avatarJpegBase64.value = avatar
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T =
        raw?.let { value -> runCatching { enumValueOf<T>(value) }.getOrNull() } ?: fallback

    /** Retired Slate palette mapped to its surviving twin Ocean, preserving users'
     *  stored/restored appearance; unknown values still fall back to Forest. */
    private fun parsePalette(raw: String?): ThemePalette = when (raw) {
        "SLATE" -> ThemePalette.OCEAN
        else -> raw?.let { runCatching { ThemePalette.valueOf(it) }.getOrNull() }
            ?: ThemePalette.FOREST
    }

    companion object {
        internal const val FILE_NAME = "ui_prefs"

        // Keyed by Application, mirroring SettingsDataStore's handle cache: production
        // gets exactly one instance (no per-row blocking reads or leaked scopes), and
        // each Robolectric test (a fresh Application) gets a fresh instance.
        private val instances = WeakHashMap<Context, UiPrefs>()

        /** The shared [UiPrefs] for [context]'s Application; see [instances]. */
        fun get(context: Context): UiPrefs {
            val app = context.applicationContext
            return synchronized(instances) { instances.getOrPut(app) { UiPrefs(app) } }
        }

        const val KEY_WIDGETS = "widgets_enabled"
        const val KEY_AI_FEATURES = "ai_features_enabled"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_THEME = "theme"
        const val KEY_PALETTE = "palette"
        const val KEY_AMOLED_DARK = "amoled_dark"
        const val KEY_USE_SYSTEM_FONT = "use_system_font"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        const val KEY_START_DESTINATION = "start_destination"
        const val KEY_NAV_LABELS = "nav_labels"
        const val KEY_AVATAR_JPEG_BASE64 = "avatar_jpeg_base64"

        internal val widgetsKey = booleanPreferencesKey(KEY_WIDGETS)
        internal val aiFeaturesKey = booleanPreferencesKey(KEY_AI_FEATURES)
        internal val dynamicColorKey = booleanPreferencesKey(KEY_DYNAMIC_COLOR)
        internal val themeKey = stringPreferencesKey(KEY_THEME)
        internal val paletteKey = stringPreferencesKey(KEY_PALETTE)
        internal val amoledDarkKey = booleanPreferencesKey(KEY_AMOLED_DARK)
        internal val useSystemFontKey = booleanPreferencesKey(KEY_USE_SYSTEM_FONT)
        internal val keepScreenOnKey = stringPreferencesKey(KEY_KEEP_SCREEN_ON)
        internal val startDestinationKey = stringPreferencesKey(KEY_START_DESTINATION)
        internal val navLabelsKey = stringPreferencesKey(KEY_NAV_LABELS)
        internal val avatarJpegKey = stringPreferencesKey(KEY_AVATAR_JPEG_BASE64)
    }
}
