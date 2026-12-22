package app.frank.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.maxTextLength
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.isUnspecified
import app.frank.R
import kotlinx.coroutines.delay

/** Field size variants: M3 standard 56dp and the project's 96dp multiline editor. */
enum class AppTextFieldSize(val minHeight: androidx.compose.ui.unit.Dp, val minLines: Int?) {
    Standard(Dimens.fieldHeightStandard, null),
    Multiline(Dimens.fieldHeightMultiline, 3),
}

/**
 * State-based text field (the current Compose text input API: [TextFieldState] owns text,
 * selection and composition). Hoist the state in the screen/ViewModel; for drafts that must
 * live outside the field use [rememberDraftTextFieldState].
 */
@Composable
fun AppTextField(
    state: TextFieldState,
    /** Every field shows a visible label (DESIGN.md §5.5); a placeholder never replaces it. */
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    placeholder: String? = null,
    supportingText: String? = null,
    /** Shows the M3 character counter; keep it equal to the enforced input limit. */
    characterLimit: Int? = null,
    isError: Boolean = false,
    singleLine: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onKeyboardAction: KeyboardActionHandler? = null,
    inputTransformation: InputTransformation? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    suffix: @Composable (() -> Unit)? = null,
    shape: Shape = TextFieldDefaults.roundedShape,
    size: AppTextFieldSize = AppTextFieldSize.Standard,
    colors: androidx.compose.material3.TextFieldColors = TextFieldDefaults.tonalColors(),
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val empty by remember(state) { computedStateOf { state.text.isEmpty() } }
    // The label float and the indicator thickness both run on the re-tokenized spec
    // (DESIGN.md §3.5 "Text-field label"); the field's opacity and colour animations
    // keep the ambient scheme.
    FieldLabelMotion {
        TextField(
            state = state,
            modifier =
                modifier
                    .semantics {
                        if (isError && supportingText != null) error(supportingText)
                        if (characterLimit != null) maxTextLength = characterLimit
                    }
                    .heightIn(min = size.minHeight)
                    .stableHeightWhileLabelAnimates(labelMinimized = focused || !empty),
            enabled = enabled,
            readOnly = readOnly,
            label = { PinnedLineHeightText(label) },
            placeholder = placeholder?.let { text -> { PinnedLineHeightText(text) } },
            // Validation swaps the trailing action in place: the error icon is
            // added beside the caller's icon and the slot rides it (DESIGN.md
            // §3.5 "Icon action slots").
            trailingIcon = {
                val transform = iconContentTransform()
                AnimatedContent(
                    targetState = isError,
                    transitionSpec = { transform },
                    contentAlignment = Alignment.CenterEnd,
                    label = "fieldTrailingAction",
                ) { error ->
                    if (error) FieldTrailingContent(trailingIcon) else trailingIcon?.invoke()
                }
            },
            suffix = suffix,
            // Empty supporting slots stay collapsed. Only visible help, validation, or a counter owns height.
            supportingText = if (supportingText != null || characterLimit != null) {
                { FieldSupportingText(state, supportingText, characterLimit, isError) }
            } else {
                null
            },
            isError = isError,
            inputTransformation = inputTransformation,
            keyboardOptions = keyboardOptions,
            onKeyboardAction = onKeyboardAction,
            lineLimits = when {
                singleLine -> TextFieldLineLimits.SingleLine
                size.minLines != null -> TextFieldLineLimits.MultiLine(minHeightInLines = size.minLines)
                else -> TextFieldLineLimits.Default
            },
            shape = shape,
            colors = colors,
            interactionSource = interactionSource,
        )
    }
}

@Composable
internal fun FieldErrorIcon(tint: Color = LocalContentColor.current) {
    Icon(
        ImageVector.vectorResource(R.drawable.error),
        contentDescription = stringResource(R.string.field_error),
        tint = tint,
    )
}

@Composable
internal fun FieldTrailingContent(trailingIcon: @Composable (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FieldErrorIcon()
        if (trailingIcon != null) {
            Spacer(Modifier.width(Dimens.space8))
            trailingIcon()
        }
    }
}

@Composable
private fun FieldSupportingText(
    state: TextFieldState,
    text: String?,
    characterLimit: Int?,
    isError: Boolean,
) {
    if (characterLimit == null) {
        if (text != null) {
            Text(text, modifier = if (isError) Modifier.clearAndSetSemantics {} else Modifier)
        }
        return
    }
    val count = state.text.length
    val counterDescription = stringResource(R.string.field_character_count, count, characterLimit)
    Row(Modifier.fillMaxWidth()) {
        if (text != null) {
            Text(
                text,
                modifier = Modifier
                    .weight(1f)
                    .then(if (isError) Modifier.clearAndSetSemantics {} else Modifier),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.width(Dimens.space16))
        Text(
            stringResource(R.string.field_character_counter, count, characterLimit),
            style = FrankTextStyles.tabular(LocalTextStyle.current),
            modifier = Modifier.clearAndSetSemantics { contentDescription = counterDescription },
        )
    }
}

/**
 * Pins the field's outer height for as long as the label animation runs: Material derives that
 * height from the label's animated line box, so a fraction of a dp of rounding while the label
 * moves (DESIGN.md §3.5 "Text-field label" re-tokenizes the float to a tween that cannot
 * overshoot) would otherwise reflow everything
 * around the field. Pinned means the field simply isn't re-laid out (the label still animates
 * inside it); the natural height is used again once the animation has settled, so multi-line
 * fields still grow while typing.
 *
 * The label only animates when [labelMinimized] flips between the expanded and minimized label
 * (focus or emptiness changes), which is exactly when the pin is armed; `null` means the field
 * has no label and nothing is ever pinned. Under reduced motion ("Remove animations") the label
 * snaps instead of animating, so the pin is never armed — a pinned stale height would otherwise
 * outlive an animation that never ran.
 */
@Composable
internal fun Modifier.stableHeightWhileLabelAnimates(labelMinimized: Boolean?): Modifier {
    val reducedMotion = LocalReducedMotion.current
    var naturalHeight by remember { mutableIntStateOf(0) }
    var restingHeight by remember { mutableIntStateOf(0) }
    var pinned by remember { mutableStateOf(false) }
    LaunchedEffect(labelMinimized, reducedMotion) {
        if (labelMinimized == null || reducedMotion) {
            pinned = false
            return@LaunchedEffect
        }
        // Nothing measured yet (very first frames): there is no resting height to pin to.
        if (naturalHeight == 0) return@LaunchedEffect
        pinned = true
        delay(LabelAnimationSettleMillis)
        // The animation has settled: adopt its final height as the new resting height before
        // releasing the pin, so the next animation starts from the real current height.
        restingHeight = naturalHeight
        pinned = false
    }
    return this
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val height =
                if (pinned && restingHeight > 0) {
                    restingHeight
                } else {
                    placeable.height
                }
            layout(placeable.width, height) { placeable.place(0, 0) }
        }
        .onSizeChanged {
            naturalHeight = it.height
            if (!pinned) restingHeight = it.height
        }
}

/** Longer than the label's fast-spatial animation, so the pin is never lifted mid-flight. */
private const val LabelAnimationSettleMillis = 500L

/**
 * The single-line [Text] Material puts in a text field's label/placeholder slot, pinned to the
 * line box of the style Material provides for that slot (label: `bodyLarge` expanding to
 * `bodySmall` as it minimizes; placeholder: `bodyLarge`).
 *
 * Without the pin, Material sizes the whole field from this text's *measured* height, which
 * includes font ascent/descent beyond the style's line height; the field then grows or shrinks
 * while the label animates up on focus. Pinning to the style's own line height keeps the field
 * height constant and the label/placeholder typography exactly as prescribed.
 */
@Composable
internal fun PinnedLineHeightText(text: String) {
    val style = LocalTextStyle.current
    val density = LocalDensity.current
    val lineHeight = if (style.lineHeight.isUnspecified) style.fontSize else style.lineHeight
    val height = with(density) { lineHeight.toDp() }
    val largeText = density.fontScale > 1.3f
    Text(
        text,
        maxLines = 1,
        // Large text keeps the full label visible instead of ellipsizing it.
        overflow = if (largeText) TextOverflow.Visible else TextOverflow.Ellipsis,
        // At large text the pinned exact height can clip Rubik's ascent/descent;
        // keep the line-box minimum but let the glyphs use their natural height.
        modifier = if (largeText) Modifier.heightIn(min = height) else Modifier.height(height),
    )
}
