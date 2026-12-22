package app.frank.nutritionui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.nutrition.CAFFEINE
import app.frank.nutrition.FIBER
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.Meal
import app.frank.nutrition.SODIUM
import app.frank.nutrition.SUGAR
import app.frank.nutrition.TargetBound
import app.frank.nutrition.boundFor
import app.frank.nutrition.dayCarries
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.isExceeded
import app.frank.ui.Dimens
import app.frank.ui.MacroBar
import app.frank.ui.VerticalDisclosure
import app.frank.ui.nutritionSeries
import app.frank.ui.screenGutter
import app.frank.ui.uiLocale

@Composable
internal fun SecondaryLadder(
    dayMeals: List<Meal>,
    totals: app.frank.nutrition.DayTotals,
    goals: app.frank.nutrition.NutritionGoals,
    onShowBreakdown: (BreakdownSpec) -> Unit,
    isToday: Boolean = true,
    /** True only for the in-place empty -> data transition. */
    enterFromZero: Boolean = false,
) {
    val series = nutritionSeries()
    val fiberHasData = dayCarries(dayMeals, FIBER)
    val sugarHasData = dayCarries(dayMeals, SUGAR)
    val caffeineHasData = dayCarries(dayMeals, CAFFEINE)
    val sodiumHasData = dayCarries(dayMeals, SODIUM)
    val breakdownLabel = stringResource(R.string.nutrition_breakdown_action)
    // Every row's figure is a whole number in the app language, like the hero's
    // nutrient cells: the true precision stays in the stored value and the
    // informational breakdown sheet.
    val locale = uiLocale()
    fun whole(v: Double) = formatQuantity(v, locale, decimals = 0)
    val fiberLabel = stringResource(R.string.nutrition_fiber)
    val sugarLabel = stringResource(R.string.nutrition_sugar)
    val caffeineLabel = stringResource(R.string.nutrition_caffeine)
    val sodiumLabel = stringResource(R.string.nutrition_sodium)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = screenGutter())
            .testTag("dashboard-secondary"),
    ) {
        // A goal-only row (no records yet) shows the target instead of a false zero:
        // "Goal 30 g", never "0 / 30 g". On TODAY the row stays visible so the tracker's
        // secondary nutrients are discoverable before the first meal; an empty PAST day
        // borrows nothing from today's goals (the same rule the energy panel follows).
        // Each row is conditional, so it unfolds (DESIGN.md §3.5 "Disclosures")
        // instead of popping the rows below it out of place.
        VerticalDisclosure(visible = fiberHasData || (isToday && goals.dailyFiberG != null)) {
            val fiberSpec = remember(dayMeals, series, fiberLabel) {
                metricBreakdown(fiberLabel, dayMeals, accent = series.fiber) { it.fiberG }
            }
            MacroBarRow(
                label = fiberLabel,
                value = totals.fiberG,
                goal = goals.dailyFiberG,
                hasData = fiberHasData,
                color = series.fiber,
                bareRes = R.string.value_grams,
                fmt = ::whole,
                onClick = if (fiberHasData) ({ onShowBreakdown(fiberSpec) }) else null,
                onClickLabel = breakdownLabel,
                stateDescription = if (fiberHasData && goals.dailyFiberG != null && totals.fiberG >= goals.dailyFiberG) {
                    // Fiber is a minimum: passing it is the win, not "over goal".
                    stringResource(R.string.nutrition_goal_met_state)
                } else null,
                // Fiber is a minimum: clearing it is the win, not a failure.
                bound = TargetBound.FLOOR,
                flagExcess = false,
                enterFromZero = enterFromZero,
            )
        }
        VerticalDisclosure(visible = sugarHasData || (isToday && goals.dailySugarG != null)) {
            val sugarSpec = remember(dayMeals, series, sugarLabel) {
                metricBreakdown(sugarLabel, dayMeals, accent = series.sugar) { it.sugarG }
            }
            MacroBarRow(
                label = sugarLabel,
                value = totals.sugarG,
                goal = goals.dailySugarG,
                hasData = sugarHasData,
                color = series.sugar,
                bareRes = R.string.value_grams,
                fmt = ::whole,
                onClick = if (sugarHasData) ({ onShowBreakdown(sugarSpec) }) else null,
                onClickLabel = breakdownLabel,
                stateDescription = if (
                    sugarHasData && goals.isExceeded(GoalLimit.SUGAR, totals.sugarG)
                ) {
                    stringResource(R.string.nutrition_over_limit_state)
                } else null,
                bound = goals.boundFor(GoalLimit.SUGAR),
                flagExcess = goals.isHardCeiling(GoalLimit.SUGAR),
                enterFromZero = enterFromZero,
            )
        }
        VerticalDisclosure(visible = sodiumHasData || (isToday && goals.dailySodiumMg != null)) {
            val sodiumSpec = remember(dayMeals, series, sodiumLabel) {
                metricBreakdown(
                    sodiumLabel,
                    dayMeals,
                    R.string.value_mg,
                    decimals = 0,
                    accent = series.sodium,
                ) { it.sodiumMg }
            }
            MacroBarRow(
                label = sodiumLabel,
                value = totals.sodiumMg,
                goal = goals.dailySodiumMg,
                hasData = sodiumHasData,
                color = series.sodium,
                bareRes = R.string.value_mg,
                fmt = ::whole,
                onClick = if (sodiumHasData) ({ onShowBreakdown(sodiumSpec) }) else null,
                onClickLabel = breakdownLabel,
                stateDescription = if (
                    sodiumHasData && goals.isExceeded(GoalLimit.SODIUM, totals.sodiumMg)
                ) {
                    stringResource(R.string.nutrition_over_limit_state)
                } else null,
                bound = goals.boundFor(GoalLimit.SODIUM),
                flagExcess = goals.isHardCeiling(GoalLimit.SODIUM),
                enterFromZero = enterFromZero,
            )
        }
        // Caffeine closes the ladder: it rides on drinks rather than food, so it
        // reads as the last, most optional line of the food-derived nutrients.
        VerticalDisclosure(visible = caffeineHasData || (isToday && goals.dailyCaffeineMg != null)) {
            val caffeineSpec = remember(dayMeals, series, caffeineLabel) {
                metricBreakdown(
                    caffeineLabel,
                    dayMeals,
                    R.string.value_mg,
                    decimals = 0,
                    accent = series.caffeine,
                ) { it.caffeineMg }
            }
            MacroBarRow(
                label = caffeineLabel,
                value = totals.caffeineMg,
                goal = goals.dailyCaffeineMg,
                hasData = caffeineHasData,
                color = series.caffeine,
                bareRes = R.string.value_mg,
                fmt = ::whole,
                onClick = if (caffeineHasData) ({ onShowBreakdown(caffeineSpec) }) else null,
                onClickLabel = breakdownLabel,
                stateDescription = if (
                    caffeineHasData && goals.isExceeded(GoalLimit.CAFFEINE, totals.caffeineMg)
                ) {
                    stringResource(R.string.nutrition_over_limit_state)
                } else null,
                bound = goals.boundFor(GoalLimit.CAFFEINE),
                flagExcess = goals.isHardCeiling(GoalLimit.CAFFEINE),
                enterFromZero = enterFromZero,
            )
        }
    }
}

/**
 * The water row shared by the diary (above the food-nutrient ladder) and the
 * health hub's line under its hero panel: label, ml value and the wavy goal
 * track. Unlike the quiet nutrient rows it is an *action* — the whole row opens
 * the amount sheet, no separate one-tap plus — and it wears the action
 * affordances permanently: a trailing plus and a wavy track that stays visible
 * even at zero, so the row never masquerades as a stat.
 */
@Composable
internal fun WaterLadderRow(
    waterMl: Int,
    goalMl: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enterFromZero: Boolean = false,
) {
    // Millilitres are whole; the row follows the same display formatter as the
    // nutrient rows above it.
    val locale = uiLocale()
    MacroBarRow(
        modifier = modifier,
        label = stringResource(R.string.nutrition_water),
        value = waterMl.toDouble(),
        goal = goalMl?.toDouble(),
        hasData = waterMl > 0,
        color = nutritionSeries().water,
        bareRes = R.string.value_ml,
        fmt = { formatQuantity(it, locale, decimals = 0) },
        onClick = onClick,
        onClickLabel = stringResource(R.string.nutrition_water_add),
        stateDescription = if (waterMl > 0 && goalMl != null && waterMl >= goalMl) {
            // Hydration is a minimum too: passing it is the win.
            stringResource(R.string.nutrition_goal_met_state)
        } else null,
        wavy = true,
        // Hydration is a minimum too.
        bound = TargetBound.FLOOR,
        flagExcess = false,
        // The wavy track is the row's action affordance, so it stays visible at
        // zero instead of leaving a bare label (the row must not read as a stat).
        showTrackWhenEmpty = true,
        trailingIcon = ImageVector.vectorResource(R.drawable.add),
        enterFromZero = enterFromZero,
    )
}

/** The goal value the ladder actually renders: a floor needs a positive target,
 *  a ceiling accepts 0 ("Up to 0 g"). Shared with the diary's empty-state gate so
 *  a goal that draws nothing cannot hide the empty state. */
internal fun visibleGoal(goal: Double?, bound: TargetBound): Double? =
    goal?.takeIf { it > 0 || (bound == TargetBound.CEILING && it == 0.0) }

@Composable
private fun MacroBarRow(
    label: String,
    value: Double,
    goal: Double?,
    color: Color,
    bareRes: Int,
    fmt: (Double) -> String,
    stateDescription: String?,
    onClick: (() -> Unit)?,
    /** Whether passing the value is highlighted (colour, over state). This is the
     *  user's excess-highlight choice, independent of the goal's direction. */
    flagExcess: Boolean,
    modifier: Modifier = Modifier,
    hasData: Boolean = true,
    onClickLabel: String? = null,
    wavy: Boolean = false,
    /** How the goal is read: a floor reads "Goal 30 g", a ceiling "Up to 30 g".
     *  Sugar, caffeine and sodium are always ceilings ([boundFor]). */
    bound: TargetBound = TargetBound.CEILING,
    trailingIcon: ImageVector? = null,
    /** True when the track is an action affordance (water) and must show at zero. */
    showTrackWhenEmpty: Boolean = false,
    enterFromZero: Boolean = false,
) {
    val spokenOfGoalTemplate = stringResource(R.string.nutrition_goal_spoken)
    val bareTemplate = stringResource(bareRes)
    val goalOnlyTemplate = stringResource(
        if (bound == TargetBound.CEILING) R.string.nutrition_limit_only
        else R.string.nutrition_goal_only
    )
    val noValue = stringResource(R.string.nutrition_no_value)
    val activeGoal = visibleGoal(goal, bound)
    val goalWithUnit = activeGoal?.let { bareTemplate.format(fmt(it)) }
    val goalText = goalWithUnit?.let { if (hasData) it else goalOnlyTemplate.format(it) }.orEmpty()
    // The current figure leads; the target sits beside it as a lighter phrase.
    // A goal-only row has no current value, and an empty row with no goal is a
    // muted mark, never a numeric zero (DESIGN.md §6.1).
    val valueText = when {
        !hasData -> if (activeGoal != null) "" else noValue
        activeGoal != null -> fmt(value)
        else -> bareTemplate.format(fmt(value))
    }
    val spokenGoal = goalWithUnit?.let {
        if (hasData) spokenOfGoalTemplate.format(it) else goalOnlyTemplate.format(it)
    }.orEmpty()
    val valueDescription = listOf(label, valueText, spokenGoal)
        .filter { it.isNotBlank() }
        .joinToString(" ")
    val progress = when {
        !hasData || activeGoal == null -> 0.0
        activeGoal > 0.0 -> value / activeGoal
        // MacroBar's greater-than-one contract covers a positive value over a zero ceiling.
        bound == TargetBound.CEILING && value > 0.0 -> 2.0
        else -> 0.0
    }
    MacroBar(
        modifier = modifier,
        label = label,
        valueText = valueText,
        goalText = goalText,
        valueDescription = valueDescription,
        caption = "",
        progress = progress.toFloat(),
        color = color,
        onClick = onClick,
        onClickLabel = onClickLabel,
        stateDescription = stateDescription,
        strong = hasData,
        wavy = wavy,
        ceiling = flagExcess,
        showTrack = activeGoal != null && (hasData || showTrackWhenEmpty),
        trailingIcon = trailingIcon,
        // The bare ladder sits on the day panel's 24dp content inset, so its
        // labels and track ends line up with the panel above it.
        horizontalPadding = Dimens.space24,
        // A row's track appears with its first record in place: fill it from
        // zero instead of spawning at its committed value; a remounted screen
        // stays committed.
        enterFromZero = enterFromZero,
    )
}


