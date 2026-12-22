package app.frank.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.nutrition.formatQuantity

/**
 * Whether [progress] over a goal reads as a problem: only an exceeded *ceiling* does.
 *
 * The app tracks two kinds of goal, and they must not share one tint:
 * - **Ceilings** (calories, sugar, caffeine, sodium): the value is a limit, so blowing
 *   past it earns `NutritionSeries.over` (`error`) — the app's "limit exceeded" signal,
 *   never used for anything else.
 * - **Targets** (protein, carbs, fat, fiber, water): the value is a minimum, so passing
 *   it is success — the metric keeps its series colour and the default text colour.
 *
 * Drift *away* from a goal (weight, measurements, body zones) is a third case and is
 * `tertiary`, never `error` (DESIGN.md §3.1).
 */
internal fun excessIsProblem(progress: Float, ceiling: Boolean): Boolean = ceiling && progress > 1f

/**
 * The track behind every progress fill: the calorie ring and both bar forms.
 *
 * Not `surfaceContainerHighest`. M3 makes the trailing stop indicator mandatory when
 * the track is under 3:1 against its container, and at `surfaceContainerHighest` this
 * track is 1.11:1 on the card and 1.22:1 on the background — the condition that put a
 * 4dp marker (a square, given a butt cap) at the end of every bar.
 *
 * The spec's other remedy — a track at 3:1 — is unreachable with this series palette:
 * the light track can only darken toward the fills, and at the lightest token that
 * clears 3:1 (`outline`, 3.85:1 on the card) `carbs` drops to 1.07:1 against its own
 * track and `fiber` to 1.15:1, so the fill stops reading as progress. `outlineVariant`
 * is the compromise: the lightest role that reads as a track (1.47:1 light, 1.76:1
 * dark) while keeping every fill at least 2.8:1 clear of it.
 */
@Composable
internal fun progressTrackColor(): Color = MaterialTheme.colorScheme.outlineVariant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalorieRing(
    progress: Float,
    centerTop: String,
    centerBottom: String,
    color: Color,
    modifier: Modifier = Modifier,
    overColor: Color? = null,
    size: Dp = ProgressTokens.RingSize,
    emphasized: Boolean = false,
    contentDescription: String? = null,
    strokeWidth: Dp = ProgressTokens.RingStroke,
    /** Explicit exceeded-ceiling state. Progress alone never selects the error color. */
    isOver: Boolean = false,
    /** TalkBack state for the over-budget condition, mirroring [MacroBar]'s seam —
     *  the color flip alone must not be the only signal. */
    stateDescription: String? = null,
    centerTopStyle: TextStyle? = null,
    centerBottomStyle: TextStyle? = null,
    /** In-place data-transition hero rings fill from zero; remounts start committed. */
    enterFromZero: Boolean = false,
    /** Optional zero baseline for the rolling centre percentage. */
    centerTopEnterFrom: String? = null,
) {
    val over = isOver
    val resolvedOver = overColor ?: nutritionSeries().over
    val animatedProgress = animateDeterminateProgress(progress, enterFromZero = enterFromZero)
    val ringColor = if (over) resolvedOver else color

    val summary = contentDescription
    val state = stateDescription
    Box(
        modifier
            .size(size)
            .semantics(mergeDescendants = true) {
                if (summary != null) this.contentDescription = summary
                if (state != null) this.stateDescription = state
            },
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            progress = { animatedProgress.value },
            modifier = Modifier.fillMaxSize(),
            color = ringColor,
            trackColor = progressTrackColor(),
            strokeWidth = strokeWidth,
            // Butt for the same reason as the bars: a round cap centred on the
            // progress point paints 5dp (6.7°) past it, so the gauge read full at
            // 98% while the caption said otherwise. The flat radial cut costs
            // nothing on a closed circle, and 0dp keeps the track starting
            // exactly at the arc's end - the notch that M3's 4dp gap cut out of
            // 12 o'clock stays closed because the track runs on from the cut.
            strokeCap = StrokeCap.Butt,
            gapSize = 0.dp,
        )

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (centerTop.isNotBlank()) {
                val topStyle = centerTopStyle
                    ?: (if (emphasized) FrankTextStyles.ringValue(MaterialTheme.typography)
                    else FrankTextStyles.tabular(MaterialTheme.typography.titleMedium))
                val topColor = if (over) resolvedOver else MaterialTheme.colorScheme.onSurface
                CompositionLocalProvider(LocalContentColor provides topColor) {
                    AnimatedValueText(
                        value = centerTop,
                        style = topStyle,
                        enterFrom = centerTopEnterFrom,
                    )
                }
            }
            if (centerBottom.isNotBlank()) {
                Text(
                    centerBottom,
                    style = centerBottomStyle
                        ?: FrankTextStyles.tabular(
                            if (emphasized) MaterialTheme.typography.titleMedium
                            else MaterialTheme.typography.bodySmall
                        ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun MacroBar(
    label: String,
    valueText: String,
    caption: String,
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    stateDescription: String? = null,
    /** Secondary target phrase ("30 g"), set beside the current value in a
     *  lighter weight and muted colour so the current figure stays primary. */
    goalText: String = "",
    /** Full spoken value including the connector the visual layout omits. */
    valueDescription: String? = null,
    strong: Boolean = true,
    trailingIcon: ImageVector? = null,
    trailingIconDesc: String? = null,
    wavy: Boolean = false,
    /** True when the goal is an upper limit (calories, sugar, caffeine, sodium):
     *  exceeding it earns the `error` tint. Minimums (protein, carbs, fat, fiber,
     *  water) pass false — clearing a target is not a failure. */
    ceiling: Boolean = true,
    /** A goal-only row on an empty day has no progress to draw; hiding the empty
     *  track keeps the row from reading as "0 consumed". */
    showTrack: Boolean = true,
    /** Inner inset after the clickable target: the shared 8dp cell inset, or 24dp
     *  for a bare row that must line up with a panel's 24dp content inset. */
    horizontalPadding: Dp = Dimens.space8,
    /** In-place data-transition ladder rows fill a newly shown track from zero. */
    enterFromZero: Boolean = false,
) {
    val isOver = excessIsProblem(progress, ceiling)
    val over = nutritionSeries().over
    val state = stateDescription
    Column(
        modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                if (valueDescription != null) this.contentDescription = valueDescription
                if (state != null) this.stateDescription = state
            }
            .minimumInteractiveComponentSize()
            .clip(RowIndicationShape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = onClickLabel,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = horizontalPadding, vertical = Dimens.space8)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
            )
            Row {
                if (valueText.isNotBlank()) {
                    CompositionLocalProvider(
                        LocalContentColor provides if (isOver) over
                        else if (strong) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    ) {
                        AnimatedValueText(
                            value = valueText,
                            style = FrankTextStyles.rowValue(MaterialTheme.typography),
                            modifier = Modifier.alignByBaseline(),
                            enterFrom = if (enterFromZero) zeroedValueText(valueText) else null,
                        )
                    }
                }
                if (goalText.isNotBlank()) {
                    if (valueText.isNotBlank()) {
                        Spacer(Modifier.width(Dimens.space8))
                    }
                    Text(
                        goalText,
                        style = FrankTextStyles.tabular(MaterialTheme.typography.bodyMedium),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
            if (trailingIcon != null) {
                Spacer(Modifier.width(Dimens.space4))
                Icon(
                    trailingIcon,
                    contentDescription = trailingIconDesc,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(Dimens.iconSmall),
                )
            }
        }
        Spacer(Modifier.height(Dimens.space4))
        if (showTrack) {
            if (wavy) {
                WavyTrack(
                    targetProgress = progress,
                    color = color,
                    isOver = isOver,
                    enterFromZero = enterFromZero,
                )
            } else {
                FlatTrack(
                    targetProgress = progress,
                    color = color,
                    isOver = isOver,
                    enterFromZero = enterFromZero,
                )
            }
        }
        if (caption.isNotBlank()) {
            Spacer(Modifier.height(Dimens.space4))
            Text(
                caption, style = FrankTextStyles.tabular(MaterialTheme.typography.labelSmall),
                color = if (isOver) over else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FlatTrack(
    targetProgress: Float,
    color: Color,
    isOver: Boolean,
    modifier: Modifier = Modifier,
    animate: Boolean = true,
    enterFromZero: Boolean = false,
) {
    val over = nutritionSeries().over
    val track = progressTrackColor()
    val displayedProgress = animateDeterminateProgress(
        targetValue = targetProgress,
        animate = animate,
        enterFromZero = enterFromZero,
    )

    LinearProgressIndicator(
        progress = { displayedProgress.value },
        modifier = modifier
            .fillMaxWidth()
            .height(ProgressTokens.TrackHeight)
            .clip(CircleShape),
        color = if (isOver) over else color,
        trackColor = track,
        // Butt, and 0dp gap: the fill's edge must sit exactly on the value. A
        // round cap is centred on the progress point, so it paints half a stroke
        // past it — 2.9% of a hero macro cell (6dp cap on a ~104dp track),
        // 1.85% of the ring — and at tiny progress it draws a dot instead of a
        // sliver; the bar then reads full while the caption still says 97%.
        // Readability wins over the softer end. The pill silhouette comes from
        // the CircleShape clip above, and 0dp (not M3's 4dp) starts the track
        // exactly where the fill stops, so the two meet on one straight edge.
        strokeCap = StrokeCap.Butt,
        gapSize = 0.dp,
        // No stop indicator. It is the stray square at the end of every bar:
        // `ProgressIndicatorDefaults.drawStopIndicator` paints it as a 4dp rect
        // in the fill colour whenever the cap is not Round (drawn even at 0%
        // progress, 1dp inside the trailing edge of a 6dp track).
        drawStopIndicator = {},
    )
}

@Composable
internal fun WavyTrack(
    targetProgress: Float,
    color: Color,
    isOver: Boolean,
    modifier: Modifier = Modifier,
    animate: Boolean = true,
    enterFromZero: Boolean = false,
) {
    val over = nutritionSeries().over
    val displayedProgress = animateDeterminateProgress(
        targetValue = targetProgress,
        wavy = true,
        animate = animate,
        enterFromZero = enterFromZero,
    )
    LinearWavyProgressIndicator(
        progress = { displayedProgress.value },
        modifier = modifier.fillMaxWidth(),
        color = if (isOver) over else color,
        trackColor = progressTrackColor(),
        // Same one-pill treatment as [FlatTrack]: no 4dp gap between the wave
        // and the track, and no 4dp stop dot in the fill colour at the end.
        gapSize = 0.dp,
        stopSize = 0.dp,
    )
}

@Composable
fun MacroCell(
    label: String,
    valueText: String,
    caption: String,
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    stateDescription: String? = null,
    /** Spoken form of [caption] when the visible caption omits a connector. */
    spokenCaption: String? = null,
    showTrack: Boolean = true,
    /** See [MacroBar]: only an exceeded upper limit renders as `error`. */
    ceiling: Boolean = true,
    /** False when a new metric identity or direct edit must land without interpolation. */
    animate: Boolean = true,
    /** Inner horizontal inset: the shared 8dp cell inset, or 0dp for a cell whose
     *  box starts on the panel's content edge (the diary hero, whose hosting row's
     *  8dp arrangement keeps the cells apart). */
    horizontalPadding: Dp = Dimens.space8,
    /** Render the figure through the value odometer (DESIGN.md §3.5 "Value
     *  odometer") instead of a plain text line. */
    odometer: Boolean = false,
    /** Hero/summary cells roll their figure and fill their track from zero when
     *  an in-place data transition creates them; remounts start committed. */
    enterFromZero: Boolean = false,
) {
    val isOver = excessIsProblem(progress, ceiling)
    val over = nutritionSeries().over
    val state = stateDescription
    val valueColor = if (isOver) over else MaterialTheme.colorScheme.onSurface
    val captionStyle = FrankTextStyles.tabular(MaterialTheme.typography.labelSmall)
    val captionColor = if (isOver) over else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier
            .semantics(mergeDescendants = true) {
                val spoken = listOf(label, valueText, spokenCaption ?: caption)
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                if (spoken.isNotBlank()) this.contentDescription = spoken
                if (state != null) this.stateDescription = state
            }
            .minimumInteractiveComponentSize()
            .clip(RowIndicationShape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = onClickLabel,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = horizontalPadding, vertical = Dimens.space8),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (odometer) {
            // The odometer draws with the ambient content colour, so the value's
            // over/neutral tint rides the local instead of a text parameter.
            // Keyed on the entry request: a goal-mode cell already composed its
            // odometer for the goal, so the cell created by the first meal must
            // start a fresh roll from zero instead of counting from the goal.
            key(enterFromZero) {
                CompositionLocalProvider(LocalContentColor provides valueColor) {
                    AnimatedValueText(
                        value = valueText,
                        style = FrankTextStyles.widgetValue(MaterialTheme.typography),
                        enterFrom = if (enterFromZero) zeroedValueText(valueText) else null,
                    )
                }
            }
        } else {
            Text(
                valueText,
                style = FrankTextStyles.widgetValue(MaterialTheme.typography),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (caption.isNotBlank()) {
            // Side-by-side cells stretch to the tallest sibling (the hero and
            // analytics P/C/F rows set IntrinsicSize.Min): the spacer pins the
            // caption + track to the shared bottom line, so a caption wrapping
            // in one column cannot walk the other columns' tracks down.
            Spacer(Modifier.weight(1f))
            Text(
                caption,
                style = captionStyle,
                color = captionColor,
            )
            if (showTrack) {
                FlatTrack(
                    targetProgress = progress,
                    color = color,
                    isOver = isOver,
                    animate = animate,
                    enterFromZero = enterFromZero,
                )
            }
        }
    }
}

/**
 * The value, goal caption and track one macro cell renders: the one implementation
 * of DESIGN.md §6.1 "Empty is not zero" for the macro figures. A macro with no
 * records shows the not-recorded mark and, against a goal, its goal-only caption —
 * never a numeric zero or "0 % of goal". The diary hero and the analytics window
 * must not restate these rules.
 */
internal data class MacroCellTexts(
    val valueText: String,
    /** Secondary target phrase: "120 g" (or "Goal 120 g" when empty). */
    val caption: String,
    /** Spoken target phrase: "of 120 g" (or the goal-only caption). */
    val spokenCaption: String,
    val progress: Float,
    val showTrack: Boolean,
)

@Composable
internal fun macroCellTexts(
    value: Double,
    goal: Double?,
    /** Whether the metric recorded anything in the window (see the KDoc above). */
    recorded: Boolean,
    /** Goal mode presents today's target as the figure: the unit rides it and the
     *  caption and track are dropped, because the card already says what the
     *  numbers below it are. */
    goalMode: Boolean = false,
    /** Whether the figure carries the unit inline ("210 g", the analytics row)
     *  or stays bare ("210", the diary hero, whose caption carries the goal's
     *  unit). */
    valueWithUnit: Boolean = false,
): MacroCellTexts {
    val unit = stringResource(R.string.value_grams)
    val locale = uiLocale()
    val noValue = stringResource(R.string.nutrition_no_value)
    val spokenOfGoalTemplate = stringResource(R.string.nutrition_goal_spoken)
    val goalOnlyTemplate = stringResource(R.string.nutrition_goal_only)
    // The diary and analytics read every nutrient at whole numbers: the stored
    // value keeps its precision, the figure the user reads does not. The
    // breakdown sheet is where the true per-meal precision lives.
    fun bare(grams: Double): String = formatQuantity(grams, locale, decimals = 0)
    fun withUnit(grams: Double): String = unit.format(bare(grams))
    // A goal of zero is no goal: it never renders a "0 g" target line.
    val target = goal?.takeIf { it > 0 }
    val goalText = target?.let(::withUnit)
    val valueText = when {
        goalMode -> withUnit(value)
        !recorded -> noValue
        valueWithUnit -> withUnit(value)
        else -> bare(value)
    }
    val caption = when {
        goalMode -> ""
        !recorded -> goalText?.let { goalOnlyTemplate.format(it) } ?: ""
        goalText != null -> goalText
        else -> ""
    }
    val spokenCaption = when {
        goalMode -> ""
        !recorded -> caption
        goalText != null -> spokenOfGoalTemplate.format(goalText)
        else -> ""
    }
    return MacroCellTexts(
        valueText = valueText,
        caption = caption,
        spokenCaption = spokenCaption,
        progress = if (!goalMode && recorded && target != null) (value / target).toFloat() else 0f,
        showTrack = !goalMode && recorded,
    )
}
