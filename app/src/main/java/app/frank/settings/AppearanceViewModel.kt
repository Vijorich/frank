package app.frank.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.settings.KeepScreenOnMode
import app.frank.settings.NavLabelMode
import app.frank.settings.StartDestination
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

@Immutable
data class AppearanceUiState(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val palette: ThemePalette = ThemePalette.FOREST,
    val amoledDark: Boolean = false,
    val useSystemFont: Boolean = false,
    val useDynamicColor: Boolean = false,
    val keepScreenOn: KeepScreenOnMode = KeepScreenOnMode.WHILE_RUN,
    val startDestination: StartDestination = StartDestination.HEALTH,
    /** False hides the start-screen choice: the chats tab does not exist, so the
     *  app starts on Health regardless of the stored preference. */
    val aiFeaturesEnabled: Boolean = true,
    val navLabels: NavLabelMode = NavLabelMode.ALL,
    val writeFailed: Boolean = false,
)

private data class AppearanceBase(
    val theme: ThemeMode,
    val palette: ThemePalette,
    val useSystemFont: Boolean,
    val useDynamicColor: Boolean,
    val keepScreenOn: KeepScreenOnMode,
)

private data class AppearanceExtras(
    val amoledDark: Boolean,
    val startDestination: StartDestination,
    val aiFeaturesEnabled: Boolean,
    val navLabels: NavLabelMode,
)

class AppearanceViewModel(
    private val deps: AppearanceScreenDeps,
) : ViewModel() {

    val state: StateFlow<AppearanceUiState> = run {
        val base = combine(
            deps.uiPrefs.theme,
            deps.uiPrefs.palette,
            deps.uiPrefs.useSystemFont,
            deps.uiPrefs.useDynamicColor,
            deps.uiPrefs.keepScreenOn,
        ) { theme, palette, useSystemFont, useDynamicColor, keepScreenOn ->
            AppearanceBase(theme, palette, useSystemFont, useDynamicColor, keepScreenOn)
        }
        val extras = combine(
            deps.uiPrefs.amoledDark,
            deps.uiPrefs.startDestination,
            deps.uiPrefs.navLabels,
            deps.uiPrefs.aiFeaturesEnabled,
        ) { amoledDark, startDestination, navLabels, aiFeaturesEnabled ->
            AppearanceExtras(amoledDark, startDestination, aiFeaturesEnabled, navLabels)
        }
        combine(base, extras, deps.uiPrefs.lastWriteFailed) { b, e, writeFailed ->
            AppearanceUiState(
                theme = b.theme,
                palette = b.palette,
                amoledDark = e.amoledDark,
                useSystemFont = b.useSystemFont,
                useDynamicColor = b.useDynamicColor,
                keepScreenOn = b.keepScreenOn,
                startDestination = e.startDestination,
                aiFeaturesEnabled = e.aiFeaturesEnabled,
                navLabels = e.navLabels,
                writeFailed = writeFailed,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            initialState(),
        )
    }

    /** Seeded synchronously from the UiPrefs mirrors (themselves seeded by the
     * documented blocking DataStore read), not defaulted: the first frame must
     * show the persisted values, or the dynamic-color and system-font switches
     * animate off -> on when the screen opens. */
    private fun initialState() = AppearanceUiState(
        theme = deps.uiPrefs.theme.value,
        palette = deps.uiPrefs.palette.value,
        amoledDark = deps.uiPrefs.amoledDark.value,
        useSystemFont = deps.uiPrefs.useSystemFont.value,
        useDynamicColor = deps.uiPrefs.useDynamicColor.value,
        keepScreenOn = deps.uiPrefs.keepScreenOn.value,
        startDestination = deps.uiPrefs.startDestination.value,
        aiFeaturesEnabled = deps.uiPrefs.aiFeaturesEnabled.value,
        navLabels = deps.uiPrefs.navLabels.value,
        writeFailed = deps.uiPrefs.lastWriteFailed.value,
    )

    fun setTheme(mode: ThemeMode) = deps.uiPrefs.setTheme(mode)

    fun setPalette(palette: ThemePalette) = deps.uiPrefs.setPalette(palette)

    fun setAmoledDark(on: Boolean) = deps.uiPrefs.setAmoledDark(on)

    fun setUseDynamicColor(on: Boolean) = deps.uiPrefs.setUseDynamicColor(on)

    /** Applies the per-app locale through the locale APIs — the activity recreates
     *  itself; the selected value is re-read at composition (see [AppearanceScreen]). */
    fun setLanguage(tag: String) = deps.applyLanguage(tag)

    fun setUseSystemFont(on: Boolean) = deps.uiPrefs.setUseSystemFont(on)

    fun setKeepScreenOn(mode: KeepScreenOnMode) = deps.uiPrefs.setKeepScreenOn(mode)

    fun setStartDestination(dest: StartDestination) = deps.uiPrefs.setStartDestination(dest)

    fun setNavLabels(mode: NavLabelMode) = deps.uiPrefs.setNavLabels(mode)

    fun retryPersist() = deps.uiPrefs.retryPersist()
}
