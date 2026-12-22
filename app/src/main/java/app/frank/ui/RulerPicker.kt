package app.frank.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import app.frank.R
import app.frank.nutrition.parseLocalizedNumber
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

@Composable
fun RulerPicker(
    value: Double,
    onValueChange: (Double) -> Unit,
    step: Double,
    minValue: Double,
    maxValue: Double,
    modifier: Modifier = Modifier,
    tagPrefix: String? = null,
    parseValue: ((String) -> Double?)? = null,
    editValue: ((Double) -> String)? = null,
    contentDescription: String? = null,
) {
    val density = LocalDensity.current
    val spacingPx = with(density) { Dimens.rulerTickSpacing.toPx() }
    val haptics = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val locale = uiLocale()

    val stepF = step.toFloat()
    val minF = minValue.toFloat()
    val maxF = maxValue.toFloat()

    var raw by remember { mutableStateOf(value.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    // True while a settle animates the drawing from the displayed position to the
    // committed tick (a drag release, a +/− step or a typed parse). The value is
    // already committed; only the drawing catches up, and the flag stops
    // SideEffect(value) from overwriting the settle's first frame.
    var settling by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val releaseSettle = rememberDragReleaseSettle()
    val reducedMotion = rememberUpdatedState(LocalReducedMotion.current)
    var settleJob by remember { mutableStateOf<Job?>(null) }

    fun cancelSettle() {
        settleJob?.cancel()
        settleJob = null
        settling = false
    }

    /** Sweeps the drawing to a just-committed tick (a +/− step or a typed parse):
     * the value is already committed; only the drawing catches up on the same fast
     * spatial spec as a drag release, interruptible from the displayed position.
     * Reduced motion draws the target at once. */
    fun settleTo(target: Float) {
        cancelSettle()
        if (reducedMotion.value || raw == target) {
            raw = target
            return
        }
        val from = raw
        settling = true
        settleJob = scope.launch {
            releaseSettle.animate(from, target) { raw = it }
            raw = target
            settling = false
        }
    }

    var editing by rememberSaveable { mutableStateOf(false) }
    val editState = rememberTextFieldState()
    var editError by rememberSaveable { mutableStateOf(false) }
    // Out-of-range typed input: shown as a supporting line so the revert is never
    // silent. Survives the field being disposed; cleared by the next edit/step/drag.
    var rangeError by rememberSaveable { mutableStateOf(false) }
    var wasFocused by remember { mutableStateOf(false) }
    val editFocus = remember { FocusRequester() }

    SideEffect(value) {
        if (!dragging && !editing && !settling) raw = value.toFloat()
    }

    SideEffect(editing) {
        if (editing) editFocus.requestFocus()
    }

    fun snapTo(rawValue: Float): Double = snapToStep(rawValue.toDouble(), step, minValue, maxValue)

    /** Seeds the keyboard draft with [v] through the same formatting path as the
     *  committed readout, so units and precision stay consistent. */
    fun seedEditText(v: Double) {
        val text = editValue?.invoke(v) ?: formatRulerValue(v, step, locale)
        editState.setTextAndPlaceCursorAtEnd(text)
    }

    fun displayText(v: Double): String =
        editValue?.invoke(v) ?: formatRulerValue(v, step, locale)

    // Stable formatter for the readout: the labels delegate to the latest
    // editValue, so the tick labels can be remembered across drag frames without
    // freezing a unit switch.
    val latestEditValue by rememberUpdatedState(editValue)
    val readoutText: (Double) -> String = remember(step, locale) {
        { v -> latestEditValue?.invoke(v) ?: formatRulerValue(v, step, locale) }
    }

    fun stepBy(delta: Double) {
        val target = snapToStep(value + delta, step, minValue, maxValue)
        if (target == value) return
        rangeError = false
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        onValueChange(target)
        // Keep the open keyboard draft in step with the ruler: otherwise Done
        // would parse the stale text and silently revert the step.
        if (editing) {
            editError = false
            seedEditText(target)
        }
        settleTo(target.toFloat())
    }

    fun startEditing() {
        cancelSettle()
        // The field shows the committed value, so the marker matches it (and if the
        // edit is later abandoned with an invalid value, nothing else reconciles raw).
        raw = value.toFloat()
        seedEditText(value)
        editError = false
        rangeError = false
        editing = true
    }

    /** Validates and commits the typed value. Returns false (with [editError] and
     *  [rangeError] set) when the text is unparseable or outside the bounds, so the
     *  caller can keep the field focused instead of discarding the input silently. */
    fun confirmEditing(): Boolean {
        if (!editing) return true
        val rawText = editState.text.toString()
        val parsed = parseValue?.invoke(rawText) ?: parseLocalizedNumber(rawText)
        if (parsed == null || parsed < minValue || parsed > maxValue) {
            editError = true
            rangeError = true
            return false
        }
        cancelSettle()
        editing = false
        val snapped = snapToStep(parsed, step, minValue, maxValue)
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        onValueChange(snapped)
        settleTo(snapped.toFloat())
        return true
    }

    fun applyEditedText(text: String) {
        val parsed = parseValue?.invoke(text) ?: parseLocalizedNumber(text)
        if (parsed == null || parsed < minValue || parsed > maxValue) {
            // Any typed edit cancels a running settle, even one that never commits:
            // otherwise the drawing keeps rolling toward the old value while the
            // user types an unparseable or out-of-range one.
            cancelSettle()
            return
        }
        val snapped = snapToStep(parsed, step, minValue, maxValue)
        onValueChange(snapped)
        settleTo(snapped.toFloat())
    }

    val fieldLabel = contentDescription ?: stringResource(R.string.settings_field_value)
    val rangeErrorMessage = stringResource(
        R.string.ruler_invalid_range,
        displayText(minValue),
        displayText(maxValue),
    )

    // User edits are pushed to the parent as soon as they parse; the value set by
    // startEditing is skipped, and errors reset on the next edit.
    val applyEditedTextLatest by rememberUpdatedState<(String) -> Unit> { text ->
        editError = false
        rangeError = false
        applyEditedText(text)
    }
    LaunchedEffect(editState, editing) {
        if (!editing) return@LaunchedEffect
        snapshotFlow { editState.text.toString() }
            .drop(1)
            .collect { applyEditedTextLatest(it) }
    }

    val directionSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val dragState = rememberDraggableState { delta ->
        dragging = true
        val next = (raw - directionSign * delta / spacingPx * stepF).coerceIn(minF, maxF)
        val before = snapTo(raw)
        raw = next
        val after = snapTo(raw)
        if (after != before) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onValueChange(after)
        }
    }

    Column(modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.space16),
        ) {
            AppIconButton(
                onClick = { stepBy(-step) },
                enabled = value > minValue,
                modifier = tagPrefix?.let { Modifier.testTag("$it-minus") } ?: Modifier,
            ) {
                Icon(
                    ImageVector.vectorResource(R.drawable.remove),
                    contentDescription = stringResource(R.string.ruler_decrease)
                )
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                val textStyle = FrankTextStyles.tabular(MaterialTheme.typography.headlineMedium)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space4),
                ) {
                    if (editing) {
                        BasicTextField(
                            state = editState,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            textStyle = textStyle.copy(
                                color = if (editError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Done,
                            ),
                            onKeyboardAction = {
                                if (confirmEditing()) focusManager.clearFocus()
                            },
                            decorator = { innerTextField -> innerTextField() },
                            modifier = Modifier
                                .let { m -> if (tagPrefix != null) m.testTag("$tagPrefix-value") else m }
                                .semantics {
                                    this.contentDescription = fieldLabel
                                    if (editError) error(rangeErrorMessage)
                                }
                                .padding(vertical = Dimens.space8)
                                .focusRequester(editFocus)
                                .onFocusChanged { state ->
                                    if (state.isFocused) {
                                        if (!editing) startEditing()
                                    } else if (editing && wasFocused) {
                                        val valid = confirmEditing()
                                        editing = false
                                        editError = false
                                        if (!valid) {
                                            // The field is going away; keep the committed
                                            // value visible and leave the range hint up.
                                            settleTo(value.toFloat())
                                        }
                                    }
                                    wasFocused = state.isFocused
                                },
                        )
                    } else {
                        // One stable plate carries the tag, touch target and
                        // indication, so nothing moves or re-targets mid-roll;
                        // inside it the readout is progressive (RulerReadout).
                        Box(
                            modifier = Modifier
                                .let { m -> if (tagPrefix != null) m.testTag("$tagPrefix-value") else m }
                                .defaultMinSize(
                                    minWidth = Dimens.touchTarget,
                                    minHeight = Dimens.touchTarget,
                                )
                                // Clickable outside the visual padding: the whole
                                // 48dp value plate opens the keyboard, not only
                                // the glyph box. The plate is a bare target: clip
                                // its indication to the shared row shape so the
                                // ripple/hover is not a bare rectangle.
                                .clip(RowIndicationShape)
                                .clickable(role = Role.Button) { startEditing() }
                                .padding(vertical = Dimens.space8),
                        ) {
                            RulerReadout(
                                active = dragging || settling,
                                rawProvider = { raw },
                                committed = value,
                                displayText = readoutText,
                                step = step,
                                minValue = minValue,
                                textStyle = textStyle,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
            AppIconButton(
                onClick = { stepBy(step) },
                enabled = value < maxValue,
                modifier = tagPrefix?.let { Modifier.testTag("$it-plus") } ?: Modifier,
            ) {
                Icon(
                    ImageVector.vectorResource(R.drawable.add),
                    contentDescription = stringResource(R.string.ruler_increase)
                )
            }
        }
        if (rangeError) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.space4),
                modifier = Modifier.padding(top = Dimens.space4),
            ) {
                FieldErrorIcon(tint = MaterialTheme.colorScheme.error)
                Text(
                    rangeErrorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .let { m -> if (tagPrefix != null) m.testTag("$tagPrefix-error") else m },
                )
            }
        }
        Spacer(Modifier.height(Dimens.space8))
        val markerColor = MaterialTheme.colorScheme.primary
        val minorColor = MaterialTheme.colorScheme.outlineVariant
        val majorColor = MaterialTheme.colorScheme.onSurfaceVariant
        val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        val minorLength = with(density) { Dimens.rulerMinorTickLength.toPx() }
        val majorLength = with(density) { Dimens.rulerMajorTickLength.toPx() }
        val markerLength = with(density) { Dimens.rulerMarkerLength.toPx() }
        val minorStroke = with(density) { Dimens.rulerMinorStrokeWidth.toPx() }
        val majorStroke = with(density) { Dimens.rulerMajorStrokeWidth.toPx() }
        val markerStroke = with(density) { Dimens.rulerMarkerStrokeWidth.toPx() }
        val trackStroke = with(density) { Dimens.rulerTrackStrokeWidth.toPx() }
        val fadeWidth = with(density) { Dimens.rulerEdgeFadeWidth.toPx() }
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(Dimens.rulerHeight)
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    onDragStarted = {
                        // Resume from what is on screen: a settle still running is
                        // cancelled with its current visual position kept in raw.
                        cancelSettle()
                        // Do not silently abandon an invalid typed value: surface the
                        // range hint, then let the drag take over the control.
                        if (!editing || confirmEditing()) rangeError = false
                        editing = false
                        // Disposing the focused field delivers no final focus-loss
                        // callback, so the stale flag would swallow the next edit tap.
                        wasFocused = false
                    },
                    onDragStopped = { velocity ->
                        val snapped = snapTo(raw)
                        val from = raw
                        dragging = false
                        rangeError = false
                        // The committed value lands now; the drawing settles after it.
                        onValueChange(snapped)
                        if (reducedMotion.value || from == snapped.toFloat()) {
                            raw = snapped.toFloat()
                        } else {
                            settleJob?.cancel()
                            settling = true
                            // Carry the release speed into the settle so a flick reads
                            // as a flick. The drag maps a pixel delta to
                            // `-directionSign * delta / spacingPx * stepF` raw units,
                            // so the pointer velocity converts the same way. Cap it to
                            // the residual distance's plausible range: the fast spatial
                            // spring damps at 0.6, and an uncapped flick would overshoot
                            // the already-committed tick.
                            val cap = 16f * abs(snapped.toFloat() - from)
                            val initialVelocity =
                                (-directionSign * velocity / spacingPx * stepF).coerceIn(-cap, cap)
                            settleJob = scope.launch {
                                releaseSettle.animate(
                                    from,
                                    snapped.toFloat(),
                                    initialVelocity = initialVelocity,
                                ) { raw = it }
                                raw = snapped.toFloat()
                                settling = false
                            }
                        }
                    },
                )
                .let { m -> if (tagPrefix != null) m.testTag("$tagPrefix-ruler") else m }
                .semantics {
                    this.contentDescription = fieldLabel
                    // The readout the sighted user sees, so TalkBack does not
                    // announce the raw float beside a formatted value.
                    stateDescription = readoutText(value)
                    progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), minF..maxF)
                    setProgress { target ->
                        stepBy(target - value)
                        true
                    }
                }
                .drawWithCache {
                    val centerY = size.height / 2f
                    // The fade gradient depends on the width and theme colours only:
                    // built here it is rebuilt on size changes, not on every drag and
                    // settle frame like a per-draw allocation would be.
                    val fadeFraction =
                        if (size.width > 0f) (fadeWidth / size.width).coerceIn(0f, 0.5f) else 0f
                    val trackBrush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0f to trackColor.copy(alpha = 0f),
                            fadeFraction to trackColor,
                            1f - fadeFraction to trackColor,
                            1f to trackColor.copy(alpha = 0f),
                        ),
                    )
                    onDrawBehind {
                        val centerX = size.width / 2f

                        fun edgeAlpha(x: Float): Float =
                            if (fadeWidth <= 0f) 1f
                            else minOf(x / fadeWidth, (size.width - x) / fadeWidth, 1f)
                                .coerceAtLeast(0f)

                        drawLine(
                            brush = trackBrush,
                            start = Offset(0f, centerY),
                            end = Offset(size.width, centerY),
                            strokeWidth = trackStroke,
                        )

                        // Reading raw here (Draw phase), not in composition: dragging and the
                        // settle sweep write it every frame, and only the ruler needs the result.
                        val offsetPx = (raw - minF) / stepF * spacingPx
                        val firstIndex = ceil((offsetPx - centerX) / spacingPx).toInt()
                        val lastIndex = floor((offsetPx - centerX + size.width) / spacingPx).toInt()
                        for (i in firstIndex..lastIndex) {
                            val x = centerX + directionSign * (i * spacingPx - offsetPx)
                            val isMajor = i % 5 == 0
                            val length = if (isMajor) majorLength else minorLength
                            drawLine(
                                color = (if (isMajor) majorColor else minorColor)
                                    .copy(alpha = edgeAlpha(x)),
                                start = Offset(x, centerY - length),
                                end = Offset(x, centerY + length),
                                strokeWidth = if (isMajor) majorStroke else minorStroke,
                            )
                        }

                        drawLine(
                            color = markerColor,
                            start = Offset(centerX, centerY - markerLength),
                            end = Offset(centerX, centerY + markerLength),
                            strokeWidth = markerStroke,
                        )
                    }
                },
        )
    }
}

/**
 * The progressive readout (DESIGN.md §3.5 "Ruler release and steps"): while the
 * dial is active it renders the fractional position between the adjacent ticks,
 * so a drag rolls the digits with the finger and any settle — a release, a +/−
 * step, a typed parse — rolls them through the sweep: the drag-driven date
 * odometer's own contract. At rest the dial sits on the committed tick (the
 * SideEffect invariant), and the readout is the settled line — so reduced motion
 * needs no branch of its own: the dial never lingers between ticks, and a
 * finger-controlled drag is direct manipulation, not an animation. Writes are
 * never delayed: while the pair runs, the cleared node announces the committed
 * value, not the in-flight lines.
 *
 * Raw is read through [rawProvider] inside this composable only, so the drag's
 * and the settle's per-frame writes recompose the readout subtree alone, not the
 * ruler around it.
 */
@Composable
private fun RulerReadout(
    active: Boolean,
    rawProvider: () -> Float,
    committed: Double,
    displayText: (Double) -> String,
    step: Double,
    minValue: Double,
    textStyle: TextStyle,
    contentColor: Color,
) {
    val committedText = remember(committed, displayText) { displayText(committed) }
    if (!active) {
        Text(
            committedText,
            style = textStyle,
            color = contentColor,
        )
        return
    }
    val raw = rawProvider()
    val ticksFromMin = (raw - minValue.toFloat()) / step.toFloat()
    val lowerIndex = floor(ticksFromMin)
    val frac = ticksFromMin - lowerIndex
    val lower = minValue + lowerIndex * step
    val upper = minValue + (lowerIndex + 1) * step
    // Keyed on the formatter too, not the numbers alone: a unit switch replaces
    // displayText while the tick values stand still.
    val rollingText = remember(lower, displayText) { displayText(lower) }
    val settledText = remember(upper, displayText) { displayText(upper) }
    Row(
        Modifier.clearAndSetSemantics {
            text = AnnotatedString(committedText)
        },
    ) {
        RollingValueLines(
            rolling = rollingText,
            settled = settledText,
            progress = { frac },
            forward = true,
            style = textStyle.copy(color = contentColor),
        )
    }
}
