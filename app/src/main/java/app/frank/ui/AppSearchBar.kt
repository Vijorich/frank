package app.frank.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import app.frank.R

/**
 * Search bar over a query the caller filters live as it is typed. The IME Search key
 * has no platform default, so with no [onKeyboardAction] it dismisses the keyboard —
 * "finished typing" — instead of being a dead key; pass a handler to run a real
 * search on Enter.
 */
@Composable
fun AppSearchBar(
    state: TextFieldState,
    hint: String,
    clearDescription: String,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    onKeyboardAction: KeyboardActionHandler? = null,
) {
    val query = state.text.toString()
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val active = focused || query.isNotEmpty()
    val margin = searchBarFocusMargin(active = active)
    // Focus/nonempty also lifts the container one tonal step (DESIGN.md §3.5
    // "Search focus"), on the effects token; reduced motion snaps the colour.
    val targetContainer = if (active) {
        MaterialTheme.colorScheme.surfaceContainerHighest
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val containerColor = if (LocalReducedMotion.current) {
        targetContainer
    } else {
        animateColorAsState(
            targetValue = targetContainer,
            animationSpec = MaterialTheme.motionScheme.fastEffectsSpec<Color>(),
            label = "searchBarContainer",
        ).value
    }
    val wrapHint = LocalDensity.current.fontScale > 1.3f
    val keyboardController = LocalSoftwareKeyboardController.current
    Surface(
        shape = CircleShape,
        color = containerColor,
        modifier = modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                // Read in the layout phase: the inset animates without recomposing
                // the bar on every focus frame.
                val m = margin.value.roundToPx()
                val inset = constraints.copy(
                    minWidth = (constraints.minWidth - 2 * m).coerceAtLeast(0),
                    maxWidth = (constraints.maxWidth - 2 * m).coerceAtLeast(0),
                )
                val placeable = measurable.measure(inset)
                layout(placeable.width + 2 * m, placeable.height) {
                    placeable.placeRelative(m, 0)
                }
            },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = Dimens.searchBarHeight)
                .padding(start = Dimens.space16, end = Dimens.space8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                ImageVector.vectorResource(R.drawable.search),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(Dimens.iconMedium),
            )
            Spacer(Modifier.width(Dimens.space4))
            Box(Modifier.weight(1f)) {
                BasicTextField(
                    state = state,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .fillMaxWidth()
                        .semantics {
                            // The label identifies the field even after it has text;
                            // TalkBack announces the label plus the editable value.
                            contentDescription = hint
                        }
                        .let { m -> if (testTag != null) m.testTag(testTag) else m },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = onKeyboardAction
                        ?: KeyboardActionHandler { keyboardController?.hide() },
                    interactionSource = interaction,
                    decorator = { innerTextField ->
                        Box(
                            Modifier.heightIn(min = Dimens.searchBarHeight),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (query.isEmpty()) {
                                Text(
                                    hint,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (wrapHint) Int.MAX_VALUE else 1,
                                    modifier = Modifier.clearAndSetSemantics { },
                                )
                            }
                            innerTextField()
                        }
                    },
                )
            }
            ConditionalActionSlot(
                visible = query.isNotEmpty(),
                // The empty bar keeps its 4dp trailing gap; the clear action
                // claims its 48dp slot and the field rides the size (DESIGN.md
                // §3.5 "Icon action slots").
                hidden = { Spacer(Modifier.width(Dimens.space4)) },
            ) {
                AppIconButton(onClick = { state.clearText() }) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.close),
                        contentDescription = clearDescription,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
