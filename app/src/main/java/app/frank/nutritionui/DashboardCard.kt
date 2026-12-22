package app.frank.nutritionui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.nav.energyHeroElement
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.Meal
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.TargetBound
import app.frank.nutrition.exceedingTarget
import app.frank.nutrition.nutrientPresence
import app.frank.ui.AnimatedValueText
import app.frank.ui.CalorieRing
import app.frank.ui.DataPanel
import app.frank.ui.dataPanelContentWidth
import app.frank.ui.Dimens
import app.frank.ui.FrankTextStyles
import app.frank.ui.MacroCell
import app.frank.ui.VerticalDisclosure
import app.frank.ui.effectsContentTransform
import app.frank.ui.macroCellTexts
import app.frank.ui.nutritionSeries
import app.frank.ui.rememberEntryPulse
import app.frank.ui.screenGutter
import app.frank.ui.uiLocale
import app.frank.ui.zeroedValueText
import kotlin.math.roundToInt

/**
 * The diary's day block: the energy panel, the food-nutrient ladder and the
 * water row. The panel and the water row are conditional — an empty day has no
 * panel, a day without water has no water row — so they unfold (DESIGN.md §3.5
 * "Disclosures") instead of popping into place.
 */
@Composable
internal fun DashboardCard(
    dayMeals: List<Meal>,
    waterMl: Int,
    totals: app.frank.nutrition.DayTotals,
    goals: NutritionGoals,
    isToday: Boolean,
    onShowBreakdown: (BreakdownSpec) -> Unit,
    onOpenWater: () -> Unit = {},
    /** Water tracking is opt-in: while off the row is gone from every day,
     *  logged or not — the entries stay stored for when it returns. */
    waterTrackingEnabled: Boolean = true,
) {
    // An empty TODAY must not read as "0 everywhere": with goals set the card flips
    // to goal mode and presents today's targets instead of zeros. A past day gets
    // no goal card at all — its targets are not "today" and a "kcal left" reading
    // would be a lie. With no goals at all it steps aside for the meals EmptyState.
    val foodEmpty = dayMeals.isEmpty()
    val goalMode = foodEmpty && isToday && !goals.isEmpty
    // On an empty day only today's panel has targets to present. A past water-only
    // day keeps its water ladder but must not borrow today's calorie goal.
    val panelVisible = if (foodEmpty) {
        isToday && emptyTodayPanelGoals(goals)
    } else {
        true
    }
    // Water closes the day block. A logged day always shows it, with or without
    // a goal; TODAY also carries the row because logging water is the daily
    // action. A past day earns it only through data. Tracking off removes it
    // entirely — a hidden feature is not a "0 ml" row.
    val waterVisible = waterTrackingEnabled && (waterMl > 0 || !foodEmpty || isToday)
    // Entry-from-zero is transition-scoped: first data arriving while this day is
    // on screen fills the hero/ladder from zero, while a screen remounted by
    // navigation (or a day returning with existing meals) starts committed so the
    // shared energy hero carries its settled content without replaying.
    val dataEntered = rememberEntryPulse(dayMeals.isNotEmpty())
    val waterEntered = rememberEntryPulse(waterMl > 0)
    Column(Modifier.fillMaxWidth()) {
        // The gap to the ladder rides inside the disclosure's clipped bounds, so a
        // collapsing panel never leaves a phantom 16dp behind (DESIGN.md §3.5).
        VerticalDisclosure(visible = panelVisible, trailingGap = Dimens.space16) {
            EnergyPanel(
                dayMeals = dayMeals,
                totals = totals,
                goals = goals,
                goalMode = goalMode,
                onShowBreakdown = onShowBreakdown,
                enterFromZero = dataEntered,
                modifier = Modifier
                    .testTag("dashboard-energy-panel")
                    // The Diary end of the energy hero: only the today page may
                    // claim the key, so pager neighbors never match the hub panel.
                    .energyHeroElement(enabled = isToday),
            )
        }
        SecondaryLadder(
            dayMeals = dayMeals,
            totals = totals,
            goals = goals,
            onShowBreakdown = onShowBreakdown,
            isToday = isToday,
            enterFromZero = dataEntered,
        )
        VerticalDisclosure(visible = waterVisible, leadingGap = Dimens.space12) {
            WaterLadderRow(
                waterMl = waterMl,
                goalMl = goals.dailyWaterMl,
                onClick = onOpenWater,
                enterFromZero = waterEntered,
                modifier = Modifier
                    .padding(horizontal = screenGutter())
                    .testTag("waterRow"),
            )
        }
    }
}

/** Goals that make an empty today's energy panel visible: a positive calorie
 *  goal or any macro target. Shared by [DashboardCard] and the diary's
 *  empty-state gate. */
internal fun emptyTodayPanelGoals(goals: NutritionGoals): Boolean =
    (goals.dailyCalories ?: 0.0) > 0.0 ||
        (goals.dailyProteinG ?: 0.0) > 0.0 ||
        (goals.dailyCarbsG ?: 0.0) > 0.0 ||
        (goals.dailyFatG ?: 0.0) > 0.0

/** Secondary goal rows that make an empty today's ladder carry a target. Only
 *  goals the ladder actually renders count (a floor's 0 is no target). */
internal fun emptyTodaySecondaryGoalVisible(goals: NutritionGoals): Boolean =
    visibleGoal(goals.dailyFiberG, TargetBound.FLOOR) != null ||
        visibleGoal(goals.dailySugarG, TargetBound.CEILING) != null ||
        visibleGoal(goals.dailyCaffeineMg, TargetBound.CEILING) != null ||
        visibleGoal(goals.dailySodiumMg, TargetBound.CEILING) != null

/**
 * Whether an empty TODAY already carries goal content in the dashboard: the
 * calorie hero, the macro cells, or a secondary nutrient goal row. The diary
 * skips its separate "No meals logged" empty state on those days so the
 * dashboard's own targets are not followed by a second empty block.
 */
internal fun emptyTodayShowsGoalContent(goals: NutritionGoals): Boolean =
    emptyTodayPanelGoals(goals) || emptyTodaySecondaryGoalVisible(goals)

/**
 * The hero's shapes. They share one slot in the energy panel: today's target
 * block, the ring row with the logged figure, the bare figure without a
 * calorie goal, the "nothing recorded yet" state, and no hero at all.
 */
private enum class HeroMode { NONE, GOAL, RING, NO_GOAL, NO_VALUE }

@Composable
internal fun EnergyPanel(
    dayMeals: List<Meal>,
    totals: app.frank.nutrition.DayTotals,
    goals: app.frank.nutrition.NutritionGoals,
    goalMode: Boolean,
    onShowBreakdown: ((BreakdownSpec) -> Unit)?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    /** True only for the in-place empty -> data transition; a remounted screen
     *  (navigation, shared-element carry) starts committed. */
    enterFromZero: Boolean = false,
) {
    val calorieGoal = goals.dailyCalories
    val heroGoal = calorieGoal?.takeIf { it > 0 }
    val presence = remember(dayMeals) { nutrientPresence(dayMeals) }
    val series = nutritionSeries()
    val proteinLabel = stringResource(R.string.nutrition_protein)
    val carbsLabel = stringResource(R.string.nutrition_carbs)
    val fatLabel = stringResource(R.string.nutrition_fat)
    val breakdownLabel = stringResource(R.string.nutrition_breakdown_action)

    val proteinSpec = remember(dayMeals, series, proteinLabel) {
        metricBreakdown(proteinLabel, dayMeals, accent = series.protein, pick = { it.proteinG })
    }
    val carbsSpec = remember(dayMeals, series, carbsLabel) {
        metricBreakdown(carbsLabel, dayMeals, accent = series.carbs, pick = { it.carbsG })
    }
    val fatSpec = remember(dayMeals, series, fatLabel) {
        metricBreakdown(fatLabel, dayMeals, accent = series.fat, pick = { it.fatG })
    }

    // DataPanel insets its content by the screen gutter and its own 24dp sheet
    // padding, so this is the width the panel's content actually measures against
    // (the relation lives next to DataPanel). Both width-dependent decisions below
    // (the macro cell width and the hero's ring-vs-stacked choice) read this one
    // measurement: a BoxWithConstraints per decision deferred two panel subtrees to
    // their own measurement passes.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val panelContentWidth = dataPanelContentWidth(maxWidth)
        DataPanel(
            modifier = modifier,
            onClick = onClick,
            onClickLabel = onClickLabel,
        ) {
            // The hero's shapes crossfade in the same slot on the effects token
            // (DESIGN.md §3.5 "Hero goal mode"): the target block and the ring row
            // swap without a slide, and the ring keeps its own committed progress
            // motion.
            val heroMode = when {
                goalMode -> if (heroGoal != null) HeroMode.GOAL else HeroMode.NONE
                !presence.calories -> HeroMode.NO_VALUE
                heroGoal == null -> HeroMode.NO_GOAL
                else -> HeroMode.RING
            }
            val proteinVisible = !goalMode || (goals.dailyProteinG ?: 0.0) > 0
            val carbsVisible = !goalMode || (goals.dailyCarbsG ?: 0.0) > 0
            val fatVisible = !goalMode || (goals.dailyFatG ?: 0.0) > 0
            val macroRowVisible = proteinVisible || carbsVisible || fatVisible
            val heroTransform = effectsContentTransform()
            AnimatedContent(
                targetState = heroMode,
                transitionSpec = { heroTransform },
                label = "dashboardHeroMode",
            ) { mode ->
                when (mode) {
                    HeroMode.NONE -> Unit

                    HeroMode.GOAL -> HeroValueBlock(
                        calories = heroGoal ?: 0.0,
                        label = stringResource(R.string.nutrition_goal_today_kcal),
                    )

                    HeroMode.NO_VALUE -> HeroNoValueBlock(calorieGoal = heroGoal)

                    HeroMode.NO_GOAL -> HeroValueBlock(
                        calories = totals.calories,
                        enterFromZero = enterFromZero,
                    )

                    HeroMode.RING -> HeroRingRow(
                        calories = totals.calories,
                        calorieGoal = calorieGoal ?: 0.0,
                        calorieHardCeiling = goals.isHardCeiling(GoalLimit.CALORIES),
                        availableWidth = panelContentWidth,
                        enterFromZero = enterFromZero,
                    )
                }
            }
            // The gap between the hero and the macros is the panel's, not the hero
            // slot's: two children in one AnimatedContent target would be placed on
            // top of each other, so an in-slot Spacer never rendered.
            if (heroMode != HeroMode.NONE && macroRowVisible) {
                Spacer(Modifier.height(Dimens.space8))
            }
            if (macroRowVisible) {
                // IntrinsicSize.Min + fillMaxHeight stretch all three cells to the
                // tallest one, so the P/C/F tracks end on one bottom line even when
                // a caption wraps at large font scales. The cells are separated by
                // the shared 8dp gap: their tracks must not read as one continuous
                // bar, and the outer cells still land on the panel's content rail.
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
                ) {
                    if (proteinVisible) {
                        HeroMacroCell(
                            label = proteinLabel,
                            value = if (goalMode) goals.dailyProteinG ?: 0.0 else totals.proteinG,
                            goal = goals.dailyProteinG,
                            color = series.protein,
                            goalMode = goalMode,
                            recorded = goalMode || presence.proteinG,
                            onClick = if (goalMode || onShowBreakdown == null) {
                                null
                            } else {
                                { onShowBreakdown(proteinSpec) }
                            },
                            onClickLabel = if (goalMode || onShowBreakdown == null) null else breakdownLabel,
                            stateDescription = if (!goalMode && goals.dailyProteinG != null && totals.proteinG >= goals.dailyProteinG) {
                                // Protein is a minimum: passing it is the win, not "over goal".
                                stringResource(R.string.nutrition_goal_met_state)
                            } else null,
                            enterFromZero = enterFromZero,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                    if (carbsVisible) {
                        HeroMacroCell(
                            label = carbsLabel,
                            value = if (goalMode) goals.dailyCarbsG ?: 0.0 else totals.carbsG,
                            goal = goals.dailyCarbsG,
                            color = series.carbs,
                            goalMode = goalMode,
                            recorded = goalMode || presence.carbsG,
                            onClick = if (goalMode || onShowBreakdown == null) {
                                null
                            } else {
                                { onShowBreakdown(carbsSpec) }
                            },
                            onClickLabel = if (goalMode || onShowBreakdown == null) null else breakdownLabel,
                            stateDescription = if (!goalMode && goals.dailyCarbsG != null && totals.carbsG >= goals.dailyCarbsG) {
                                // Carbs are a minimum like protein: passing the goal is the win.
                                stringResource(R.string.nutrition_goal_met_state)
                            } else null,
                            enterFromZero = enterFromZero,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                    if (fatVisible) {
                        HeroMacroCell(
                            label = fatLabel,
                            value = if (goalMode) goals.dailyFatG ?: 0.0 else totals.fatG,
                            goal = goals.dailyFatG,
                            color = series.fat,
                            goalMode = goalMode,
                            recorded = goalMode || presence.fatG,
                            onClick = if (goalMode || onShowBreakdown == null) {
                                null
                            } else {
                                { onShowBreakdown(fatSpec) }
                            },
                            onClickLabel = if (goalMode || onShowBreakdown == null) null else breakdownLabel,
                            stateDescription = if (!goalMode && goals.dailyFatG != null && totals.fatG >= goals.dailyFatG) {
                                // Fat is a minimum like protein: passing the goal is the win.
                                stringResource(R.string.nutrition_goal_met_state)
                            } else null,
                            enterFromZero = enterFromZero,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}

internal fun metricBreakdown(
    title: String,
    meals: List<Meal>,
    unitTemplate: Int = R.string.value_grams,
    decimals: Int = 1,
    accent: Color = Color.Unspecified,
    pick: (Meal) -> Double?,
): BreakdownSpec =
    BreakdownSpec(
        title = title,
        unitTemplate = unitTemplate,
        rows = meals.mapNotNull { m -> pick(m)?.let { m.description to it } }
            .sortedByDescending { it.second },
        decimals = decimals,
        accent = accent,
    )

@Composable
internal fun HeroMacroCell(
    label: String,
    value: Double,
    goal: Double?,
    color: Color,
    stateDescription: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    goalMode: Boolean = false,
    recorded: Boolean = true,
    enterFromZero: Boolean = false,
) {
    val texts = macroCellTexts(
        value = value,
        goal = goal,
        recorded = recorded,
        goalMode = goalMode,
    )
    MacroCell(
        modifier = modifier,
        label = label,
        valueText = texts.valueText,
        caption = texts.caption,
        spokenCaption = texts.spokenCaption,
        progress = texts.progress,
        color = color,
        onClick = onClick,
        onClickLabel = onClickLabel,
        stateDescription = stateDescription,
        showTrack = texts.showTrack,
        // Protein, carbs and fat are minimums: clearing the goal keeps the series
        // colour and never wears the error tint.
        ceiling = false,
        // The cell's box starts on the panel's content edge so the macro labels
        // and tracks line up with the ring and the ladder below instead of sitting
        // 8dp inside them; the hosting row's 8dp arrangement keeps neighbouring
        // cells apart.
        horizontalPadding = 0.dp,
        // The day's figure rolls its digits when food is logged (DESIGN.md §3.5
        // "Value odometer") and enters from zero with its track when first data
        // arrives in place.
        odometer = true,
        enterFromZero = enterFromZero,
    )
}

/**
 * The centered hero figure with its unit inline: the unit stays visually
 * secondary (smaller, muted) but on the same baseline as the figure it belongs
 * to. Today's target is a goal rather than a value that ticks, so it stays one
 * plain line; the logged figure gets its own odometer below.
 */
@Composable
private fun HeroValueBlock(
    calories: Double,
    label: String? = null,
    enterFromZero: Boolean = false,
) {
    val kcalUnit = stringResource(R.string.nutrition_kcal_unit)
    // The hero recomposes on every logged meal and its odometer animates on top:
    // one formatter per locale, not one per pass.
    val whole = rememberWholeNumberText(uiLocale())
    val numberText = whole(calories)
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (label != null) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Dimens.space4))
            Text(
                buildAnnotatedString {
                    append(numberText)
                    // The unit stays visually secondary: smaller, muted, but on
                    // the same baseline as the figure it belongs to.
                    withStyle(
                        MaterialTheme.typography.titleMedium.toSpanStyle().copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    ) {
                        append(' ')
                        append(kcalUnit)
                    }
                },
                style = FrankTextStyles.heroNumber(MaterialTheme.typography),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            // The logged figure without a goal ticks with meals (Value odometer)
            // and rolls in from zero on first appearance, with the unit kept on
            // the same baseline as a plain adjacent run.
            val valueStyle = FrankTextStyles.heroNumber(MaterialTheme.typography)
            val unitStyle = MaterialTheme.typography.titleMedium.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val unitBottomPad = remember(valueStyle, unitStyle, kcalUnit, measurer, density) {
                val value = measurer.measure("0", valueStyle, maxLines = 1, softWrap = false)
                val unit = measurer.measure(kcalUnit, unitStyle, maxLines = 1, softWrap = false)
                with(density) {
                    val valueBelowBaseline =
                        (value.size.height - value.firstBaseline).toDp()
                    val unitBelowBaseline =
                        (unit.size.height - unit.firstBaseline).toDp()
                    (valueBelowBaseline - unitBelowBaseline).coerceAtLeast(0.dp)
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                AnimatedValueText(
                    value = numberText,
                    style = valueStyle,
                    contentDescription = "$numberText $kcalUnit",
                    enterFrom = if (enterFromZero) zeroedValueText(numberText) else null,
                )
                Spacer(Modifier.width(Dimens.space4))
                Text(
                    kcalUnit,
                    style = unitStyle,
                    modifier = Modifier
                        .padding(bottom = unitBottomPad)
                        .clearAndSetSemantics {},
                )
            }
        }
    }
}

/**
 * A day whose meals never recorded calories must not render a 0 kcal figure:
 * a missing value is not a zero.
 */
@Composable
private fun HeroNoValueBlock(calorieGoal: Double?) {
    val kcalTemplate = stringResource(R.string.value_kcal)
    val noValueText = stringResource(R.string.nutrition_no_value)
    val whole = rememberWholeNumberText(uiLocale())
    val absentCaption = calorieGoal?.let { kcalTemplate.format(whole(it)) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            noValueText,
            style = FrankTextStyles.heroNumber(MaterialTheme.typography),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        if (absentCaption != null) {
            Spacer(Modifier.height(Dimens.space4))
            Text(
                absentCaption,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The ring row: the ring's committed progress, the day's figure and the goal
 * caption. The figure rolls its digits when the day changes (DESIGN.md §3.5
 * "Value odometer"); the goal caption stays plain text.
 */
@Composable
private fun HeroRingRow(
    calories: Double,
    calorieGoal: Double,
    calorieHardCeiling: Boolean,
    /** Width the panel's content offers this row. */
    availableWidth: Dp,
    enterFromZero: Boolean = false,
) {
    val kcalTemplate = stringResource(R.string.value_kcal)
    val pctTemplate = stringResource(R.string.nutrition_percent_value)
    // The ring row only exists against a calorie goal, so the goal is a real
    // number here.
    val goal = calorieGoal
    // The ring row recomposes on every logged meal and its odometer animates on
    // top: one formatter per locale, not one per pass.
    val whole = rememberWholeNumberText(uiLocale())
    val numberText = whole(calories)
    val goalText = whole(goal)
    val isOver = exceedingTarget(calorieHardCeiling, calories, goal)
    val overStateText = stringResource(R.string.cd_state_over_goal)
    val pctText = pctTemplate.format((calories / goal * 100).roundToInt())
    val captionText = kcalTemplate.format(goalText)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current

    // The odometer gives every character a cell and a cell gets no width once
    // the line is out of room, so a value wider than its column would lose its
    // last digits instead of reflowing (1730 rendered as "173" at 320dp).
    // Measure the figure and stack the ring over it when the row cannot hold
    // both. The measurement is cached: it depends only on the figure and its style,
    // and this panel recomposes on every logged meal.
    val numberStyle = FrankTextStyles.heroNumber(MaterialTheme.typography)
    val numberWidthPx = remember(numberText, numberStyle, measurer) {
        measurer.measure(
            text = AnnotatedString(numberText),
            style = numberStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
    }
    val numberWidth = with(density) { numberWidthPx.toDp() }
    val stacked = numberWidth > availableWidth - Dimens.heroRingSize - Dimens.space16
    if (stacked) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HeroRing(
                calories,
                goal,
                pctText,
                numberText,
                goalText,
                isOver,
                overStateText,
                enterFromZero = enterFromZero,
            )
            Spacer(Modifier.height(Dimens.space8))
            HeroRingValue(
                numberText = numberText,
                captionText = captionText,
                kcalTemplate = kcalTemplate,
                isOver = isOver,
                centered = true,
                enterFromZero = enterFromZero,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.space16),
        ) {
            HeroRing(
                calories,
                goal,
                pctText,
                numberText,
                goalText,
                isOver,
                overStateText,
                enterFromZero = enterFromZero,
            )
            HeroRingValue(
                numberText = numberText,
                captionText = captionText,
                kcalTemplate = kcalTemplate,
                isOver = isOver,
                centered = false,
                enterFromZero = enterFromZero,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun HeroRing(
    calories: Double,
    goal: Double,
    pctText: String,
    numberText: String,
    goalText: String,
    isOver: Boolean,
    overStateText: String,
    enterFromZero: Boolean = false,
) {
    val pctTemplate = stringResource(R.string.nutrition_percent_value)
    CalorieRing(
        progress = (calories / goal).toFloat(),
        centerTop = pctText,
        centerBottom = "",
        color = nutritionSeries().calories,
        size = Dimens.heroRingSize,
        // The ring % is a primary metric: displaySmall inside the 120dp ring,
        // not the titleMedium fallback.
        emphasized = true,
        contentDescription = stringResource(
            R.string.cd_ring_calories,
            numberText,
            goalText,
        ),
        stateDescription = if (isOver) overStateText else null,
        isOver = isOver,
        // The ring fills from zero when the data transition creates it, and its
        // percentage rolls in beside the arc; a remounted screen stays committed.
        enterFromZero = enterFromZero,
        centerTopEnterFrom = if (enterFromZero) pctTemplate.format(0) else null,
    )
}

@Composable
private fun HeroRingValue(
    numberText: String,
    captionText: String,
    kcalTemplate: String,
    isOver: Boolean,
    centered: Boolean,
    modifier: Modifier = Modifier,
    enterFromZero: Boolean = false,
) {
    val over = nutritionSeries().over
    Column(
        modifier,
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        // The bare number carries no unit, and the Diary host panel is not
        // clickable so nothing above merges semantics: the full value rides
        // the odometer's own node (one TalkBack target), while the Health
        // hub's clickable panel still merges it into one announcement.
        CompositionLocalProvider(
            LocalContentColor provides if (isOver) over else MaterialTheme.colorScheme.onSurface
        ) {
            AnimatedValueText(
                value = numberText,
                style = FrankTextStyles.heroNumber(MaterialTheme.typography),
                contentDescription = kcalTemplate.format(numberText),
                enterFrom = if (enterFromZero) zeroedValueText(numberText) else null,
            )
        }
        // A logged day keeps the value bare and lets the goal caption
        // ("2504 kcal") carry the unit once.
        Spacer(Modifier.height(Dimens.space4))
        Text(
            captionText,
            style = FrankTextStyles.tabular(MaterialTheme.typography.bodyMedium),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
