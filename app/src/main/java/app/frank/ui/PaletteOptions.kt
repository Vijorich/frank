package app.frank.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.frank.R
import app.frank.settings.ThemePalette

/**
 * Shared fixed-palette selector used by Settings → Appearance and onboarding's
 * Appearance step. Rows reuse the sanctioned [ExpressiveListItem] radio-row
 * contract so selection is announced and drawn by the component (radio control
 * plus selected container), never by color alone and never by a custom glyph.
 *
 * Each row's leading slot holds a small swatch rendered through a nested
 * [MaterialTheme] using the palette's own scheme for the host's resolved [dark]
 * state. It never calls [FrankTheme] or [SystemBarIconAppearance], so previews
 * cannot restyle the host or tint a window.
 */
@Composable
fun PaletteOptions(
    selected: ThemePalette,
    dark: Boolean,
    enabled: Boolean,
    onSelect: (ThemePalette) -> Unit,
    modifier: Modifier = Modifier,
    /** Preview the opt-in AMOLED pure-black dark base for each palette. */
    amoled: Boolean = false,
) {
    val palettes = ThemePalette.entries
    ExpressiveStackedGroup(
        modifier = modifier,
        selectableGroup = true,
    ) {
        palettes.forEachIndexed { index, palette ->
            ExpressiveListItem(
                headline = paletteLabel(palette),
                leading = { PaletteSwatch(palette = palette, dark = dark, amoled = amoled) },
                selectionRole = Role.RadioButton,
                selected = selected == palette,
                enabled = enabled,
                onClick = { onSelect(palette) },
                position = stackedListItemPosition(index, palettes.size),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("paletteOption-${palette.name.lowercase()}"),
            )
        }
    }
}

@Composable
private fun PaletteSwatch(
    palette: ThemePalette,
    dark: Boolean,
    modifier: Modifier = Modifier,
    amoled: Boolean = false,
) {
    MaterialTheme(colorScheme = paletteColorScheme(palette, dark, amoled)) {
        val scheme = MaterialTheme.colorScheme
        Box(
            modifier = modifier
                .size(Dimens.avatarRow)
                .clip(MaterialTheme.shapes.small)
                .background(scheme.surface)
                .testTag("paletteSwatch-${palette.name.lowercase()}"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(Dimens.space4),
                verticalArrangement = Arrangement.spacedBy(Dimens.space2),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(scheme.primary),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space2),
                ) {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(scheme.secondary),
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(scheme.tertiary),
                    )
                }
            }
        }
    }
}

@Composable
internal fun paletteLabel(palette: ThemePalette): String = when (palette) {
    ThemePalette.FOREST -> stringResource(R.string.settings_palette_forest)
    ThemePalette.OCEAN -> stringResource(R.string.settings_palette_ocean)
    ThemePalette.AMBER -> stringResource(R.string.settings_palette_amber)
    ThemePalette.BERRY -> stringResource(R.string.settings_palette_berry)
}
