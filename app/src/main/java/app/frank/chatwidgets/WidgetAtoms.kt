@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets
import app.frank.nutrition.GoalLimit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.style.rememberUpdatedStyleState
import androidx.compose.foundation.style.styleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import app.frank.App
import app.frank.R
import app.frank.nutrition.DailyValue
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.todayInTz
import app.frank.ui.CalorieRing
import app.frank.ui.DailyColumnsChart
import app.frank.ui.Dimens
import app.frank.ui.OneShotEntryPulse
import app.frank.ui.WidgetTokens
import app.frank.ui.FlatTrack
import app.frank.ui.FrankStyles
import app.frank.ui.FrankTextStyles
import app.frank.ui.nutritionSeries
import app.frank.ui.uiLocale
import app.frank.widgetpayload.WidgetGoals
import app.frank.widgetpayload.WidgetTotals
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min


// The in-transcript chart language lives in the chart token layer (ui/ChartTokens.kt).

@Composable
internal fun WidgetPanel(
    tag: String,
    description: String? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    /** False for cards that contain their own controls: merging would collapse a
     *  range selector into the card and hide it from TalkBack. */
    mergeSemantics: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val styleState = rememberUpdatedStyleState(interactionSource)
    Column(
        Modifier
            .fillMaxWidth()
            .testTag(tag)
            // A concise card-level summary for TalkBack. mergeDescendants collapses
            // the tile/chart children into ONE focus stop — and the merge DROPS
            // child contentDescriptions (a ring's own "X of Y kcal" summary never
            // survives), while the set contentDescription also replaces the merged
            // child text in what TalkBack announces. The description string must
            // therefore carry the card's essential values itself: widget call sites
            // fold their headline numbers into it.
            .let {
                when {
                    description == null -> it
                    mergeSemantics ->
                        it.semantics(mergeDescendants = true) { contentDescription = description }

                    else -> it.semantics { contentDescription = description }
                }
            }
            // Tap-through navigation: interactive children (selectors, expand buttons)
            // consume their own clicks first, so a panel click only fires on dead space.
            // Surface first, clickable next so the ripple paints above it, then the
            // 24dp content inset: the whole card, including its padding, is tappable.
            .clip(FrankStyles.widgetCardShape)
            .styleable(styleState, FrankStyles.widgetCard())
            .let { m ->
                if (onClick == null) {
                    m
                } else {
                    m.clickable(
                        interactionSource = interactionSource,
                        indication = ripple(),
                        role = Role.Button,
                        onClick = onClick,
                        // An action-shaped label ("Open diary"), not the card
                        // description: reusing the description makes TalkBack
                        // announce the same phrase twice.
                        onClickLabel = onClickLabel,
                    )
                }
            }
            .padding(Dimens.space24),
    ) {
        content()
    }
}

/** The widgets' shared calorie column chart: zero-baseline daily columns at
 *  card chart height, kcal and weekday labels, only the days the user logged.
 *  The two callers (summary, trends) differ in nothing but [tag] and
 *  [contentDescription]. */
@Composable
internal fun WidgetCalorieChart(
    points: List<DailyValue>,
    contentDescription: String,
    tag: String,
    entryPulse: OneShotEntryPulse? = null,
) {
    val locale = uiLocale()
    val kcalLabel = stringResource(R.string.unit_kcal)
    DailyColumnsChart(
        points = points,
        color = nutritionSeries().calories,
        height = WidgetTokens.ChartHeight,
        contentDescription = contentDescription,
        formatValue = { "${fmtInt(it, locale)} $kcalLabel" },
        // The axis stays compact: a full date setting (a year, a field order the
        // plot has no room for) belongs in the header and meta lines, not under
        // every column.
        formatDate = {
            NutritionFormats.formatDayMonth(LocalDate.ofEpochDay(it).toString(), locale)
        },
        tag = tag,
        entryPulse = entryPulse,
    )
}

/** Navigation targets for in-transcript widgets: cards are not dead ends.
 *  A plain @Immutable class, not a data class: equals/hashCode over lambdas are
 *  meaningless, and function-type properties would make every composable taking
 *  it non-skippable inside the chat list. */
@Immutable
class WidgetNav(
    /** Open the diary day; null means "today". */
    val openDiary: (String?) -> Unit = {},
    val openAnalytics: () -> Unit = {},
    val openShoppingList: () -> Unit = {},
    /** Open the body/weight screen (the Measurements route), which owns the weight chart. */
    val openMeasurements: () -> Unit = {},
) {
    companion object {
        /** One shared no-op instance so default params don't allocate per call. */
        val NoOp = WidgetNav()
    }
}

@Composable
internal fun WidgetEmpty(
    tag: String,
    text: String,
    icon: ImageVector = ImageVector.vectorResource(R.drawable.restaurant),
) {
    WidgetPanel(tag) {
        // The same card anatomy as a populated card: the panel's 24dp inset is
        // the only inset, so the empty state starts and ends on the same edges
        // as every other widget card.
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Same 72dp/24dp plate and 36dp icon as EmptyState (radiusPlate + surfaceContainer).
            Box(
                Modifier
                    .size(Dimens.emptyStatePlateSize)
                    .clip(RoundedCornerShape(Dimens.radiusPlate))
                    .background(MaterialTheme.colorScheme.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(Dimens.emptyStateIconSize),
                )
            }
            // The plate and its caption are one block: the card's section gap.
            Spacer(Modifier.height(Dimens.space8))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Today in the app's configured zone; the device zone when the graph is not up
 *  yet (previews, widget tests). Past-day cards must not offer "log now". */
@Composable
internal fun widgetToday(): String {
    val zone = remember {
        runCatching { App.graph.nutritionRepo.zone() }.getOrDefault(ZoneId.systemDefault())
    }
    return remember(zone) { todayInTz(zone) }
}

/**
 * Card header. The title owns the whole card width on its own line and the
 * meta drops below it.
 *
 * Title-first is a text-budget decision, not a style one: the title and the
 * meta used to share one row, and the meta measured first, so it took the row's
 * width before the title got any. At 320dp that left the title with a few
 * characters ("Nutrition su…", "N…", "Goal …") while long meta lines survived
 * intact. The title now never shares its row, so it cannot be starved.
 */
@Composable
internal fun WidgetHeader(
    title: String,
    meta: String? = null,
    sub: String? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (meta != null) {
            Spacer(Modifier.height(Dimens.space4))
            Text(
                meta,
                style = FrankTextStyles.widgetMeta(MaterialTheme.typography),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (sub != null) {
            Spacer(Modifier.height(Dimens.space4))
            Text(
                sub,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Caption row above a chart: the measure's name and the window's meta.
 *
 * The title measures first and keeps its intrinsic width; the meta takes what
 * is left over (a spacer pushes it to the trailing edge). A weighted title
 * would starve here instead: the meta measures first in a row and eats the
 * budget before the title gets a share.
 */
@Composable
internal fun WidgetChartHead(title: String, meta: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = Dimens.space8),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (meta != null) {
            Spacer(Modifier.weight(1f))
            Text(
                meta,
                style = FrankTextStyles.widgetMeta(MaterialTheme.typography),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
            )
        }
    }
}

/**
 * The calorie block: the ring and the value-vs-goal line.
 *
 * On a card that also carries a chart this sits above the chart — the figures
 * first, then the chart that puts them in context.
 */
@Composable
internal fun WidgetCalorieBlock(
    vals: WidgetTotals?,
    goals: WidgetGoals?,
    calLabel: String,
) {
    val calories = vals?.calories?.let {
        macroBits(it, goals?.calories, ceiling = goals?.isHardCeiling(GoalLimit.CALORIES) ?: false)
    }
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(Dimens.space8))
        if (calories != null) WidgetCalorieHead(label = calLabel, bits = calories)
    }
}

/** The macro figures, the limits and the water row: the numbers behind the
 *  calorie block. */
@Composable
internal fun WidgetMacroStrip(
    vals: WidgetTotals?,
    goals: WidgetGoals?,
) {
    val series = nutritionSeries()
    val macros = listOfNotNull(
        vals?.proteinG?.let {
            Triple(
                stringResource(R.string.nutrition_protein),
                macroBits(it, goals?.proteinG, ceiling = false),
                series.protein,
            )
        },
        vals?.carbsG?.let {
            Triple(
                stringResource(R.string.nutrition_carbs),
                macroBits(it, goals?.carbsG, ceiling = false),
                series.carbs,
            )
        },
        vals?.fatG?.let {
            Triple(
                stringResource(R.string.nutrition_fat),
                macroBits(it, goals?.fatG, ceiling = false),
                series.fat,
            )
        },
    )

    Column(Modifier.fillMaxWidth()) {
        if (macros.isNotEmpty()) {
            Spacer(Modifier.height(Dimens.space8))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.space8)) {
                macros.forEach { (label, bits, color) ->
                    val figure = floorValue(bits)
                    WidgetTile(
                        spec = WidgetTileSpec(
                            label = label,
                            value = figure.value,
                            goal = figure.goal,
                            progress = bits.frac,
                            color = color,
                            over = false,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        WidgetLimitGrid(vals = vals, goals = goals, columns = 2)
        WidgetWaterRow(vals = vals, goals = goals)
    }
}

internal fun <T> averageOrZero(days: List<T>, pick: (T) -> Double): Double =
    if (days.isEmpty()) 0.0 else days.sumOf(pick) / days.size

/**
 * A macro figure and the goal it is measured against, kept as two parts.
 *
 * They share one line in the tile ("148 160"), with the goal set smaller and
 * muted so the emphasized number keeps the tile's text budget: at 320dp a 74dp
 * tile cannot hold the pair at the tile's value size, and the pair used to
 * ellipsize to "142/…".
 */
internal data class MacroValue(val value: String, val goal: String?)

@Composable
internal fun floorValue(bits: MacroBits): MacroValue = uiLocale().let { locale ->
    if (bits.pct != null) {
        MacroValue(
            value = fmtInt(bits.value, locale),
            goal = fmtInt(bits.target ?: 0.0, locale),
        )
    } else {
        MacroValue(
            value = stringResource(R.string.value_grams, fmtInt(bits.value, locale)),
            goal = null,
        )
    }
}

internal data class WidgetTileSpec(
    val label: String,
    /** The figure itself, at the tile's emphasized value size. */
    val value: String,
    /** The goal the figure is measured against, set smaller beside the value. */
    val goal: String? = null,
    val progress: Float,
    val color: Color,
    val over: Boolean,
)

/** The smaller, muted second figure in a widget value pair (target/status). */
@Composable
internal fun widgetSecondaryStyle(): SpanStyle = SpanStyle(
    fontSize = MaterialTheme.typography.labelSmall.fontSize,
    fontWeight = FontWeight.Normal,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** One text node, two sizes: the value keeps the emphasis and the secondary
 *  figure reads as the dim target it is measured against. */
@Composable
internal fun widgetValueWithSecondary(value: String, secondary: String?): AnnotatedString {
    val secondaryStyle = widgetSecondaryStyle()
    return buildAnnotatedString {
        append(value)
        if (!secondary.isNullOrBlank()) {
            append(" ")
            withStyle(secondaryStyle) { append(secondary) }
        }
    }
}

/** Spoken pairing for a visible current/target pair that relies on hierarchy. */
@Composable
internal fun widgetValueOfGoalDescription(value: String, goal: String?): String? =
    goal?.takeIf { it.isNotBlank() }?.let {
        value + " " + stringResource(R.string.nutrition_goal_spoken, it)
    }

@Composable
internal fun WidgetTile(spec: WidgetTileSpec, modifier: Modifier = Modifier) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val description = widgetValueOfGoalDescription(spec.value, spec.goal)
    Column(modifier) {
        Text(
            spec.label,
            style = MaterialTheme.typography.labelSmall,
            color = dim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(Dimens.space4))
        Text(
            text = widgetValueWithSecondary(spec.value, spec.goal),
            style = FrankTextStyles.widgetValue(MaterialTheme.typography),
            color = if (spec.over) nutritionSeries().over else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = if (description != null) {
                Modifier.semantics { contentDescription = description }
            } else {
                Modifier
            },
        )
        Spacer(Modifier.height(Dimens.space4))
        FlatTrack(
            targetProgress = spec.progress,
            color = spec.color,
            isOver = spec.over,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * The calorie ring: the stroke only.
 *
 * Nothing is drawn inside it — no value, no unit, no share of the goal. The
 * stroke is the fraction, and the value-vs-goal line beside the ring is the
 * one place the numbers appear. The ring still announces them for TalkBack
 * through its content description, so an empty ring is not a silent one.
 */
@Composable
internal fun WidgetRing(
    progress: Float,
    color: Color,
    isOver: Boolean,
    contentDescription: String? = null,
) {
    val resolved = if (isOver) nutritionSeries().over else color
    CalorieRing(
        progress = progress,
        // An empty centre needs no change in the shared ring: a blank bottom
        // line is skipped outright and a blank top line paints nothing.
        centerTop = "",
        centerBottom = "",
        color = color,
        overColor = resolved,
        size = WidgetTokens.RingSize,
        emphasized = false,
        contentDescription = contentDescription,
        strokeWidth = WidgetTokens.RingStroke,
        isOver = isOver,
    )
}

@Composable
internal fun WeightTrack(current: Double, target: Double, modifier: Modifier = Modifier) {
    // Same accent as the diary's weight chart: weight is not a nutrient, so it does
    // not borrow a series seed, and it must not be the only card painted primary.
    val accent = MaterialTheme.colorScheme.secondary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val positions = weightMarkerPositions(current, target)
    Canvas(
        modifier.height(WidgetTokens.TrackHeight),
    ) {
        val y = size.height / 2f
        drawRoundRect(
            color = track,
            size = Size(size.width, size.height),
            cornerRadius = CornerRadius(y, y),
        )
        val xc = positions.current / 100f * size.width
        val xt = positions.target / 100f * size.width
        if (xc != xt) {
            drawLine(
                color = accent.copy(alpha = WidgetTokens.RangeAlpha),
                start = Offset(min(xc, xt), y),
                end = Offset(max(xc, xt), y),
                strokeWidth = size.height,
                cap = StrokeCap.Round,
            )
        }
        drawCircle(
            color = dim,
            radius = WidgetTokens.MarkerRadius.toPx(),
            center = Offset(xt, y),
            style = Stroke(width = WidgetTokens.MarkerBorder.toPx()),
        )
        drawCircle(
            color = accent.copy(alpha = WidgetTokens.HaloAlpha),
            radius = WidgetTokens.MarkerHalo.toPx(),
            center = Offset(xc, y),
        )
        drawCircle(
            color = accent,
            radius = WidgetTokens.MarkerRadius.toPx(),
            center = Offset(xc, y),
        )
    }
}
