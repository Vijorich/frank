package app.frank.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import kotlin.math.roundToInt

/**
 * Selection check reveal (DESIGN.md §3.5 "Selection check"): a check drawn
 * by user-caused selection scales in on the fast spatial token and fades in
 * on the effects token; deselection reverses. Reduced motion swaps in place.
 */
@Composable
internal fun CheckReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reducedMotion = LocalReducedMotion.current
    val scheme = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reducedMotion) {
            EnterTransition.None
        } else {
            scaleIn(animationSpec = scheme.fastSpatialSpec()) +
                fadeIn(animationSpec = scheme.fastEffectsSpec())
        },
        exit = if (reducedMotion) {
            ExitTransition.None
        } else {
            scaleOut(animationSpec = scheme.fastSpatialSpec()) +
                fadeOut(animationSpec = scheme.fastEffectsSpec())
        },
    ) {
        content()
    }
}

/**
 * Selection emphasis with a static slot (DESIGN.md §3.5 "Selection emphasis"):
 * the label reserves the emphasized (selected) weight's measured bounds, so
 * the animated weight never resizes the label and never reflows a sibling - a chip
 * that hugs its label keeps one width across selection, and a width-filled
 * picker row keeps one height when the weight bump rewraps its text. The
 * weight itself animates one emphasis step (the M3 selection rule behind
 * [FrankTextStyles.selectionEmphasis]) through the bundled Rubik variable font's
 * `wght` axis inside the reserved slot, using cached quantized single-weight
 * families; the probe stays on the emphasized static style so the slot equals
 * the emphasized bounds. Reduced motion snaps the weight to the target.
 *
 * The probe measures the emphasized layout in the layout pass, under the same
 * bounds the live label receives (not remembered across frames), so density,
 * font-scale and font-family changes all re-probe; the text measurer's own
 * cache keeps repeated passes cheap. The live label is placed start-top: the
 * slot's tail clearance reads as the row's own, and nothing translates
 * mid-selection.
 *
 * [reserveWidth] covers the two parent regimes. A chip that hugs its label
 * (the default) reserves the emphasized advance too, so its own width never
 * changes on selection. A parent that packs its children by their hug width
 * (FlowRow rows) or fixes the label's width itself passes false: an inflated
 * hug width there reclassifies the parent's packing (the metrics picker's
 * tiles stopped sharing rows), and the label's own width is the parent's
 * contract anyway - only the wrap count (the height) must stay static.
 */
@Composable
internal fun SelectionEmphasisText(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    maxLines: Int = 1,
    softWrap: Boolean = false,
    overflow: TextOverflow = TextOverflow.Visible,
    reserveWidth: Boolean = true,
) {
    val measurer = rememberTextMeasurer()
    val emphasized = FrankTextStyles.selectionEmphasis(true, style)
    val baseWeight = (style.fontWeight ?: FontWeight.Normal).weight
    val targetWeight = selectionEmphasisWeight(baseWeight, selected)
    val animatedWeight = remember { Animatable(targetWeight.toFloat()) }
    val reducedMotion = LocalReducedMotion.current
    val weightSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(targetWeight, reducedMotion) {
        if (reducedMotion) {
            animatedWeight.snapTo(targetWeight.toFloat())
        } else {
            animatedWeight.animateTo(
                targetValue = targetWeight.toFloat(),
                animationSpec = weightSpec,
            )
        }
    }
    val liveWeight by remember(baseWeight, targetWeight) {
        derivedStateOf {
            quantizeSelectionWeight(animatedWeight.value, baseWeight, targetWeight)
        }
    }
    Layout(
        content = {
            Text(
                text = text,
                style = FrankTextStyles.selectionEmphasisWeight(liveWeight, style),
                maxLines = maxLines,
                softWrap = softWrap,
                overflow = overflow,
            )
        },
        modifier = modifier,
    ) { label, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val probe = measurer.measure(
            text = text,
            style = emphasized,
            constraints = loose,
            softWrap = softWrap,
            maxLines = maxLines,
            overflow = overflow,
        )
        val live = label.single().measure(loose)
        val width = (if (reserveWidth) maxOf(probe.size.width, live.width) else live.width)
            .coerceAtLeast(constraints.minWidth)
            .coerceAtMost(constraints.maxWidth)
        val height = maxOf(probe.size.height, live.height)
            .coerceAtLeast(constraints.minHeight)
            .coerceAtMost(constraints.maxHeight)
        layout(width, height) {
            live.place(0, 0)
        }
    }
}

private fun quantizeSelectionWeight(value: Float, base: Int, target: Int): Int {
    val low = minOf(base, target)
    val high = maxOf(base, target)
    val step = SelectionEmphasisWeightStep
    val quantized = (value / step).roundToInt() * step
    return quantized.coerceIn(low, high)
}
