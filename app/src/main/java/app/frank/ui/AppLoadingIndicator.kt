package app.frank.ui

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LoadingIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics

/** The morphing indicator ignores the animator scale (it runs on the Compose clock), so
 *  at animator scale 0 it would spin forever — the opposite of "remove animations".
 *  Freeze it instead: the determinate overload at [ReducedMotionFraction] has no
 *  animation loop, renders the same size and color, and matches the platform spinner,
 *  which also freezes at that setting. The fraction value is a project decision (not
 *  in M3); it lands the morph on a recognizable burst shape. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppLoadingIndicator(
    modifier: Modifier = Modifier,
    color: Color = LoadingIndicatorDefaults.indicatorColor,
    contentDescription: String? = null,
) {
    val labeledModifier = modifier.semantics(mergeDescendants = true) {
        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        if (contentDescription != null) this.contentDescription = contentDescription
    }
    if (LocalReducedMotion.current) {
        LoadingIndicator(
            progress = { ReducedMotionFraction },
            // The determinate branch would announce a frozen percentage; outer semantics
            // win over the component's own, so a screen reader still hears "in progress".
            modifier = labeledModifier,
            color = color,
        )
    } else {
        LoadingIndicator(modifier = labeledModifier, color = color)
    }
}

private const val ReducedMotionFraction = 0.5f
