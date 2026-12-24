package app.frank.ui

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

/** Test tag of the full-screen cold-start overlay. */
internal const val FrankSplashTestTag = "frankSplash"

/** The launcher icon's 108-unit canvas drawn at 240dp, so the 65-unit mark is
 *  144dp across, matching the adaptive-icon geometry the platform splash uses. */
private val MarkBoxSize = 240.dp
private const val MarkViewBox = 108f

/** The v6 "forest refined" leaf paths, copied from `ic_launcher_foreground.xml`. */
private const val LeafLowPath =
    "M 51.1 64.958 L 51.1 83.39 A 2.6 2.6 0 0 1 48.022 85.945 A 32.5 32.5 0 0 1 21.771 49.814 " +
        "A 2.6 2.6 0 0 1 25.152 47.676 L 42.682 53.372 A 1.2 1.2 0 0 1 43.51 54.46 " +
        "A 10.5 10.5 0 0 0 50.321 63.834 A 1.2 1.2 0 0 1 51.1 64.958 Z"
private const val LeafUpPath =
    "M 44.474 47.856 L 26.945 42.16 A 2.6 2.6 0 0 1 25.465 38.443 A 32.5 32.5 0 0 1 48.022 22.055 " +
        "A 2.6 2.6 0 0 1 51.1 24.61 L 51.1 43.042 A 1.2 1.2 0 0 1 50.321 44.166 " +
        "A 10.5 10.5 0 0 0 45.784 47.462 A 1.2 1.2 0 0 1 44.474 47.856 Z"
private const val LeafRightPath =
    "M 56.9 43.042 L 56.9 24.61 A 2.6 2.6 0 0 1 59.978 22.055 A 32.5 32.5 0 0 1 59.978 85.945 " +
        "A 2.6 2.6 0 0 1 56.9 83.39 L 56.9 64.958 A 1.2 1.2 0 0 1 57.679 63.834 " +
        "A 10.5 10.5 0 0 0 57.679 44.166 A 1.2 1.2 0 0 1 56.9 43.042 Z"

/** One leaf of the mark: [glowCenter] and [glowRadius] are in the 108-unit
 *  viewBox; [delayMs] orders the sweep (green first, then lime, then cream). */
private class SplashLeaf(
    val pathData: String,
    val color: Color,
    val glowCenter: Offset,
    val glowRadius: Float,
    val glowPeak: Float,
    val delayMs: Float,
)

/** Paint order: lime, cream, then the big green right leaf on top. */
private val SplashLeaves = listOf(
    SplashLeaf(
        pathData = LeafLowPath,
        color = SplashPalette.leafLime,
        glowCenter = Offset(44f, 67.5f),
        glowRadius = 30f,
        glowPeak = 0.55f,
        delayMs = SplashMotion.LeafFirstDelayMs + SplashMotion.LeafStaggerMs,
    ),
    SplashLeaf(
        pathData = LeafUpPath,
        color = SplashPalette.leafCream,
        glowCenter = Offset(38f, 36f),
        glowRadius = 28f,
        glowPeak = 0.48f,
        delayMs = SplashMotion.LeafFirstDelayMs + SplashMotion.LeafStaggerMs * 2,
    ),
    SplashLeaf(
        pathData = LeafRightPath,
        color = SplashPalette.leafGreen,
        glowCenter = Offset(73f, 54f),
        glowRadius = 34f,
        glowPeak = 0.62f,
        delayMs = SplashMotion.LeafFirstDelayMs,
    ),
)

/**
 * Cold-start splash overlay ("Forest unfurl"). Runs the leaf sweep once on the
 * first frame, holds the settled mark until [ready], then opens a surface-
 * coloured bloom from the mark's centre and fades to the ready screen. Under
 * reduced motion the mark is settled from the start and the exit is a cut.
 *
 * Sits above the app's startup gate; [onDismissed] fires when the overlay has
 * finished and should be removed by the caller.
 */
@Composable
fun FrankSplash(
    ready: Boolean,
    onDismissed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = LocalReducedMotion.current
    var entryElapsedMs by remember {
        mutableFloatStateOf(if (reducedMotion) SplashMotion.EntryTotalMs else 0f)
    }
    var exitElapsedMs by remember { mutableFloatStateOf(0f) }
    var exiting by remember { mutableStateOf(false) }
    val currentOnDismissed by rememberUpdatedState(onDismissed)

    // Entry: one pass of the leaf timeline on the composition frame clock.
    LaunchedEffect(reducedMotion) {
        if (reducedMotion) {
            entryElapsedMs = SplashMotion.EntryTotalMs
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        while (entryElapsedMs < SplashMotion.EntryTotalMs) {
            val now = withFrameNanos { it }
            entryElapsedMs = (((now - start) / 1_000_000f).coerceAtMost(SplashMotion.EntryTotalMs))
        }
    }

    val entryDone = reducedMotion || entryElapsedMs >= SplashMotion.EntryTotalMs

    // Exit: starts as soon as the entry finished and startup resolved.
    LaunchedEffect(entryDone, ready, reducedMotion) {
        if (!entryDone || !ready || exiting) return@LaunchedEffect
        if (reducedMotion) {
            currentOnDismissed()
            return@LaunchedEffect
        }
        exiting = true
        val start = withFrameNanos { it }
        while (exitElapsedMs < SplashMotion.ExitTotalMs) {
            val now = withFrameNanos { it }
            exitElapsedMs = ((now - start) / 1_000_000f).coerceAtMost(SplashMotion.ExitTotalMs)
        }
        currentOnDismissed()
    }

    val surfaceColor = MaterialTheme.colorScheme.background
    val markAlpha = if (!exiting) {
        1f
    } else {
        1f - (exitElapsedMs / SplashMotion.MarkFadeOutMs).coerceIn(0f, 1f)
    }
    val overlayAlpha = if (!exiting) {
        1f
    } else {
        1f - ((exitElapsedMs - SplashMotion.ExitFadeStartMs) / SplashMotion.FadeMs).coerceIn(0f, 1f)
    }

    // The dark field wants light system-bar icons; hand the bars back to the
    // theme as soon as the exit bloom starts uncovering the app.
    if (!exiting) SystemBarIconAppearance(lightIcons = true)

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag(FrankSplashTestTag)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            }
            .graphicsLayer { alpha = overlayAlpha },
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawForestGround()
            if (exiting) {
                val bloom = SplashMotion.BloomEase.transform(
                    ((exitElapsedMs - SplashMotion.BloomDelayMs) / SplashMotion.BloomMs)
                        .coerceIn(0f, 1f)
                )
                if (bloom > 0f) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val radius = hypot(size.width / 2f, size.height / 2f) * 1.01f * bloom
                    drawCircle(color = surfaceColor, radius = radius, center = center)
                }
            }
        }
        SplashMark(
            elapsedMs = entryElapsedMs,
            markAlpha = markAlpha,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

/** The deep-forest field: matching ellipses to the demo's `radial-gradient(
 *  100% 72% at 50% 36%, lift, forest 46%, deep)`. Drawn as a circle scaled in
 *  Y around the gradient centre so the falloff is elliptical. */
private fun DrawScope.drawForestGround() {
    val radiusX = size.width
    val radiusY = size.height * 0.72f
    if (radiusX <= 0f || radiusY <= 0f) return
    val center = Offset(size.width * 0.5f, size.height * 0.36f)
    scale(scaleX = 1f, scaleY = radiusY / radiusX, pivot = center) {
        drawCircle(
            brush = Brush.radialGradient(
                0f to SplashPalette.groundCenter,
                0.46f to SplashPalette.ground,
                1f to SplashPalette.groundEdge,
                center = center,
                radius = radiusX,
            ),
            radius = radiusX,
            center = center,
        )
    }
}

@Composable
private fun SplashMark(elapsedMs: Float, markAlpha: Float, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(MarkBoxSize)) {
        SplashLeaves.forEach { leaf ->
            SplashLeafLayer(
                leaf = leaf,
                elapsedMs = elapsedMs,
                markAlpha = markAlpha,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/** One leaf on its own layer: rotation sweeps it from -120deg into its seat,
 *  alpha and blur resolve over the sweep; after landing its glow fades out. */
@Composable
private fun SplashLeafLayer(
    leaf: SplashLeaf,
    elapsedMs: Float,
    markAlpha: Float,
    modifier: Modifier = Modifier,
) {
    val path: Path = remember(leaf.pathData) {
        PathParser().parsePathString(leaf.pathData).toPath()
    }
    val local = ((elapsedMs - leaf.delayMs) / SplashMotion.LeafMs).coerceIn(0f, 1f)
    val land = SplashMotion.LeafLandFraction
    val rotation: Float
    val alpha: Float
    val blurUnits: Float
    val glow: Float
    if (local <= land) {
        val sweep = SplashMotion.LeafEase.transform(local / land)
        rotation = -SplashMotion.LeafAngleDegrees * (1f - sweep)
        alpha = sweep
        blurUnits = SplashMotion.LeafMaxBlurUnits * (1f - sweep)
        glow = leaf.glowPeak * sweep
    } else {
        val decay = SplashMotion.GlowDecayEase.transform((local - land) / (1f - land))
        rotation = 0f
        alpha = 1f
        blurUnits = 0f
        glow = leaf.glowPeak * (1f - decay)
    }
    val boxPx = with(LocalDensity.current) { MarkBoxSize.toPx() }
    val blurPx = blurUnits * boxPx / MarkViewBox

    Box(
        modifier = modifier.graphicsLayer {
            rotationZ = rotation
            this.alpha = alpha * markAlpha
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurPx > 0.05f) {
                renderEffect = BlurEffect(blurPx, blurPx, TileMode.Decal)
            } else {
                renderEffect = null
            }
        },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val unit = size.minDimension / MarkViewBox
            if (glow > 0.001f) {
                val glowCenter = Offset(leaf.glowCenter.x * unit, leaf.glowCenter.y * unit)
                val glowRadius = leaf.glowRadius * unit
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to leaf.color.copy(alpha = glow),
                        0.45f to leaf.color.copy(alpha = glow * 0.55f),
                        1f to leaf.color.copy(alpha = 0f),
                        center = glowCenter,
                        radius = glowRadius,
                    ),
                    radius = glowRadius,
                    center = glowCenter,
                )
            }
            scale(scaleX = unit, scaleY = unit, pivot = Offset.Zero) {
                drawPath(path = path, color = leaf.color)
            }
        }
    }
}
