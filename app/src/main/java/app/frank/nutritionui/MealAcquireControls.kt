@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package app.frank.nutritionui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import app.frank.R
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppLoadingIndicator
import app.frank.ui.Dimens
import app.frank.ui.LocalWidthClass
import app.frank.ui.MenuAction
import app.frank.ui.StableButtonGroupContent
import app.frank.ui.WidthClass
import app.frank.ui.buttonGroupExpandedRatio
import app.frank.ui.connectedPairShapes
import app.frank.ui.rememberButtonGroupPressed
import kotlinx.collections.immutable.toImmutableList

/**
 * The meal form's pair of acquisition controls: search products plus the camera
 * trigger and its menu (barcode photo, estimate by photo).
 *
 * The pair is one connected group (DESIGN.md §2.4), but only the search label
 * earns text: at compact width two labelled pills wrapped the label, so the
 * trigger is icon-only and hugs its glyph (~52dp). The trigger keeps the
 * trailing joined corners so the pair still reads as one compound control. The
 * row pins IntrinsicSize.Min and both pills fill that height, so a wrapped
 * search label grows the pair, not one pill (the repo's shared-height row
 * idiom, as in AnalyticsScreen's metric rows).
 *
 * [onEstimate] is null when the estimate path is not offered (an edit dialog, or
 * a host that wires no hand-off); when present it is listed but disabled until
 * [estimateEnabled], because the draft lands in a chat that must be able to send.
 */
@Composable
internal fun MealAcquireControls(
    busy: Boolean,
    menuOpen: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onSearch: () -> Unit,
    onScan: () -> Unit,
    onEstimate: (() -> Unit)?,
    estimateEnabled: Boolean,
    modifier: Modifier = Modifier,
    searchBarState: SearchBarState? = null,
) {
    val expandedRatio = buttonGroupExpandedRatio()
    val layoutDirection = LocalLayoutDirection.current
    val searchSource = remember { MutableInteractionSource() }
    val cameraSource = remember { MutableInteractionSource() }
    val groupPressed = rememberButtonGroupPressed(listOf(searchSource, cameraSource))
    // Match AppFilledTonalButton's default content padding so each neighbour is
    // compressed up to its end padding; StableButtonGroupContent keeps each
    // button's label/icon at its resting size through the squeeze.
    val searchCompressionLimit = ButtonDefaults.contentPaddingFor(
        ButtonDefaults.MinHeight,
        hasStartIcon = true,
    ).calculateEndPadding(layoutDirection)
    val cameraCompressionLimit = ButtonDefaults.contentPaddingFor(
        ButtonDefaults.MinHeight,
        hasStartIcon = false,
    ).calculateEndPadding(layoutDirection)
    // The pair is an M3 ButtonGroup: the search pill is weighted and the camera
    // trigger hugs its glyph, so in the meal dialog's row the search pill absorbs
    // the remainder and the pair never enters ButtonGroup's overflow branch
    // (empty indicator/menu satisfy it). Both items carry `animateWidth` for the
    // library's press-compression; the content wrappers keep the camera glyph
    // from scaling down when the search pill expands.
    ButtonGroup(
        overflowIndicator = {},
        expandedRatio = expandedRatio,
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
    ) {
        customItem(
            buttonGroupContent = {
                Box(
                    Modifier
                        .weight(1f)
                        .animateWidth(searchSource, searchCompressionLimit)
                        .fillMaxHeight()
                ) {
                    // Invisible collapsed SearchBar anchor: it records the search
                    // button's window bounds so the expanded M3 SearchBar grows
                    // from the trigger instead of the default top-start corner.
                    // The expanded input field keeps the collapsed anchor's height
                    // (`FullScreenSearchBarLayout` measures it at collapsedHeight),
                    // so the anchor must report the 56dp M3 field height — the
                    // button row is only 48dp, which would clip the field's text. It
                    // overflows the row without growing it (see SearchBarAnchor).
                    // Compact widths only: at medium/expanded the meal dialog is a
                    // centred floating window while the expanded search is a
                    // full-screen dialog, so the anchor's window-relative bounds
                    // would land offset from the trigger; M3 then expands from the
                    // default top-start corner instead.
                    if (searchBarState != null && LocalWidthClass.current == WidthClass.COMPACT) {
                        SearchBarAnchor(
                            searchBarState = searchBarState,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .fillMaxWidth(),
                        )
                    }
                    AppFilledTonalButton(
                        onClick = onSearch,
                        // Both acquisition paths share the camera busy state: a search surface
                        // over a running barcode decode would split the fill.
                        enabled = !busy,
                        leadingIcon = ImageVector.vectorResource(R.drawable.search),
                        shapes = connectedPairShapes(leading = true),
                        interactionSource = searchSource,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("mealSearchProducts"),
                    ) {
                        StableButtonGroupContent(pressed = groupPressed) {
                            Text(stringResource(R.string.meal_search_short))
                        }
                    }
                }
            },
            menuContent = {},
        )
        customItem(
            buttonGroupContent = {
                // The trigger and its popup are siblings inside one unpadded anchor Box
                // so the popup opens at the trigger's own origin.
                Box(
                    Modifier
                        .animateWidth(cameraSource, cameraCompressionLimit)
                        .fillMaxHeight()
                ) {
                    val acquireLabel = stringResource(R.string.meal_scan_short)
                    AppFilledTonalButton(
                        onClick = onOpenMenu,
                        enabled = !busy,
                        shapes = connectedPairShapes(leading = false),
                        interactionSource = cameraSource,
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth()
                            .testTag("mealAcquireMenu")
                            // The name lives on the button, not on the glyph: the busy
                            // spinner replaces the icon, and an icon-only button must
                            // keep its accessible name in that state too.
                            .semantics { contentDescription = acquireLabel },
                    ) {
                        StableButtonGroupContent(pressed = groupPressed) {
                            if (busy) {
                                // A camera path is running; show progress in place of the
                                // glyph and block re-entry.
                                AppLoadingIndicator(
                                    modifier = Modifier
                                        .size(Dimens.iconRow)
                                        .testTag("mealAcquireIcon"),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Icon(
                                    ImageVector.vectorResource(R.drawable.photo_camera),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(Dimens.iconRow)
                                        .testTag("mealAcquireIcon"),
                                )
                            }
                        }
                    }
                    AppActionsMenu(
                        expanded = menuOpen,
                        onDismissRequest = onDismissMenu,
                        actions = buildList {
                            add(
                                MenuAction(
                                    label = stringResource(R.string.meal_scan_barcode),
                                    leadingIcon = ImageVector.vectorResource(R.drawable.barcode),
                                    tag = "mealScanBarcode",
                                    enabled = !busy,
                                    onClick = onScan,
                                )
                            )
                            // Add-only by design: "Estimate by photo" creates a chat draft
                            // that logs a NEW meal, not an edit of the open one, so it stays
                            // out of the edit dialog. In the add dialog it is always listed
                            // when the host wires the hand-off: without a coach provider the
                            // draft would land in a chat whose send button is dead, so the row
                            // is disabled rather than hidden, which keeps the path
                            // discoverable (the gate NutritionScreen wires from the composer's
                            // own send predicate).
                            if (onEstimate != null) {
                                add(
                                    MenuAction(
                                        label = stringResource(R.string.meal_estimate_by_photo),
                                        leadingIcon = ImageVector.vectorResource(R.drawable.restaurant),
                                        tag = "mealEstimateByPhoto",
                                        enabled = !busy && estimateEnabled,
                                        onClick = onEstimate,
                                    )
                                )
                            }
                        }.toImmutableList(),
                    )
                }
            },
            menuContent = {},
        )
    }
}

/**
 * Invisible collapsed SearchBar anchor for the product-search trigger.
 *
 * The M3 SearchBar records its collapsed bounds from this node, and the
 * expanded full-screen field takes its height and width from those bounds.
 * The anchor measures at the 56dp M3 field height, centred on the trigger's
 * row, but reports zero intrinsic height and only the row's own height, so the
 * 56dp field overflows evenly above and below without growing the acquisition
 * pair's `IntrinsicSize.Min` row.
 */
@Composable
private fun SearchBarAnchor(
    searchBarState: SearchBarState,
    modifier: Modifier = Modifier,
) {
    Layout(
        content = {
            SearchBar(
                state = searchBarState,
                inputField = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .requiredHeight(SearchBarDefaults.InputFieldHeight)
                    .alpha(0f)
                    .clearAndSetSemantics { },
            )
        },
        modifier = modifier,
        measurePolicy = object : MeasurePolicy {
            override fun MeasureScope.measure(
                measurables: List<Measurable>,
                constraints: Constraints,
            ): MeasureResult {
                val anchor = measurables.first().measure(
                    constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
                )
                val rowHeight = constraints.minHeight
                return layout(anchor.width, rowHeight) {
                    anchor.place(0, (rowHeight - anchor.height) / 2)
                }
            }

            // The anchor is an invisible overlay: its 56dp field must not grow
            // the row's IntrinsicSize.Min height.
            override fun IntrinsicMeasureScope.minIntrinsicHeight(
                measurables: List<IntrinsicMeasurable>,
                width: Int,
            ): Int = 0

            override fun IntrinsicMeasureScope.maxIntrinsicHeight(
                measurables: List<IntrinsicMeasurable>,
                width: Int,
            ): Int = 0
        },
    )
}
