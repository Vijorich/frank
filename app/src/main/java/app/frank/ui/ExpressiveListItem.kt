package app.frank.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup as selectableGroupSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemElevation
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import app.frank.R
import kotlinx.collections.immutable.ImmutableList

/**
 * The app's single list-item component. Every row in every screen is an
 * [ExpressiveListItem] variant so the whole app shares one M3 Expressive
 * segmented-list language: row grounds default to `surfaceContainerLow` (or the
 * enclosing stack/custom tone), 20dp leading glyphs, M3's segmented corner set,
 * `bodyLargeEmphasized` headlines and the platform ripple.
 *
 * [ExpressiveListItem] is a thin Frank-facing layer over Material 3's
 * [SegmentedListItem]. It keeps the app's press-position menu, compact default
 * text and primary/secondary color discipline. Large text reflows instead of
 * truncating essential labels. The official component owns the slot layout,
 * shape morphing, the dragged (reorder) state and the slot/state color
 * resolution. The wrapper owns the enabled/disabled container ground (resolved
 * from [backgroundColor], the enclosing stack, or the app-wide default) and
 * accepts an optional M3 [ListItemColors] palette whose content, slot and
 * selected/dragged colors apply on top of M3's defaults while the row ground
 * still wins.
 *
 * Selection is one language everywhere: a display-only M3 [RadioButton] or
 * [Checkbox] opens the leading slot and the row owns the click, while
 * `ListItemDefaults.segmentedColors`' selected container carries the state. Rows
 * never draw a second selection glyph of their own.
 *
 * Variants:
 * - [ExpressiveListItem] — core: leading/overline/trailing slots, click,
 *   long-press/menu, single-select or multi-select semantics.
 * - The icon overload — convenience for the common icon/headline/chevron row.
 * - [ExpressiveToggleItem] — a settings row with a trailing switch.
 * - [ExpressiveDropdownItem] — a settings row opening a selection menu.
 * - [ExpressiveStackedList] — renders [ExpressiveListItemModel] groups.
 *
 * Stacked-group rule: related rows render as ONE merged stack with
 * `ListItemDefaults.SegmentedGap` seams and M3's 16/4dp segmented corners. A
 * standalone row keeps [StackedListItemPosition.SINGLE].
 */
enum class StackedListItemPosition(val segmentIndex: Int, val segmentCount: Int) {
    SINGLE(segmentIndex = 0, segmentCount = 1),
    TOP(segmentIndex = 0, segmentCount = 3),
    MIDDLE(segmentIndex = 1, segmentCount = 3),
    BOTTOM(segmentIndex = 2, segmentCount = 3)
}

/**
 * The M3 Expressive shapes for one stack segment, straight from
 * [ListItemDefaults.segmentedShapes]: `CornerExtraSmall` for the base shape with
 * `CornerLarge` on the stack's outer corners, plus the pressed/focused/selected
 * `CornerLarge` and hovered `CornerMedium` state set.
 *
 * The four positions are encoded as a canonical 1- or 3-segment list
 * (`SINGLE` = index 0 of 1; `TOP`/`MIDDLE`/`BOTTOM` = index 0/1/2 of 3), not
 * the list's real length. [ListItemDefaults.segmentedShapes] only distinguishes
 * single, first, last and middle rows, so that canonical encoding yields the
 * same [ListItemShapes] as any real `(index, count)` pair. Keeping the enum as
 * the row contract decouples call sites from dynamic group sizes and confines
 * any future M3 shape-contract change to this mapper; `ExpressiveListItemTest`
 * pins the equivalence.
 */
@Composable
fun stackedListItemShapes(position: StackedListItemPosition): ListItemShapes =
    ListItemDefaults.segmentedShapes(
        index = position.segmentIndex,
        count = position.segmentCount,
    )

/** One segment's plain [Shape], for the card containers that sit in the same stack
 *  ([ExpressiveGroupHeader], [ExpressiveFormRow]) but are not M3 list items. */
@Composable
fun stackedSegmentShape(position: StackedListItemPosition): Shape =
    stackedListItemShapes(position).shape

fun stackedListItemPosition(index: Int, count: Int): StackedListItemPosition {
    return when {
        count == 1 -> StackedListItemPosition.SINGLE
        index == 0 -> StackedListItemPosition.TOP
        index == count - 1 -> StackedListItemPosition.BOTTOM
        else -> StackedListItemPosition.MIDDLE
    }
}

/** Row positions when the group starts with an in-card [ExpressiveGroupHeader]:
 *  the first row sits under the header seam instead of owning the outer top corners. */
fun titledStackedListItemPosition(index: Int, count: Int): StackedListItemPosition {
    return when {
        count <= 1 -> StackedListItemPosition.BOTTOM
        index == count - 1 -> StackedListItemPosition.BOTTOM
        else -> StackedListItemPosition.MIDDLE
    }
}

/** Indication shape for a bare full-width row — a `toggleable`/`clickable` row
 *  with no rounded container of its own. Clipping to it before the interaction
 *  modifier bounds the ripple and hover to the same `hoveredShape` a
 *  [SegmentedListItem] takes (M3 `CornerMedium`), read from the component's own
 *  shapes so a Material token change reaches bare rows too. Full-bleed dismiss
 *  overlays (a lightbox scrim) are not rows and keep their unclipped indication. */
internal val RowIndicationShape: Shape
    @Composable get() = ListItemDefaults.shapes().hoveredShape

internal fun titleMaxLinesForFontScale(fontScale: Float, requested: Int = 1): Int =
    if (requested == 1 && fontScale >= 1.3f) Int.MAX_VALUE else requested

/** Container color of the rows in the current stacked list. A stack scopes its
 *  `rowBackground` through this local so rows inherit one card/ground tone without
 *  each call site repeating the color; outside a stack the unspecified default
 *  resolves to the app-wide `surfaceContainerLow`. */
val LocalExpressiveListRowBackground = compositionLocalOf { Color.Unspecified }

/** Resolves a row's background: an explicit color wins, then the enclosing stack,
 *  then the app-wide `surfaceContainerLow` row tone. */
@Composable
internal fun expressiveRowBackground(explicit: Color): Color {
    if (explicit != Color.Unspecified) return explicit
    val scoped = LocalExpressiveListRowBackground.current
    return if (scoped != Color.Unspecified) scoped else MaterialTheme.colorScheme.surfaceContainerLow
}

/**
 * Resolves a list row's M3E state palette. The wrapper owns the enabled and
 * disabled container ground so a disabled row keeps its siblings' tone; every
 * other slot (content, leading/trailing/overline/supporting and the
 * selected/dragged states) comes from [colors] or the stock
 * [ListItemDefaults.segmentedColors] palette. Any [Color.Unspecified] slot in
 * [colors] falls back to the stock palette instead of reaching the component
 * unspecified. Explicit [contentColor]/[supportingContentColor] override only
 * their own slots; `Color.Unspecified` keeps the palette's value.
 */
@Composable
internal fun expressiveListItemColors(
    rowBackground: Color,
    contentColor: Color = Color.Unspecified,
    supportingContentColor: Color = Color.Unspecified,
    colors: ListItemColors? = null,
): ListItemColors {
    val defaults = ListItemDefaults.segmentedColors()
    val base = if (colors == null) {
        defaults
    } else {
        defaults.copy(
            containerColor = colors.containerColor,
            contentColor = colors.contentColor,
            leadingContentColor = colors.leadingContentColor,
            trailingContentColor = colors.trailingContentColor,
            overlineContentColor = colors.overlineContentColor,
            supportingContentColor = colors.supportingContentColor,
            disabledContainerColor = colors.disabledContainerColor,
            disabledContentColor = colors.disabledContentColor,
            disabledLeadingContentColor = colors.disabledLeadingContentColor,
            disabledTrailingContentColor = colors.disabledTrailingContentColor,
            disabledOverlineContentColor = colors.disabledOverlineContentColor,
            disabledSupportingContentColor = colors.disabledSupportingContentColor,
            selectedContainerColor = colors.selectedContainerColor,
            selectedContentColor = colors.selectedContentColor,
            selectedLeadingContentColor = colors.selectedLeadingContentColor,
            selectedTrailingContentColor = colors.selectedTrailingContentColor,
            selectedOverlineContentColor = colors.selectedOverlineContentColor,
            selectedSupportingContentColor = colors.selectedSupportingContentColor,
            draggedContainerColor = colors.draggedContainerColor,
            draggedContentColor = colors.draggedContentColor,
            draggedLeadingContentColor = colors.draggedLeadingContentColor,
            draggedTrailingContentColor = colors.draggedTrailingContentColor,
            draggedOverlineContentColor = colors.draggedOverlineContentColor,
            draggedSupportingContentColor = colors.draggedSupportingContentColor,
        )
    }
    return base.copy(
        containerColor = rowBackground,
        disabledContainerColor = rowBackground,
        contentColor = contentColor.takeOrElse { base.contentColor },
        supportingContentColor =
            supportingContentColor.takeOrElse { base.supportingContentColor },
    )
}

/** M3 expressive list leading icon: a 20dp glyph, not a tonal plate. Use
 *  [ExpressiveLeadingPlate] for the larger identity plate a row can opt into
 *  (`ExpressiveListItemModel.leadingPlate`). */
@Composable
fun ExpressiveLeadingIcon(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tint: Color = LocalContentColor.current,
) {
    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.size(Dimens.iconRow),
    )
}

/** 40dp tonal identity plate. Heroes and dashboards use it for identity; a stacked
 *  list row opts into it through `ExpressiveListItemModel.leadingPlate`. */
@Composable
fun ExpressiveLeadingPlate(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    Box(
        modifier = modifier
            .size(Dimens.avatarRow)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(Dimens.iconMedium),
        )
    }
}

@Composable
fun ExpressiveTrailingIcon(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tint: Color = LocalContentColor.current,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val resolvedTint = if (enabled) tint else tint.copy(alpha = DisabledContentAlpha)

    if (onClick != null) {
        AppIconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = resolvedTint,
                modifier = Modifier.size(Dimens.iconRow),
            )
        }
    } else {
        Box(
            modifier = modifier.size(Dimens.iconRow),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = resolvedTint,
                modifier = Modifier.size(Dimens.iconRow),
            )
        }
    }
}

@Composable
fun ExpressiveListItem(
    headline: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    /** Third line above the headline: straight into M3's overline slot, so it takes
     *  LabelSmall `onSurfaceVariant` from the component. Only rows with real meta (a
     *  source, a category, a slot) take it; it moves the row to the 88dp three-line
     *  type. */
    overlineText: String? = null,
    /** Only rows that ARE reading content (recipe steps) may lift the default
     *  one-line cap. Large text reflows any default-cap row as needed. */
    headlineMaxLines: Int = 1,
    headlineTextDecoration: TextDecoration? = null,
    /** Dynamic values (a custom prompt, a user-authored name) may take two lines;
     *  fixed settings copy starts at one and reflows with large text. */
    supportingMaxLines: Int = 1,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** The row's segment in its merged stack: drives the M3 Expressive corner set
     *  and the shape morph through [ListItemDefaults.segmentedShapes]. */
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
    /** `Color.Unspecified` inherits the enclosing stack's `rowBackground`
     *  ([LocalExpressiveListRowBackground]), then the app-wide `surfaceContainerLow`. */
    backgroundColor: Color = Color.Unspecified,
    /** `Color.Unspecified` keeps the default `onSurface` headline. A muted row
     *  (e.g. a disconnected provider) passes `onSurfaceVariant` so the row reads
     *  inactive without drawing a status label or disabling navigation. */
    contentColor: Color = Color.Unspecified,
    /** `Color.Unspecified` keeps the default `onSurfaceVariant` supporting line. */
    supportingContentColor: Color = Color.Unspecified,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    menuState: RowMenuState? = null,
    /** `null` = an ordinary action/navigation row. `RadioButton` = single-select
     *  list; `Checkbox` = multi-select list. The matching M3 overload supplies the
     *  selection semantics AND a display-only control in the leading slot, so the
     *  row never draws a second selection glyph of its own. Needs [onClick]: a row
     *  with no click renders no control and carries no selection state. */
    selectionRole: Role? = null,
    /** Test tag for that leading control, for screens and tests that address it. */
    selectionControlTag: String? = null,
    /** Hoisted interaction source. A reorder gesture emits `DragInteraction` here
     *  and M3 lifts the row into its `dragged` shape, elevation and colors. Only
     *  interactive rows use it: M3's non-interactive overload takes no interaction
     *  source, so a plain row ignores it. */
    interactionSource: MutableInteractionSource? = null,
    /** Optional M3E state palette override. The wrapper always owns the enabled and
     *  disabled container ground ([backgroundColor] or the enclosing stack tone);
     *  every other slot, including selected and dragged states, comes from this
     *  palette resolved against `ListItemDefaults.segmentedColors` defaults.
     *  Unspecified slots keep the stock defaults. */
    colors: ListItemColors? = null,
    /** M3E row content padding; defaults to the component's own token padding. */
    contentPadding: PaddingValues = ListItemDefaults.ContentPadding,
    /** M3E row elevation; defaults to the component's own resting and dragged tokens. */
    elevation: ListItemElevation = ListItemDefaults.elevation(),
) {
    val interaction = interactionSource ?: remember { MutableInteractionSource() }
    val longPress: (() -> Unit)? = if (menuState != null || onLongClick != null) {
        { if (menuState != null) menuState.openAtLastPress() else onLongClick!!.invoke() }
    } else {
        null
    }
    val clickable = onClick != null || longPress != null
    val shapes = stackedListItemShapes(position)
    val resolvedColors = expressiveListItemColors(
        rowBackground = expressiveRowBackground(backgroundColor),
        contentColor = contentColor,
        supportingContentColor = supportingContentColor,
        colors = colors,
    )
    // A selection control is row-level state, not identity: it stays centred even when
    // an overline makes the row three lines tall. M3's own vertical alignment switches to
    // Top past the two-/three-line breakpoint, which leaves a checkbox hanging at the top
    // with empty space below it. Every other row keeps M3's alignment.
    val verticalAlignment =
        if (selectionRole != null && onClick != null) {
            Alignment.CenterVertically
        } else {
            ListItemDefaults.verticalAlignment()
        }
    val fontScale = LocalDensity.current.fontScale
    val effectiveHeadlineMaxLines = titleMaxLinesForFontScale(fontScale, headlineMaxLines)
    val effectiveSupportingMaxLines =
        titleMaxLinesForFontScale(fontScale, supportingMaxLines.coerceAtLeast(1))
    // The overline carries authored meta (a reason, a source), so it reflows with
    // large text like the headline instead of staying a single truncated line.
    val effectiveOverlineMaxLines = titleMaxLinesForFontScale(fontScale)

    val content = @Composable {
        Text(
            text = headline,
            style = MaterialTheme.typography.bodyLargeEmphasized,
            maxLines = effectiveHeadlineMaxLines,
            overflow = TextOverflow.Ellipsis,
            textDecoration = headlineTextDecoration,
        )
    }
    val supporting = supportingText?.let {
        @Composable {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = effectiveSupportingMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    // No style: the component's overline decorator supplies LabelSmall and
    // onSurfaceVariant, so the third line cannot drift from the rest of the app.
    val overline = overlineText?.let {
        @Composable {
            Text(
                text = it,
                maxLines = effectiveOverlineMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val controlModifier = selectionControlTag?.let { Modifier.testTag(it) } ?: Modifier
    // M3's own selection anatomy: the control is display-only, the row owns the
    // click, and the selected container is the state the user reads. A row with no
    // click renders no control: a selection affordance with nothing to select is a lie.
    val selectionControl: (@Composable () -> Unit)? = when {
        onClick == null -> null

        selectionRole == Role.RadioButton -> {
            @Composable {
                RadioButton(
                    selected = selected,
                    onClick = null,
                    modifier = controlModifier,
                    enabled = enabled,
                )
            }
        }

        selectionRole == Role.Checkbox -> {
            @Composable {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                    modifier = controlModifier,
                    enabled = enabled,
                )
            }
        }

        else -> null
    }
    val leadingSlot: (@Composable () -> Unit)? = when {
        selectionControl != null && leading != null -> {
            @Composable {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
                ) {
                    selectionControl()
                    leading()
                }
            }
        }

        else -> selectionControl ?: leading
    }

    val labelledModifier = if (onClickLabel != null) {
        modifier.semantics { onClick(label = onClickLabel, action = null) }
    } else {
        modifier
    }
    val rowModifier = labelledModifier
        .pressPosition(menuState)
        .fillMaxWidth()

    when {
        selectionRole == Role.Checkbox && onClick != null -> {
            SegmentedListItem(
                checked = selected,
                onCheckedChange = { onClick.invoke() },
                shapes = shapes,
                modifier = rowModifier,
                enabled = enabled,
                leadingContent = leadingSlot,
                trailingContent = trailing,
                overlineContent = overline,
                supportingContent = supporting,
                onLongClick = longPress,
                onLongClickLabel = onLongClickLabel,
                colors = resolvedColors,
                elevation = elevation,
                contentPadding = contentPadding,
                interactionSource = interaction,
                content = content,
                verticalAlignment = verticalAlignment,
            )
        }

        selectionRole == Role.RadioButton && onClick != null -> {
            SegmentedListItem(
                selected = selected,
                onClick = onClick,
                shapes = shapes,
                modifier = rowModifier,
                enabled = enabled,
                leadingContent = leadingSlot,
                trailingContent = trailing,
                overlineContent = overline,
                supportingContent = supporting,
                onLongClick = longPress,
                onLongClickLabel = onLongClickLabel,
                colors = resolvedColors,
                elevation = elevation,
                contentPadding = contentPadding,
                interactionSource = interaction,
                content = content,
                verticalAlignment = verticalAlignment,
            )
        }

        clickable -> {
            SegmentedListItem(
                onClick = { onClick?.invoke() },
                shapes = shapes,
                modifier = rowModifier,
                enabled = enabled,
                leadingContent = leadingSlot,
                trailingContent = trailing,
                overlineContent = overline,
                supportingContent = supporting,
                onLongClick = longPress,
                onLongClickLabel = onLongClickLabel,
                colors = resolvedColors,
                elevation = elevation,
                contentPadding = contentPadding,
                interactionSource = interaction,
                content = content,
                verticalAlignment = verticalAlignment,
            )
        }

        else -> {
            SegmentedListItem(
                shapes = shapes,
                modifier = rowModifier,
                enabled = enabled,
                leadingContent = leadingSlot,
                trailingContent = trailing,
                overlineContent = overline,
                supportingContent = supporting,
                colors = resolvedColors,
                elevation = elevation,
                contentPadding = contentPadding,
                content = content,
                verticalAlignment = verticalAlignment,
            )
        }
    }
}

/** Convenience overload for the common icon / headline / trailing-icon row. A null
 *  [trailingIcon] renders no trailing slot. */
@Composable
fun ExpressiveListItem(
    headline: String,
    leadingIcon: ImageVector,
    modifier: Modifier = Modifier,
    trailingIcon: ImageVector? = null,
    supportingText: String? = null,
    leadingIconContentDescription: String? = null,
    trailingIconContentDescription: String? = null,
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
    backgroundColor: Color = Color.Unspecified,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onTrailingIconClick: (() -> Unit)? = null,
    trailingIconEnabled: Boolean = enabled,
    selectionRole: Role? = null,
    selectionControlTag: String? = null,
    selected: Boolean = false,
    colors: ListItemColors? = null,
    contentPadding: PaddingValues = ListItemDefaults.ContentPadding,
    elevation: ListItemElevation = ListItemDefaults.elevation(),
) {
    val trailing = trailingIcon
    ExpressiveListItem(
        headline = headline,
        modifier = modifier,
        supportingText = supportingText,
        leading = {
            ExpressiveLeadingIcon(
                icon = leadingIcon,
                contentDescription = leadingIconContentDescription,
            )
        },
        trailing = trailing?.let { icon ->
            {
                ExpressiveTrailingIcon(
                    icon = icon,
                    contentDescription = trailingIconContentDescription,
                    enabled = trailingIconEnabled,
                    onClick = onTrailingIconClick,
                )
            }
        },
        position = position,
        backgroundColor = backgroundColor,
        selected = selected,
        enabled = enabled,
        onClick = onClick,
        selectionRole = selectionRole,
        selectionControlTag = selectionControlTag,
        colors = colors,
        contentPadding = contentPadding,
        elevation = elevation,
    )
}

/** Non-interactive first segment of a titled stacked group. */
@Composable
fun ExpressiveGroupHeader(
    title: String,
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    /** `Color.Unspecified` keeps the default `onSurface` title. */
    titleColor: Color = Color.Unspecified,
    shape: Shape = stackedSegmentShape(StackedListItemPosition.TOP),
) {
    val titleMaxLines = titleMaxLinesForFontScale(LocalDensity.current.fontScale)
    val layoutDirection = LocalLayoutDirection.current
    val contentPadding = ListItemDefaults.ContentPadding
    Surface(
        shape = shape,
        color = backgroundColor,
        modifier = modifier.fillMaxWidth(),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = Dimens.titledGroupHeaderMinHeight)
                .padding(
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    end = contentPadding.calculateEndPadding(layoutDirection),
                    top = Dimens.space8,
                    bottom = Dimens.space8,
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMediumEmphasized,
                color = if (titleColor == Color.Unspecified) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    titleColor
                },
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heading(),
            )
        }
    }
}

/** Inline-edit variant of the same row contract: a form row is not a navigation
 *  row, so it carries the field instead of a chevron. */
@Composable
fun ExpressiveFormRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
    field: @Composable () -> Unit,
) {
    val shape = stackedSegmentShape(position)
    val titleMaxLines = titleMaxLinesForFontScale(LocalDensity.current.fontScale)
    val layoutDirection = LocalLayoutDirection.current
    val contentPadding = ListItemDefaults.ContentPadding
    Surface(
        shape = shape,
        color = expressiveRowBackground(Color.Unspecified),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    end = contentPadding.calculateEndPadding(layoutDirection),
                    top = Dimens.space12,
                    bottom = Dimens.space12,
                ),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLargeEmphasized,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(Dimens.space2))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = titleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(Dimens.space8))
            field()
        }
    }
}

/** Group container for related control rows ([ExpressiveToggleItem],
 *  [ExpressiveDropdownItem], [ExpressiveListItem]): one merged stacked group with
 *  M3's 2dp seam.
 *
 *  Conditional rows do NOT belong in [content]: the rows column arranges a 2dp
 *  seam per composed child, and a seam around a collapsing disclosure survives
 *  the whole animation and snaps only when the node is disposed (user decision
 *  2026-12-07). Put them in [trailing] instead — it sits after the seamed rows
 *  column, with no arrangement gap of its own — and wrap each block in
 *  [VerticalDisclosure] with `leadingGap = Dimens.stackedListGap` so the seam
 *  rides inside the clipped bounds and collapses with the row.
 *
 *  Set [selectableGroup] for a single-select radio group so accessibility
 *  services announce the selected descendants as one choice group. */
@Composable
fun ExpressiveStackedGroup(
    modifier: Modifier = Modifier,
    title: String? = null,
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    /** The card/ground tone every row in the group inherits. `Color.Unspecified`
     *  keeps the enclosing scope's tone (the app-wide `surfaceContainerLow`). */
    rowBackground: Color = Color.Unspecified,
    /** `Color.Unspecified` keeps the default `onSurface` group title. */
    titleColor: Color = Color.Unspecified,
    /** True when [content] emits no rows: the header then stands alone, so it takes
     *  the single-segment shape and no header gap follows it. */
    headerStandsAlone: Boolean = false,
    /** Optional blocks after the seamed rows column (conditional rows): rendered
     *  with no arranged seam of their own, so callers own the gap inside their
     *  disclosure's clipped bounds. */
    trailing: (@Composable () -> Unit)? = null,
    /** Applies `selectableGroup()` semantics to the group container, grouping every
     *  selected descendant—including any in [trailing]—into one accessibility choice
     *  group. Do not enable it when [trailing] contains a separate selection set. */
    selectableGroup: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = if (selectableGroup) modifier.selectableGroupSemantics() else modifier) {
        if (title != null) {
            ExpressiveGroupHeader(
                title = title,
                backgroundColor = if (rowBackground != Color.Unspecified) rowBackground else backgroundColor,
                titleColor = titleColor,
                shape = stackedSegmentShape(
                    if (headerStandsAlone) StackedListItemPosition.SINGLE else StackedListItemPosition.TOP
                ),
            )
            if (!headerStandsAlone) {
                Spacer(Modifier.height(Dimens.titledGroupHeaderGap))
            }
        }
        val slot = @Composable {
            val rows = @Composable {
                Column(
                    verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
                    content = content,
                )
            }
            rows()
            if (trailing != null) {
                // No arranged seam here on purpose: see the KDoc above.
                trailing()
            }
        }
        if (rowBackground == Color.Unspecified) {
            slot()
        } else {
            CompositionLocalProvider(
                LocalExpressiveListRowBackground provides rowBackground,
            ) {
                slot()
            }
        }
    }
}

/** Settings row with a trailing switch. TalkBack gets ONE target announcing
 *  title + switch state: the row is the toggleable (Role.Switch) and merges its
 *  descendants, while the switch itself stays display-only unless a row [onClick]
 *  makes it the direct toggle control.
 *
 *  The anatomy is [ExpressiveListItem]'s: this only appends the switch slot and the
 *  row's toggle semantics, so a settings row cannot drift from every other row. */
@Composable
fun ExpressiveToggleItem(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    showChevron: Boolean = false,
    enabled: Boolean = true,
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
    backgroundColor: Color = Color.Unspecified,
    colors: ListItemColors? = null,
    contentPadding: PaddingValues = ListItemDefaults.ContentPadding,
    elevation: ListItemElevation = ListItemDefaults.elevation(),
) {
    val switchSlot = @Composable {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (trailing != null) {
                trailing()
                Spacer(Modifier.width(Dimens.space4))
            }
            Switch(
                checked = checked,
                onCheckedChange = if (onClick != null) onCheckedChange else null,
                enabled = enabled,
            )
            if (showChevron) {
                Spacer(Modifier.width(Dimens.space4))
                ExpressiveTrailingIcon(
                    ImageVector.vectorResource(R.drawable.chevron_right)
                )
            }
        }
    }
    // A row that owns an action announces the switch's action as a custom action;
    // one without an action IS the toggle, so it carries Role.Switch and the state.
    val rowModifier = if (onClick != null) {
        val toggleLabel = stringResource(
            if (checked) R.string.cd_turn_off else R.string.cd_turn_on
        )
        modifier.semantics(mergeDescendants = true) {
            if (enabled) {
                customActions = listOf(
                    CustomAccessibilityAction(toggleLabel) {
                        onCheckedChange(!checked)
                        true
                    },
                )
            }
        }
    } else {
        modifier.semantics(mergeDescendants = true) {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        }
    }
    ExpressiveListItem(
        headline = title,
        supportingText = subtitle,
        leading = leadingIcon?.let { icon -> { ExpressiveLeadingIcon(icon = icon) } },
        trailing = switchSlot,
        position = position,
        backgroundColor = backgroundColor,
        enabled = enabled,
        onClick = onClick ?: { onCheckedChange(!checked) },
        modifier = rowModifier,
        colors = colors,
        contentPadding = contentPadding,
        elevation = elevation,
    )
}

/** Settings row opening a single-choice menu anchored at the last press. */
@Composable
fun <T> ExpressiveDropdownItem(
    title: String,
    subtitle: String,
    options: ImmutableList<MenuOption<T>>,
    selectedKey: T?,
    onSelectRequest: (T) -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    tagPrefix: String? = null,
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
    colors: ListItemColors? = null,
    contentPadding: PaddingValues = ListItemDefaults.ContentPadding,
    elevation: ListItemElevation = ListItemDefaults.elevation(),
) {
    val menuState = remember { RowMenuState() }
    val changeSelectionLabel = stringResource(R.string.cd_change_selection)
    val collapsedLabel = stringResource(R.string.cd_collapsed)
    val expandedLabel = stringResource(R.string.cd_expanded)
    val rowModifier = modifier
        .let { m -> if (tagPrefix != null) m.testTag("$tagPrefix-row") else m }
        // Material's exposed-dropdown anchor announces the menu state through
        // stateDescription; the row keeps a single click action.
        .semantics {
            stateDescription = if (menuState.expanded) expandedLabel else collapsedLabel
        }
    Box {
        ExpressiveListItem(
            headline = title,
            supportingText = subtitle,
            leading = leadingIcon?.let { icon -> { ExpressiveLeadingIcon(icon = icon) } },
            trailing = {
                SelectorChevron(
                    expanded = menuState.expanded,
                    size = Dimens.iconRow,
                )
            },
            onClick = { menuState.openAtLastPress() },
            onClickLabel = changeSelectionLabel,
            onLongClickLabel = changeSelectionLabel,
            menuState = menuState,
            modifier = rowModifier,
            position = position,
            colors = colors,
            contentPadding = contentPadding,
            elevation = elevation,
        )
        AppSelectionMenu(
            expanded = menuState.expanded,
            onDismissRequest = { menuState.close() },
            options = options,
            selectedKey = selectedKey,
            onSelectRequest = onSelectRequest,
            offset = menuState.offset,
            dragState = menuState,
            itemTag = tagPrefix?.let { prefix -> { value: T -> "$prefix-$value" } },
        )
    }
}

data class ExpressiveListItemModel(
    val headline: String,
    /** `null` = the iconless row variant: the whole stack must share that choice. */
    val leadingIcon: ImageVector? = null,
    /** Renders [leadingIcon] in the 40dp tonal identity plate instead of the bare
     *  20dp glyph. Off by default: ordinary rows stay glyph-only. */
    val leadingPlate: Boolean = false,
    val trailingIcon: ImageVector? = null,
    val supportingText: String? = null,
    /** Dynamic values (such as a user-authored summary) may take more than one
     *  supporting line; ordinary settings rows keep the default single line. */
    val supportingMaxLines: Int = 1,
    val leadingIconContentDescription: String? = null,
    val trailingIconContentDescription: String? = null,
    val enabled: Boolean = true,
    val onClick: (() -> Unit)? = null,
    val onTrailingIconClick: (() -> Unit)? = null,
    val testTag: String? = null,
    /** Optional M3E state palette; see [ExpressiveListItem]'s `colors` parameter. */
    val colors: ListItemColors? = null,
    /** Optional content padding; `null` keeps `ListItemDefaults.ContentPadding`. */
    val contentPadding: PaddingValues? = null,
    /** Optional elevation; `null` keeps `ListItemDefaults.elevation()`. */
    val elevation: ListItemElevation? = null,
)

/**
 * The rows of a [ExpressiveListItemModel] list rendered as one merged stack (see
 * [ExpressiveStackedGroup] for the header, seams and row tone). Titled lists take
 * the titled positions so the first row sits under the header seam.
 */
@Composable
fun ExpressiveStackedList(
    items: ImmutableList<ExpressiveListItemModel>,
    modifier: Modifier = Modifier,
    title: String? = null,
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    /** The card/ground tone every row in the stack inherits. `Color.Unspecified`
     *  keeps the enclosing scope's tone (the app-wide `surfaceContainerLow`). */
    rowBackground: Color = Color.Unspecified,
    /** `Color.Unspecified` keeps the default `onSurface` group title. */
    titleColor: Color = Color.Unspecified,
    /** Applies `selectableGroup()` semantics to the stack container for a
     *  single-select radio list. */
    selectableGroup: Boolean = false,
) {
    ExpressiveStackedGroup(
        modifier = modifier,
        title = title,
        backgroundColor = backgroundColor,
        rowBackground = rowBackground,
        titleColor = titleColor,
        headerStandsAlone = items.isEmpty(),
        selectableGroup = selectableGroup,
    ) {
        items.forEachIndexed { index, item ->
            val leadingIcon = item.leadingIcon
            val trailingIcon = item.trailingIcon
            ExpressiveListItem(
                headline = item.headline,
                supportingText = item.supportingText,
                supportingMaxLines = item.supportingMaxLines,
                leading = leadingIcon?.let { icon ->
                    {
                        if (item.leadingPlate) {
                            ExpressiveLeadingPlate(
                                icon = icon,
                                contentDescription = item.leadingIconContentDescription,
                            )
                        } else {
                            ExpressiveLeadingIcon(
                                icon = icon,
                                contentDescription = item.leadingIconContentDescription,
                            )
                        }
                    }
                },
                trailing = trailingIcon?.let { icon ->
                    {
                        ExpressiveTrailingIcon(
                            icon = icon,
                            contentDescription = item.trailingIconContentDescription,
                            enabled = item.enabled,
                            onClick = item.onTrailingIconClick,
                        )
                    }
                },
                position = if (title == null) {
                    stackedListItemPosition(index, items.size)
                } else {
                    titledStackedListItemPosition(index, items.size)
                },
                enabled = item.enabled,
                onClick = item.onClick,
                colors = item.colors,
                contentPadding = item.contentPadding ?: ListItemDefaults.ContentPadding,
                elevation = item.elevation ?: ListItemDefaults.elevation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (item.testTag != null) Modifier.testTag(item.testTag) else Modifier),
            )
        }
    }
}
