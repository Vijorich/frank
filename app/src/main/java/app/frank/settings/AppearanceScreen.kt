package app.frank.settings

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.ui.AppLanguage
import app.frank.ui.Dimens
import app.frank.ui.LocalDarkTheme
import app.frank.ui.PaletteOptions
import app.frank.ui.RoutedScreen
import app.frank.ui.screenGutter
import app.frank.ui.ExpressiveDropdownItem
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.ExpressiveToggleItem
import app.frank.settings.KeepScreenOnMode
import app.frank.settings.NavLabelMode
import app.frank.ui.MenuOption
import app.frank.settings.StartDestination
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import app.frank.settings.UiPrefs
import app.frank.ui.SettingsContentColumn
import app.frank.ui.WriteFailureBanner
import app.frank.ui.SectionHeader
import app.frank.ui.VerticalDisclosure
import app.frank.ui.resolveTheme
import app.frank.ui.stackedListItemPosition
import kotlinx.collections.immutable.toImmutableList

data class AppearanceScreenDeps(
    val uiPrefs: UiPrefs,
    /** Per-app language seams over the Android locale APIs — function fields so
     *  tests inject fakes instead of the AppCompatDelegate round trip. */
    val currentLanguage: () -> String = { AppLanguage.current() },
    val applyLanguage: (String) -> Unit = { AppLanguage.apply(it) },
) {
    companion object {
        fun fromGraph(): AppearanceScreenDeps = AppearanceScreenDeps(App.graph.uiPrefs)
    }
}

@Composable
fun AppearanceScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    deps: AppearanceScreenDeps = AppearanceScreenDeps.fromGraph(),
    vm: AppearanceViewModel = viewModel { AppearanceViewModel(deps) },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // Read per composition, keyed on the configuration: applying a locale (here or in
    // system settings) recreates the activity, and the ViewModel survives recreation —
    // a state-held selection would go stale.
    val language = remember(LocalConfiguration.current) { deps.currentLanguage() }

    RoutedScreen(
        title = stringResource(R.string.setting_appearance_behavior),
        modifier = modifier,
        onBack = onBack,
    ) { padding ->
        AppearanceContent(
            state = state,
            language = language,
            onSetTheme = vm::setTheme,
            onSetPalette = vm::setPalette,
            onSetAmoledDark = vm::setAmoledDark,
            onSetUseDynamicColor = vm::setUseDynamicColor,
            onSetLanguage = vm::setLanguage,
            onSetUseSystemFont = vm::setUseSystemFont,
            onSetKeepScreenOn = vm::setKeepScreenOn,
            onSetStartDestination = vm::setStartDestination,
            onSetNavLabels = vm::setNavLabels,
            onRetryPersist = vm::retryPersist,
            padding = padding,
        )
    }
}

@Composable
internal fun AppearanceContent(
    state: AppearanceUiState,
    language: String,
    onSetTheme: (ThemeMode) -> Unit,
    onSetUseDynamicColor: (Boolean) -> Unit,
    onSetLanguage: (String) -> Unit,
    onSetUseSystemFont: (Boolean) -> Unit,
    onSetKeepScreenOn: (KeepScreenOnMode) -> Unit,
    onSetAmoledDark: (Boolean) -> Unit,
    onSetPalette: (ThemePalette) -> Unit = {},
    padding: PaddingValues = PaddingValues(0.dp),
    onSetStartDestination: (StartDestination) -> Unit = {},
    onSetNavLabels: (NavLabelMode) -> Unit = {},
    onRetryPersist: () -> Unit = {},
) {
    SettingsContentColumn(padding) {
        // Same disclosure as every other WriteFailureBanner call site (§3.5
        // "Disclosures"): pass the live flag — an outer `if` would remove the
        // banner from composition before its exit could animate.
        WriteFailureBanner(
            failed = state.writeFailed,
            onRetry = onRetryPersist,
            modifier = Modifier.padding(
                start = screenGutter(),
                end = screenGutter(),
                top = Dimens.space16,
            ),
        )
        // One merged stack for the whole appearance control group. The dynamic-color
        // toggle only exists on S+, and the AMOLED row only appears in resolved dark
        // mode, so positions are computed against the live row count.
        val showDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val dynamicColorActive = showDynamicColor && state.useDynamicColor
        val dark = resolveTheme(state.theme, isSystemInDarkTheme())
        val languageIndex = 1
        val systemFontIndex = 2
        val keepScreenOnIndex = 3
        val wallpaperIndex = 4
        val baseThemeRows = if (showDynamicColor) wallpaperIndex + 1 else keepScreenOnIndex + 1
        val themeSegmentCount = baseThemeRows + if (dark) 1 else 0
        SectionHeader(
            stringResource(R.string.settings_group_theme),
        )
        ExpressiveStackedGroup(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter()),
            // AMOLED is dark-mode only; as a conditional row it rides the trailing
            // slot so its seam collapses inside the disclosure (DESIGN.md §3.5
            // "Settings stacked rows").
            trailing = {
                VerticalDisclosure(
                    visible = dark,
                    leadingGap = Dimens.stackedListGap,
                ) {
                    ExpressiveStackedGroup(Modifier.fillMaxWidth()) {
                        ExpressiveToggleItem(
                            title = stringResource(R.string.setting_amoled_dark),
                            subtitle = stringResource(R.string.setting_amoled_dark_desc),
                            checked = state.amoledDark,
                            onCheckedChange = onSetAmoledDark,
                            modifier = Modifier.testTag("amoled-dark-row"),
                            position = stackedListItemPosition(baseThemeRows, baseThemeRows + 1),
                        )
                    }
                }
            },
        ) {
            ExpressiveDropdownItem(
                title = stringResource(R.string.setting_theme),
                subtitle = themeLabel(state.theme),
                options = ThemeMode.entries.map { MenuOption(it, themeLabel(it)) }
                    .toImmutableList(),
                selectedKey = state.theme,
                onSelectRequest = onSetTheme,
                modifier = Modifier.testTag("theme-row"),
                tagPrefix = "theme-radio",
                position = stackedListItemPosition(0, themeSegmentCount),
            )

            ExpressiveDropdownItem(
                title = stringResource(R.string.setting_language),
                subtitle = languageLabel(language),
                options = listOf(
                    MenuOption(AppLanguage.SYSTEM, stringResource(R.string.language_system)),
                    MenuOption("en", stringResource(R.string.language_english)),
                    MenuOption("ru", stringResource(R.string.language_russian)),
                ).toImmutableList(),
                selectedKey = language,
                onSelectRequest = onSetLanguage,
                modifier = Modifier.testTag("language-row"),
                tagPrefix = "language-radio",
                position = stackedListItemPosition(languageIndex, themeSegmentCount),
            )

            ExpressiveToggleItem(
                title = stringResource(R.string.setting_use_system_font),
                checked = state.useSystemFont,
                onCheckedChange = onSetUseSystemFont,
                modifier = Modifier.testTag("system-font-row"),
                position = stackedListItemPosition(systemFontIndex, themeSegmentCount),
            )

            ExpressiveDropdownItem(
                title = stringResource(R.string.setting_keep_screen_on),
                subtitle = keepScreenOnLabel(state.keepScreenOn),
                options = KeepScreenOnMode.entries.map { MenuOption(it, keepScreenOnLabel(it)) }
                    .toImmutableList(),
                selectedKey = state.keepScreenOn,
                onSelectRequest = onSetKeepScreenOn,
                modifier = Modifier.testTag("keep-screen-on-row"),
                tagPrefix = "keep-screen-on-radio",
                position = stackedListItemPosition(keepScreenOnIndex, themeSegmentCount),
            )

            // Wallpaper colors sits below the core theme/text controls; AMOLED
            // (trailing, dark-only) and the fixed palettes follow it.
            if (showDynamicColor) {
                ExpressiveToggleItem(
                    title = stringResource(R.string.setting_dynamic_color),
                    checked = state.useDynamicColor,
                    onCheckedChange = onSetUseDynamicColor,
                    modifier = Modifier.testTag("dynamic-color-row"),
                    position = stackedListItemPosition(wallpaperIndex, themeSegmentCount),
                )
            }
        }

        // The fixed palette only applies when wallpaper colors are off; hide the
        // whole palette section while wallpaper colors are active, with the shared
        // vertical disclosure. Column keeps the header and rows stacked rather than
        // overlapped inside AnimatedVisibility.
        VerticalDisclosure(visible = !dynamicColorActive) {
            Column {
                SectionHeader(
                    stringResource(R.string.settings_palette_title),
                )
                PaletteOptions(
                    selected = state.palette,
                    dark = LocalDarkTheme.current,
                    enabled = true,
                    onSelect = onSetPalette,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = screenGutter()),
                    amoled = state.amoledDark,
                )
            }
        }

        SectionHeader(
            stringResource(R.string.settings_group_navigation),
        )
        // The start-screen choice exists only while AI features are on: with AI
        // off there is no Chats tab, and the app always starts on Health.
        val showStartDestination = state.aiFeaturesEnabled
        val navRowCount = if (showStartDestination) 2 else 1
        ExpressiveStackedGroup(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter()),
        ) {
            if (showStartDestination) {
                ExpressiveDropdownItem(
                    title = stringResource(R.string.setting_start_destination),
                    subtitle = startDestinationLabel(state.startDestination),
                    options = StartDestination.entries.map { MenuOption(it, startDestinationLabel(it)) }
                        .toImmutableList(),
                    selectedKey = state.startDestination,
                    onSelectRequest = onSetStartDestination,
                    modifier = Modifier.testTag("start-destination-row"),
                    tagPrefix = "start-destination-radio",
                    position = stackedListItemPosition(0, navRowCount),
                )
            }

            ExpressiveDropdownItem(
                title = stringResource(R.string.setting_show_nav_labels),
                subtitle = navLabelModeLabel(state.navLabels),
                options = NavLabelMode.entries.map { MenuOption(it, navLabelModeLabel(it)) }
                    .toImmutableList(),
                selectedKey = state.navLabels,
                onSelectRequest = onSetNavLabels,
                modifier = Modifier.testTag("show-nav-labels-row"),
                tagPrefix = "show-nav-labels-radio",
                position = stackedListItemPosition(if (showStartDestination) 1 else 0, navRowCount),
            )
        }

        Spacer(Modifier.height(Dimens.space24))
    }
}

@Composable
private fun startDestinationLabel(dest: StartDestination): String = when (dest) {
    StartDestination.HEALTH -> stringResource(R.string.health_title)
    StartDestination.CHATS -> stringResource(R.string.chats_title)
}

@Composable
private fun navLabelModeLabel(mode: NavLabelMode): String = when (mode) {
    NavLabelMode.ALL -> stringResource(R.string.nav_labels_all)
    NavLabelMode.NONE -> stringResource(R.string.nav_labels_none)
}

@Composable
internal fun themeLabel(mode: ThemeMode): String = when (mode) {
    ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
    ThemeMode.LIGHT -> stringResource(R.string.theme_light)
    ThemeMode.DARK -> stringResource(R.string.theme_dark)
}

@Composable
private fun languageLabel(tag: String): String = when (tag) {
    AppLanguage.SYSTEM -> stringResource(R.string.language_system)
    "en" -> stringResource(R.string.language_english)
    "ru" -> stringResource(R.string.language_russian)
    else -> tag
}

@Composable
private fun keepScreenOnLabel(mode: KeepScreenOnMode): String = when (mode) {
    KeepScreenOnMode.OFF -> stringResource(R.string.keep_screen_off)
    KeepScreenOnMode.WHILE_RUN -> stringResource(R.string.keep_screen_run)
    KeepScreenOnMode.ON_CHAT -> stringResource(R.string.keep_screen_chat)
    KeepScreenOnMode.ALWAYS -> stringResource(R.string.keep_screen_always)
}
