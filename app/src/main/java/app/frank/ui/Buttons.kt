package app.frank.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp


internal fun destructiveFilledColors(scheme: ColorScheme): ButtonColors = ButtonColors(
    containerColor = scheme.error,
    contentColor = scheme.onError,
    // M3's disabled container is onSurface at 12% and disabled content onSurface at
    // 38% — matching the tonal/text variants below so all three disabled states read
    // the same shade.
    disabledContainerColor = scheme.onSurface.copy(alpha = 0.12f),
    disabledContentColor = scheme.onSurface.copy(alpha = DisabledContentAlpha),
)

internal fun destructiveTonalColors(scheme: ColorScheme): ButtonColors = ButtonColors(
    containerColor = scheme.errorContainer,
    contentColor = scheme.onErrorContainer,
    disabledContainerColor = scheme.onSurface.copy(alpha = 0.12f),
    disabledContentColor = scheme.onSurface.copy(alpha = DisabledContentAlpha),
)

internal fun destructiveTextColors(scheme: ColorScheme): ButtonColors = ButtonColors(
    containerColor = Color.Transparent,
    contentColor = scheme.error,
    disabledContainerColor = Color.Transparent,
    disabledContentColor = scheme.onSurface.copy(alpha = DisabledContentAlpha),
)

enum class AppButtonSize(val containerHeight: Dp) {
    S(ButtonDefaults.MinHeight),
    M(ButtonDefaults.MediumContainerHeight),
}

/** High-emphasis action for the final or unblocking step in an immediate action group:
 *  Save, Connect, Continue, or the only action that makes the current task possible.
 *  Use [AppButtonSize.M] for a screen-level CTA and [AppButtonSize.S] inline.
 *
 *  No `colors` parameter on purpose: the closed set (default / `destructive`) is the app's
 *  one-accent-per-screen guarantee; a free-form colors override would let any screen mint
 *  an off-system button that competes with its primary CTA.
 *
 *  [loading] crossfades the leading icon to an in-button spinner of the same size: the
 *  button keeps its height and label while the operation runs, so no reserved progress
 *  slot has to sit below it (the old 48dp empty band under an idle button).
 *
 *  [shapes] is the M3 [ButtonShapes] escape hatch for connected button pairs (joined
 *  corners at the seam): null keeps the size-derived default shapes, so existing
 *  callers are untouched. */
@Composable
fun AppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: AppButtonSize = AppButtonSize.S,
    destructive: Boolean = false,
    leadingIcon: ImageVector? = null,
    loading: Boolean = false,
    shapes: ButtonShapes? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        shapes = shapes ?: ButtonDefaults.shapesFor(size.containerHeight),
        modifier = modifier.heightIn(min = size.containerHeight),
        enabled = enabled,
        colors = if (destructive) {
            destructiveFilledColors(MaterialTheme.colorScheme)
        } else {
            ButtonDefaults.buttonColors()
        },
        contentPadding = ButtonDefaults.contentPaddingFor(
            size.containerHeight,
            hasStartIcon = leadingIcon != null,
        ),
    ) {
        ButtonLeadingContent(
            loading = loading,
            leadingIcon = leadingIcon,
            height = size.containerHeight,
        )
        content()
    }
}

/** Canonical icon-to-label gap for filled/tonal buttons: the M3 Button row itself
 *  does not space its content, so a raw `Icon` followed by `Text` glues them
 *  together. Passing [AppButton]'s / [AppFilledTonalButton]'s `leadingIcon`
 *  routes through here; do not hand-place an icon in button content.
 *  Glyph size and gap come from the same size tier the container padding uses
 *  (`ButtonDefaults.iconSizeFor` / `iconSpacingFor`), so a new button size cannot
 *  leave the icon on the old metrics. */
@Composable
private fun ButtonLeadingIcon(icon: ImageVector?, height: Dp) {
    if (icon == null) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.iconSizeFor(height)),
        )
        Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
    }
}

@Composable
private fun ButtonLeadingContent(
    loading: Boolean,
    leadingIcon: ImageVector?,
    height: Dp,
) {
    // No icon, no slot: an iconless button (AppTextButton) must not grow a
    // spinner-and-gap prefix while loading, or its label would shift (DESIGN.md
    // §3.5 "Button loading swap": no height or label change). The swap rides
    // the shared effects crossfade so reduced motion snaps it in place.
    if (leadingIcon == null) return
    val iconSize = ButtonDefaults.iconSizeFor(height)
    val iconSpacing = ButtonDefaults.iconSpacingFor(height)
    EffectsCrossfade(
        targetState = loading,
        label = "buttonLeadingContent",
    ) { targetLoading ->
        if (targetLoading) {
            AppLoadingIndicator(
                modifier = Modifier.size(iconSize),
                color = LocalContentColor.current,
            )
            Spacer(Modifier.width(iconSpacing))
        } else {
            ButtonLeadingIcon(icon = leadingIcon, height = height)
        }
    }
}

/** Medium-emphasis supporting action: local creation, a visible alternative, or a
 *  workflow step beside a stronger primary. It keeps a resting container, unlike
 *  [AppTextButton], and uses the secondary color role rather than the primary CTA role.
 *
 *  [shapes] is the M3 [ButtonShapes] escape hatch for connected button pairs (joined
 *  corners at the seam): null keeps the size-derived default shapes, so existing
 *  callers are untouched. */
@Composable
fun AppFilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: AppButtonSize = AppButtonSize.S,
    destructive: Boolean = false,
    leadingIcon: ImageVector? = null,
    shapes: ButtonShapes? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        shapes = shapes ?: ButtonDefaults.shapesFor(size.containerHeight),
        modifier = modifier.heightIn(min = size.containerHeight),
        enabled = enabled,
        colors = if (destructive) {
            destructiveTonalColors(MaterialTheme.colorScheme)
        } else {
            ButtonDefaults.filledTonalButtonColors()
        },
        contentPadding = ButtonDefaults.contentPaddingFor(
            size.containerHeight,
            hasStartIcon = leadingIcon != null,
        ),
        interactionSource = interactionSource,
    ) {
        ButtonLeadingIcon(
            icon = leadingIcon,
            height = size.containerHeight,
        )
        content()
    }
}

/** Joined-corner shapes for one connected pair of app buttons, so the pair reads as a
 *  single group (DESIGN.md §2.4: connected button groups for related peer options).
 *  From M3 (m3-expressive buttons reference): a round connected group keeps the outer
 *  shape fully round (CornerFull) with 8dp inner corners at rest (CornerSmall) and 4dp
 *  inner corners pressed (CornerExtraSmall); the pressed outer corners match a
 *  standalone S button (CornerSmall, 8dp). The pair joins at the library's connected
 *  spacing — `Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)` — with
 *  this helper on both buttons, the leading flag per side. Pin the row to
 *  `height(IntrinsicSize.Min)` and `fillMaxHeight` the buttons, so a label that wraps
 *  at compact width grows the pair, not one pill. */
fun connectedPairShapes(leading: Boolean): ButtonShapes {
    val innerRest = CornerSize(8.dp)
    val innerPressed = CornerSize(4.dp)
    val outerPressed = CornerSize(8.dp)
    return ButtonShapes(
        shape = if (leading) {
            RoundedCornerShape(
                topStart = CornerSize(50),
                topEnd = innerRest,
                bottomEnd = innerRest,
                bottomStart = CornerSize(50),
            )
        } else {
            RoundedCornerShape(
                topStart = innerRest,
                topEnd = CornerSize(50),
                bottomEnd = CornerSize(50),
                bottomStart = innerRest,
            )
        },
        pressedShape = if (leading) {
            RoundedCornerShape(
                topStart = outerPressed,
                topEnd = innerPressed,
                bottomEnd = innerPressed,
                bottomStart = outerPressed,
            )
        } else {
            RoundedCornerShape(
                topStart = innerPressed,
                topEnd = outerPressed,
                bottomEnd = outerPressed,
                bottomStart = innerPressed,
            )
        },
    )
}

/** Low-emphasis contextual action: optional disclosure, basic-dialog action, or a
 *  rare secondary path. M3 intentionally gives it no resting container, so it must not
 *  be the only action that unblocks a task or discovers a core feature. */
@Composable
fun AppTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: AppButtonSize = AppButtonSize.S,
    destructive: Boolean = false,
    loading: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapesFor(size.containerHeight),
        modifier = modifier.heightIn(min = size.containerHeight),
        enabled = enabled,
        colors = if (destructive) {
            destructiveTextColors(MaterialTheme.colorScheme)
        } else {
            ButtonDefaults.textButtonColors()
        },
        contentPadding = ButtonDefaults.contentPaddingFor(size.containerHeight),
    ) {
        ButtonLeadingContent(
            loading = loading,
            leadingIcon = null,
            height = size.containerHeight,
        )
        content()
    }
}

/** Plain tooltip host for an icon-only control. A tooltip names an unlabelled
 *  icon on hover and long-press (DESIGN.md §5.4); it never replaces the
 *  accessible name, because Material's tooltip text is not announced by
 *  screen readers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TooltipWrapper(
    tooltip: String?,
    content: @Composable () -> Unit,
) {
    if (tooltip == null) {
        content()
        return
    }
    TooltipBox(
        // Icon buttons live in top bars and full-screen dialog headers, one step
        // below the status bar. Anchoring the tooltip above would place it in the
        // system-bar band, where the status icons draw over it; below keeps it
        // over app content.
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            TooltipAnchorPosition.Below,
        ),
        tooltip = { PlainTooltip { Text(tooltip) } },
        state = rememberTooltipState(),
        content = content,
    )
}

@Composable
fun AppIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** Hover/long-press label for an icon whose meaning is not obvious. The
     *  icon's own `contentDescription` stays the accessible name. */
    tooltip: String? = null,
    content: @Composable () -> Unit,
) {
    TooltipWrapper(tooltip) {
        IconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(),
            modifier = modifier,
            enabled = enabled,
            colors = IconButtonDefaults.iconButtonColors(),
            content = content,
        )
    }
}

@Composable
fun AppFilledIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** See [AppIconButton]. */
    tooltip: String? = null,
    content: @Composable () -> Unit,
) {
    TooltipWrapper(tooltip) {
        FilledIconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(),
            modifier = modifier,
            enabled = enabled,
            colors = IconButtonDefaults.filledIconButtonColors(),
            content = content,
        )
    }
}
