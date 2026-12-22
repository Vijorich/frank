package app.frank.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow

/**
 * Value odometer (DESIGN.md §3.5 "Value odometer"): a committed value's text
 * rolls when it changes — equal-length strings exchange only the changed
 * characters inside fixed-height clipped cells, while a length change rolls
 * the whole line as one cell. An increase rolls the old line down and the
 * new one in from above (the date odometer's forward orientation); a
 * decrease reverses. Semantics announce the target immediately (writes are
 * never delayed) and first composition starts committed unless a caller
 * supplies an [enterFrom] baseline for an in-place empty -> data transition:
 * hero and summary figures pass their zero (or zero-count) line so the newly
 * created value rolls in from zero, while a screen remounted by navigation
 * (including the shared-element energy hero) starts committed. Callers pass a
 * tabular style (`FrankTextStyles.tabular`) so
 * per-character cells hold their advance. An optional [contentDescription]
 * rides the odometer's own semantics node, so a host that merges nothing (the
 * Diary panel is not clickable) still exposes exactly one TalkBack target
 * announcing the full value; the raw value alone stays the target without
 * one. Reduced motion renders the target in place.
 *
 * [onRollStart] is a test seam, not part of the visual contract: it fires once
 * per roll with the pair actually being rolled (`from` is the settled line the
 * new target replaces, `to` is the committed target). A value conflated while a
 * roll is in flight produces no call of its own, so a test can pin that the next
 * roll retargets from the settled intermediate and never replays a skipped
 * target.
 */
@Composable
internal fun AnimatedValueText(
    value: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    /** First-appearance baseline (e.g. the zero line): one roll starts at this
     *  line on first composition. `null` starts committed at [value]. */
    enterFrom: String? = null,
    onRollStart: ((from: String, to: String) -> Unit)? = null,
) {
    if (LocalReducedMotion.current) {
        Text(
            text = value,
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = if (contentDescription == null) {
                modifier
            } else {
                modifier.semantics { this.contentDescription = contentDescription }
            },
        )
        return
    }
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val initialFrom = remember { enterFrom?.takeIf { it != value } }
    var settled by remember { mutableStateOf(value) }
    var rolling by remember { mutableStateOf(initialFrom ?: value) }
    var forward by remember { mutableStateOf(initialFrom?.let { rollsForward(it, value) } ?: true) }
    val progress = remember { Animatable(if (initialFrom != null) 0f else 1f) }
    // One collector for this composable's lifetime: snapshotFlow conflates a value
    // that arrives mid-roll, so it is applied after the current roll settles. A
    // rapid commit therefore never snaps the digits back to zero and replays the
    // previous target. Keyed on Unit on purpose: keying on the spec would cancel a
    // mid-roll animateTo on a scheme change, and the restarted collector's first
    // emission equals `settled`, freezing the digits partway until the next
    // commit. The spec rides rememberUpdatedState instead, so a scheme swap (no
    // reachable path today — Theme.kt forwards one scheme) retargets the live roll.
    val latestValue by rememberUpdatedState(value)
    val latestSpec by rememberUpdatedState(spec)
    val latestOnRollStart by rememberUpdatedState(onRollStart)
    LaunchedEffect(Unit) {
        if (initialFrom != null) {
            latestOnRollStart?.invoke(initialFrom, value)
            progress.animateTo(1f, latestSpec)
        }
        snapshotFlow { latestValue }.collect { target ->
            if (target == settled) return@collect
            forward = rollsForward(settled, target)
            rolling = settled
            settled = target
            progress.snapTo(0f)
            latestOnRollStart?.invoke(rolling, target)
            progress.animateTo(1f, latestSpec)
        }
    }
    val measuredLayout = remember { LayoutResultHolder() }
    Row(
        modifier.clearAndSetSemantics {
            // Writes are never delayed: the announced value is the committed target,
            // not the in-flight visual pair.
            text = AnnotatedString(value)
            contentDescription?.let { this.contentDescription = it }
            getTextLayoutResult { results ->
                val layout = measuredLayout.value ?: return@getTextLayoutResult false
                results.add(layout)
                true
            }
        },
    ) {
        RollingValueLines(
            rolling = rolling,
            settled = settled,
            progress = { progress.value },
            forward = forward,
            style = style,
        )
        // Off-tree zero-alpha twin: it lays out the committed string only to keep
        // the real text-layout action on the semantics node above, without
        // affecting the roll's measured size.
        Text(
            text = value,
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { measuredLayout.value = it },
            modifier = Modifier
                .clearAndSetSemantics {}
                .graphicsLayer { alpha = 0f }
                .layout { measurable, constraints ->
                    measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    layout(0, 0) {}
                },
        )
    }
}

/** Non-snapshot holder for the twin Text's layout result read by the semantics action. */
private class LayoutResultHolder {
    var value: TextLayoutResult? = null
}

/**
 * The roll pair every driver renders (the commit-driven [AnimatedValueText] and
 * the ruler's progressive readout): equal-length lines exchange only the changed
 * characters inside fixed-height clipped cells, while a length change rolls the
 * whole line as one cell. The drivers stay separate contracts; the drawing
 * cannot drift because this is the only renderer.
 */
@Composable
internal fun RollingValueLines(
    rolling: String,
    settled: String,
    progress: () -> Float,
    forward: Boolean,
    style: TextStyle,
) {
    if (rolling.length == settled.length) {
        settled.forEachIndexed { index, char ->
            RollingTextCell(
                from = rolling[index].toString(),
                to = char.toString(),
                progress = progress,
                forward = forward,
                style = style,
            )
        }
    } else {
        // A length change cannot pair characters cell by cell, so the
        // whole line rolls as one cell — the date odometer's own fallback.
        RollingTextCell(
            from = rolling,
            to = settled,
            progress = progress,
            forward = forward,
            style = style,
        )
    }
}

/**
 * Old line out, new line in, inside one fixed-height clipped cell. Shared by the
 * commit-driven [AnimatedValueText] and the drag-driven date odometer so the two
 * rows cannot draw their roll differently.
 */
@Composable
internal fun RollingTextCell(
    from: String,
    to: String,
    progress: () -> Float,
    forward: Boolean,
    style: TextStyle,
) {
    if (from == to) {
        Text(
            text = from,
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }
    val lineHeightPx = with(LocalDensity.current) { style.lineHeight.toPx() }
    val direction = if (forward) 1f else -1f
    Box(Modifier.clipToBounds()) {
        Text(
            text = from,
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer {
                translationY = lineHeightPx * direction * progress()
            },
        )
        Text(
            text = to,
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer {
                translationY = lineHeightPx * direction * (progress() - 1f)
            },
        )
    }
}

/** Replaces every digit with the script's zero while keeping punctuation,
 *  signs and units in place, so a caller can derive a same-shape entry line
 *  ("12%" -> "00%", "120" -> "000") without hard-coding ASCII digits. */
internal fun zeroedValueText(text: String): String = buildString(text.length) {
    for (c in text) {
        val digit = if (c.isDigit()) Character.digit(c, 10) else -1
        append(if (digit >= 0) (c.code - digit).toChar() else c)
    }
}

/** Forward (increase) orientation: compare the digits, and fall back to
 *  forward when either side is not a number. Digits are read through
 *  [Character.digit] so a locale with non-ASCII numerals still compares. */
private fun rollsForward(from: String, to: String): Boolean {
    val fromValue = digitsOf(from) ?: return true
    val toValue = digitsOf(to) ?: return true
    return toValue >= fromValue
}

private fun digitsOf(text: String): Long? {
    val digits = text.filter { it.isDigit() }
    if (digits.isEmpty()) return null
    var value = 0L
    for (c in digits) {
        val d = Character.digit(c, 10)
        if (d < 0) return null
        value = value * 10 + d
    }
    return value
}
