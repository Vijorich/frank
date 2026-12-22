package app.frank.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow

/**
 * One item of a [HubTileGrid]. [primary] marks the section's main destination:
 * full width below 600dp, 1.4x the weight of its siblings above it.
 */
data class HubTileItem(
    val primary: Boolean = false,
    val content: @Composable (Modifier) -> Unit,
)

/**
 * Dashboard grid for hub screens (Health). Independent cards, not list rows:
 * - compact: primary on its own row, secondary tiles side by side;
 * - medium/expanded: one row, primary 1.4x the secondary weight;
 * - fontScale > 1.3: one column, every tile full width.
 *
 * Side-by-side tiles stretch to the tallest sibling, so a row of cards always
 * ends on one bottom line regardless of how much text each tile carries.
 *
 * The grid owns the 16dp screen gutter and the 8dp tile seam. It is deliberately
 * non-lazy: it lives inside the screen's `verticalScroll`.
 */
@Composable
fun HubTileGrid(
    items: List<HubTileItem>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val stacked = LocalDensity.current.fontScale > 1.3f
    val wide = LocalWidthClass.current != WidthClass.COMPACT
    val primary = items.firstOrNull { it.primary }
    val secondary = items.filterNot { it.primary }

    when {
        stacked -> Column(
            modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter()),
            verticalArrangement = Arrangement.spacedBy(Dimens.hubTileGap),
        ) {
            items.forEach { item -> item.content(Modifier.fillMaxWidth()) }
        }

        wide -> Row(
            modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter())
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(Dimens.hubTileGap),
        ) {
            items.forEach { item ->
                item.content(
                    Modifier
                        .weight(if (item.primary) 1.4f else 1f)
                        .heightIn(
                            min = if (item.primary) {
                                Dimens.hubTilePrimaryMinHeight
                            } else {
                                Dimens.hubTileSecondaryMinHeight
                            },
                        )
                        .fillMaxHeight(),
                )
            }
        }

        primary != null -> Column(
            modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter()),
            verticalArrangement = Arrangement.spacedBy(Dimens.hubTileGap),
        ) {
            primary.content(Modifier.fillMaxWidth())
            if (secondary.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.hubTileGap),
                ) {
                    secondary.forEach { item -> item.content(Modifier.weight(1f).fillMaxHeight()) }
                }
            }
        }

        else -> Row(
            modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter())
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(Dimens.hubTileGap),
        ) {
            items.forEach { item -> item.content(Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

/**
 * Clickable dashboard card. A card-level destination, not an [ExpressiveListItem]:
 * no chevron, no leading tonal plate by default; size and value carry the hierarchy.
 *
 * - [primary] uses the 16sp emphasized title and the 120dp height;
 * - a metric tile passes [value] (22sp tabular) and optionally [caption];
 * - a navigation tile passes [supportingText] (max 2 lines).
 */
@Composable
fun HubTile(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    supportingText: String? = null,
    caption: String? = null,
    leading: (@Composable () -> Unit)? = null,
    primary: Boolean = false,
    testTag: String? = null,
) {
    // Project HubTile/editor-panel family: 28dp outer corners (DESIGN.md §3.3).
    val shape = RoundedCornerShape(Dimens.radiusStackedOuter)
    val typography = MaterialTheme.typography

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(
                min = if (primary) {
                    Dimens.hubTilePrimaryMinHeight
                } else {
                    Dimens.hubTileSecondaryMinHeight
                },
            )
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {},
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(Dimens.space16),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(Dimens.space16))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = if (primary) {
                        typography.titleMediumEmphasized
                    } else {
                        typography.labelLarge
                    },
                    color = if (primary) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (value != null) {
                    Spacer(Modifier.size(Dimens.space2))
                    // A metric tile's value rolls when it changes on return from
                    // the destination that edited it (DESIGN.md §3.5 "Value
                    // odometer").
                    CompositionLocalProvider(
                        LocalContentColor provides MaterialTheme.colorScheme.onSurface
                    ) {
                        AnimatedValueText(
                            value = value,
                            style = FrankTextStyles.widgetValue(typography),
                        )
                    }
                }
                if (supportingText != null) {
                    Spacer(Modifier.size(if (value == null) Dimens.space2 else Dimens.space4))
                    Text(
                        supportingText,
                        style = typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (caption != null) {
                    Spacer(Modifier.size(Dimens.space2))
                    Text(
                        caption,
                        style = typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
