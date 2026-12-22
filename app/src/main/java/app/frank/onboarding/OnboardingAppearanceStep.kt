package app.frank.onboarding

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.R
import app.frank.settings.ThemeMode
import app.frank.settings.UiPrefs
import app.frank.settings.themeLabel
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveDropdownItem
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.ExpressiveToggleItem
import app.frank.ui.LocalDarkTheme
import app.frank.ui.MenuOption
import app.frank.ui.PaletteOptions
import app.frank.ui.SectionHeader
import app.frank.ui.VerticalDisclosure
import app.frank.ui.heading
import app.frank.ui.resolveTheme
import app.frank.ui.stackedListItemPosition
import kotlinx.collections.immutable.toImmutableList

/**
 * Onboarding's Appearance page: the same live UiPrefs writes as Settings →
 * Appearance (theme, palette, dynamic color, system font), so the wizard itself
 * previews the selected palette through the root FrankTheme. Back/Next do not
 * roll explicit visual changes back; the stored choice is what the user sees.
 */
@Composable
internal fun AppearanceStep(
    uiPrefs: UiPrefs,
) {
    val theme by uiPrefs.theme.collectAsStateWithLifecycle()
    val palette by uiPrefs.palette.collectAsStateWithLifecycle()
    val amoledDark by uiPrefs.amoledDark.collectAsStateWithLifecycle()
    val useDynamicColor by uiPrefs.useDynamicColor.collectAsStateWithLifecycle()
    val useSystemFont by uiPrefs.useSystemFont.collectAsStateWithLifecycle()
    val showDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val dynamicColorActive = showDynamicColor && useDynamicColor
    val dark = resolveTheme(theme, isSystemInDarkTheme())
    val systemFontIndex = 1
    val wallpaperIndex = 2
    val baseGroupCount = if (showDynamicColor) wallpaperIndex + 1 else systemFontIndex + 1
    val groupCount = baseGroupCount + if (dark) 1 else 0

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16)
    ) {
        Text(
            stringResource(R.string.onb_appearance_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.heading(),
        )
        Spacer(Modifier.height(Dimens.space8))
        Text(
            stringResource(R.string.onb_appearance_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Dimens.space16))
        ExpressiveStackedGroup(
            Modifier.fillMaxWidth(),
            trailing = {
                VerticalDisclosure(
                    visible = dark,
                    leadingGap = Dimens.stackedListGap,
                ) {
                    ExpressiveStackedGroup(Modifier.fillMaxWidth()) {
                        ExpressiveToggleItem(
                            title = stringResource(R.string.setting_amoled_dark),
                            subtitle = stringResource(R.string.setting_amoled_dark_desc),
                            checked = amoledDark,
                            onCheckedChange = { on -> uiPrefs.setAmoledDark(on) },
                            modifier = Modifier.testTag("onb-amoled-dark-row"),
                            position = stackedListItemPosition(baseGroupCount, baseGroupCount + 1),
                        )
                    }
                }
            },
        ) {
            ExpressiveDropdownItem(
                title = stringResource(R.string.setting_theme),
                subtitle = themeLabel(theme),
                options = ThemeMode.entries.map { MenuOption(it, themeLabel(it)) }
                    .toImmutableList(),
                selectedKey = theme,
                onSelectRequest = { mode -> uiPrefs.setTheme(mode) },
                modifier = Modifier.testTag("onb-theme-row"),
                tagPrefix = "onb-theme-radio",
                position = stackedListItemPosition(0, groupCount),
            )
            ExpressiveToggleItem(
                title = stringResource(R.string.setting_use_system_font),
                checked = useSystemFont,
                onCheckedChange = { on -> uiPrefs.setUseSystemFont(on) },
                modifier = Modifier.testTag("onb-system-font-row"),
                position = stackedListItemPosition(systemFontIndex, groupCount),
            )
            if (showDynamicColor) {
                ExpressiveToggleItem(
                    title = stringResource(R.string.setting_dynamic_color),
                    checked = useDynamicColor,
                    onCheckedChange = { on -> uiPrefs.setUseDynamicColor(on) },
                    modifier = Modifier.testTag("onb-dynamic-color-row"),
                    position = stackedListItemPosition(wallpaperIndex, groupCount),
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
                    title = stringResource(R.string.settings_palette_title),
                    horizontalPadding = 0.dp,
                    topSpacing = Dimens.space16,
                    contentGap = Dimens.space8,
                )
                PaletteOptions(
                    selected = palette,
                    dark = LocalDarkTheme.current,
                    enabled = true,
                    onSelect = { selected -> uiPrefs.setPalette(selected) },
                    modifier = Modifier.fillMaxWidth(),
                    amoled = amoledDark,
                )
            }
        }
    }
}
