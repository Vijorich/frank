@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.App
import app.frank.R
import app.frank.household.HouseholdRepository
import app.frank.household.Product
import app.frank.household.ShoppingItem
import app.frank.nutrition.DayTotals
import app.frank.nutrition.Meal
import app.frank.nutrition.NutrientPresence
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.WaterEntry
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.dailyAveragesOf
import app.frank.nutrition.dayKeyOrNull
import app.frank.nutrition.dayKeyWithinRange
import app.frank.nutrition.gramsToDisplay
import app.frank.nutrition.isInDiaryDayRange
import app.frank.nutrition.isWeightUnit
import app.frank.nutrition.maxByLoggedAt
import app.frank.nutrition.nutrientPresence
import app.frank.nutrition.sortedByLoggedAt
import app.frank.nutrition.sumMeals
import app.frank.widgetpayload.GoalProgressPayload
import app.frank.widgetpayload.NutritionHeroPayload
import app.frank.widgetpayload.ShoppingListPayload
import app.frank.widgetpayload.SummaryDay
import app.frank.widgetpayload.SummaryPayload
import app.frank.widgetpayload.TrendsDay
import app.frank.widgetpayload.WIDGET_RANGES
import app.frank.widgetpayload.WeightDay
import app.frank.widgetpayload.WeightTrendsPayload
import app.frank.widgetpayload.WidgetGoals
import app.frank.widgetpayload.WidgetTotals
import app.frank.widgetpayload.WidgetWeight
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** Current store snapshot shared by every card in the transcript. Immutable so the
 *  cards taking it stay skippable: a new instance arrives only when a store flow
 *  re-emits (see rememberLiveNutrition). */
@Immutable
internal class LiveNutrition(
    val meals: List<Meal>,
    val water: List<WaterEntry>,
    val goals: WidgetGoals,
    val zone: ZoneId,
    val weights: List<WeightEntry> = emptyList(),
    val weightTargetG: Double? = null,
    val weightUnit: String? = null,
    /** The weight-precision setting the weight cards print at; null means the 0.1
     *  default's single decimal. */
    val weightPrecision: Double? = null,
) {
    fun day(date: String): LiveDay {
        val dayMeals = meals.filter { it.isInDiaryDayRange(zone, date, date) }
        return day(date, dayMeals, water.filter {
            dayKeyWithinRange(it.loggedAtIso, zone, date, date)
        })
    }

    private fun day(date: String, dayMeals: List<Meal>, dayWater: List<WaterEntry>): LiveDay {
        val present = nutrientPresence(dayMeals)
        val totals = sumMeals(dayMeals)
        return LiveDay(
            date = date,
            mealCount = dayMeals.size,
            waterEntries = dayWater.size,
            totals = totals.toWidgetTotals(present, dayWater.sumOf { it.amountMl }),
            goals = goals,
        )
    }

    fun summary(start: String, end: String, daysInRange: Int?): SummaryPayload {
        val days = dateStrings(start, end).mapNotNull { date ->
            val dayMeals = meals.filter { it.isInDiaryDayRange(zone, date, date) }
            val dayWater = water.filter { dayKeyWithinRange(it.loggedAtIso, zone, date, date) }
            if (dayMeals.isEmpty() && dayWater.isEmpty()) return@mapNotNull null
            val present = nutrientPresence(dayMeals)
            val totals = sumMeals(dayMeals)
            Triple(date, present, totals.copy(waterMl = dayWater.sumOf { it.amountMl }))
        }
        val averages = averageTotals(days)
        return SummaryPayload(
            startDate = start,
            endDate = end,
            loggedDays = days.size,
            daysInRange = daysInRange,
            goals = goals,
            averages = averages,
            days = days.map { (date, present, totals) ->
                SummaryDay(
                    date = date,
                    calories = totals.calories.takeIf { present.calories }?.roundToInt()?.toDouble(),
                )
            },
        )
    }

    fun trends(range: Int, endDate: String? = null): List<TrendsDay> {
        val today = LocalDate.now(zone)
        // A card asked for a past window keeps that window: re-anchoring it at
        // today silently answered a different question. An absent, current or
        // future end date anchors the live series at today.
        val anchor = parseIsoDay(endDate)?.takeIf { it.isBefore(today) } ?: today
        // One entry per calendar day, like the tool payload (buildDailyBuckets →
        // trendsDayPayload): an unlogged day keeps null nutrients and 0 ml water
        // instead of vanishing, so the live and frozen cards share the same
        // window length, "N of M days logged" wording and chart spacing.
        return (range - 1 downTo 0).map { offset ->
            val date = anchor.minusDays(offset.toLong()).toString()
            val dayMeals = meals.filter { it.isInDiaryDayRange(zone, date, date) }
            val dayWater = water.filter { dayKeyWithinRange(it.loggedAtIso, zone, date, date) }
            val present = nutrientPresence(dayMeals)
            val totals = sumMeals(dayMeals)
            TrendsDay(
                date = date,
                calories = totals.calories.takeIf { present.calories },
                proteinG = totals.proteinG.takeIf { present.proteinG },
                carbsG = totals.carbsG.takeIf { present.carbsG },
                fatG = totals.fatG.takeIf { present.fatG },
                fiberG = totals.fiberG.takeIf { present.fiberG },
                sugarG = totals.sugarG.takeIf { present.sugarG },
                caffeineMg = totals.caffeineMg.takeIf { present.caffeineMg },
                sodiumMg = totals.sodiumMg.takeIf { present.sodiumMg },
                waterMl = dayWater.sumOf { it.amountMl },
            )
        }
    }

    /** Whether the store carries any weight state: without it the weight cards
     *  keep their stored payload snapshot (previews, tests, no graph). */
    val hasWeight: Boolean get() = weights.isNotEmpty() || weightTargetG != null

    /** Weight display unit: the current preference, else the payload's, else kg. */
    fun weightUnitOr(fallback: String?): String {
        val current = weightUnit
        if (current != null && isWeightUnit(current)) return current
        if (fallback != null && isWeightUnit(fallback)) return fallback
        return "kg"
    }

    /** Target body weight in [unit], from the current goals. */
    fun weightTarget(unit: String): Double? =
        weightTargetG?.takeIf { it > 0 }?.let { gramsToDisplay(it, unit) }

    /** Daily weight averages in [unit], over the widest widget range ending at
     *  [endDate] (today when absent or future) so the 7/14/30 toggle stays local.
     *  Each value keeps the display unit's full precision: the renderer rounds to
     *  the user's setting, so a stored card and the live card agree. */
    fun weightDays(endDate: String?, unit: String): List<WeightDay> {
        val today = LocalDate.now(zone)
        val end = parseIsoDay(endDate)?.takeIf { !it.isAfter(today) } ?: today
        val endKey = end.toString()
        val start = end.minusDays((WIDGET_RANGES.max() - 1).toLong()).toString()
        return dailyAveragesOf(
            entries = weights,
            loggedAt = { it.loggedAtIso },
            valueOf = { it.weightG },
            zone = zone,
            range = start..endKey,
        ).map { (date, grams) -> WeightDay(date = date, weight = gramsToDisplay(grams, unit)) }
    }

    /** The weight card recomputed from current store state; null keeps the stored
     *  payload (the store has no weigh-ins yet). */
    fun weightTrendsPayload(base: WeightTrendsPayload): WeightTrendsPayload? {
        if (weights.isEmpty()) return null
        val unit = weightUnitOr(base.unit)
        return base.copy(
            unit = unit,
            target = weightTarget(unit),
            days = weightDays(base.endDate, unit),
            precision = weightPrecision,
        )
    }

    /** The goal-progress weight row recomputed from current store state, mirroring
     *  the get_goal_progress payload (latest weigh-in, goals target, display unit,
     *  weight precision). */
    fun liveWeight(fallbackUnit: String?): WidgetWeight {
        val unit = weightUnitOr(fallbackUnit)
        val latest = weights.maxByLoggedAt { it.loggedAtIso }
        return WidgetWeight(
            current = latest?.let { gramsToDisplay(it.weightG, unit) },
            target = weightTarget(unit),
            unit = unit,
            loggedOn = latest?.let { dayKeyOrNull(it.loggedAtIso, zone) },
            precision = weightPrecision,
        )
    }

    private fun averageTotals(days: List<Triple<String, NutrientPresence, DayTotals>>): WidgetTotals {
        fun avg(pick: (DayTotals, NutrientPresence) -> Double?): Double? {
            val values = days.mapNotNull { (_, present, totals) -> pick(totals, present) }
            return values.takeIf { it.isNotEmpty() }?.average()
        }
        return WidgetTotals(
            calories = avg { totals, present -> totals.calories.takeIf { present.calories } },
            proteinG = avg { totals, present -> totals.proteinG.takeIf { present.proteinG } },
            carbsG = avg { totals, present -> totals.carbsG.takeIf { present.carbsG } },
            fatG = avg { totals, present -> totals.fatG.takeIf { present.fatG } },
            fiberG = avg { totals, present -> totals.fiberG.takeIf { present.fiberG } },
            sugarG = avg { totals, present -> totals.sugarG.takeIf { present.sugarG } },
            caffeineMg = avg { totals, present -> totals.caffeineMg.takeIf { present.caffeineMg } },
            sodiumMg = avg { totals, present -> totals.sodiumMg.takeIf { present.sodiumMg } },
            waterMl = days.map { it.third.waterMl }.takeIf { it.isNotEmpty() }?.average()?.roundToInt() ?: 0,
        )
    }

    private fun dateStrings(start: String, end: String): List<String> = runCatching {
        generateSequence(LocalDate.parse(start)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(LocalDate.parse(end)) }
            .take(366)
            .map { it.toString() }
            .toList()
    }.getOrDefault(emptyList())
}

/** Current store state for one day card; the stored payload stays the fallback. */
internal class LiveDay(
    val date: String,
    val mealCount: Int,
    val waterEntries: Int,
    val totals: WidgetTotals,
    val goals: WidgetGoals,
)

/** Live-store merges for the day cards (one per payload type; the copy targets
 *  differ). Callers memoize on (parsed, live, today): [LiveNutrition.day] walks the
 *  meal and water lists, and the card scope re-runs on every streaming token. */
internal fun GoalProgressPayload.mergedWith(current: LiveDay): GoalProgressPayload = copy(
    date = current.date,
    mealCount = current.mealCount,
    waterEntries = current.waterEntries,
    goals = current.goals,
    totals = current.totals,
)

internal fun NutritionHeroPayload.mergedWith(current: LiveDay): NutritionHeroPayload = copy(
    date = current.date,
    mealCount = current.mealCount,
    waterEntries = current.waterEntries,
    goals = current.goals,
    totals = current.totals,
)

@Composable
internal fun rememberLiveNutrition(repo: NutritionRepository? = null): LiveNutrition? {
    // [repo] is a test seam for a private store; production leaves it null and resolves
    // the graph's repository, which is the one the turn writes through.
    val source = repo ?: runCatching { App.graph.nutritionRepo }.getOrNull() ?: return null
    val meals by source.meals.collectAsStateWithLifecycle()
    val water by source.water.collectAsStateWithLifecycle()
    val goals by source.goals.collectAsStateWithLifecycle()
    val weights by source.weight.collectAsStateWithLifecycle()
    val settings by source.settings.collectAsStateWithLifecycle()
    // One instance per store emission: a fresh LiveNutrition per recomposition would
    // defeat skipping in every card downstream (same contract as WidgetNav).
    return remember(meals, water, goals, weights, settings) {
        // Water tracking off: the live cards read no water at all, matching the
        // payloads the tools emit. Stored transcripts keep their frozen payload.
        LiveNutrition(
            meals = meals,
            water = if (settings.waterTrackingEnabled) water else emptyList(),
            goals = if (settings.waterTrackingEnabled) {
                goals.toWidgetGoals()
            } else {
                goals.toWidgetGoals().copy(waterMl = null)
            },
            zone = source.zone(),
            weights = weights,
            weightTargetG = goals.targetWeightG,
            weightUnit = settings.weightUnit,
            weightPrecision = settings.weightPrecision,
        )
    }
}

/** Current household Shopping-list state for the in-chat card. */
@Immutable
internal class LiveShopping(
    val items: List<ShoppingItem>,
    val products: List<Product>,
) {
    /** Active items only, mirroring get_shopping_list's payload: the count plus
     *  the first three product names. */
    fun payload(): ShoppingListPayload {
        val active = items.filter { !it.isPurchased }.sortedByLoggedAt { it.createdAtIso }
        val productsById = products.associateBy { it.id }
        return ShoppingListPayload(
            activeCount = active.size,
            names = active.take(3).mapNotNull { productsById[it.productId]?.name },
        )
    }
}

@Composable
internal fun rememberLiveShopping(repo: HouseholdRepository? = null): LiveShopping? {
    // Same test seam as [rememberLiveNutrition]: null in production, the graph's
    // repository resolves.
    val source = repo ?: runCatching { App.graph.householdRepo }.getOrNull() ?: return null
    val items by source.shoppingItems.collectAsStateWithLifecycle()
    val products by source.products.collectAsStateWithLifecycle()
    return remember(items, products) { LiveShopping(items = items, products = products) }
}

private fun DayTotals.toWidgetTotals(
    present: NutrientPresence,
    waterMl: Int,
): WidgetTotals = WidgetTotals(
    calories = calories.takeIf { present.calories },
    proteinG = proteinG.takeIf { present.proteinG },
    carbsG = carbsG.takeIf { present.carbsG },
    fatG = fatG.takeIf { present.fatG },
    fiberG = fiberG.takeIf { present.fiberG },
    sugarG = sugarG.takeIf { present.sugarG },
    caffeineMg = caffeineMg.takeIf { present.caffeineMg },
    sodiumMg = sodiumMg.takeIf { present.sodiumMg },
    waterMl = waterMl,
)

internal fun NutritionGoals.toWidgetGoals(): WidgetGoals = WidgetGoals(
    calories = dailyCalories,
    proteinG = dailyProteinG,
    carbsG = dailyCarbsG,
    fatG = dailyFatG,
    fiberG = dailyFiberG,
    sugarG = dailySugarG,
    caffeineMg = dailyCaffeineMg,
    sodiumMg = dailySodiumMg,
    waterMl = dailyWaterMl,
    hardCeilings = hardCeilings.map { it.name },
)

/** Everything the transcript resolves once for a card: its payload, the nav seams,
 *  the transcript width class and the live store snapshots (null when the card does
 *  not subscribe to that store). */
internal class WidgetContext(
    val dataJson: String,
    val nav: WidgetNav,
    val wide: Boolean,
    val live: LiveNutrition?,
    val liveShopping: LiveShopping?,
)

/** One bundled widget declared once: URI, title resource, the stores it follows and
 *  its renderer. `isBundledWidget`, the [BundledWidget] dispatch, the transcript's
 *  display name and the live-subscription policy all derive from
 *  [BundledWidgetRegistry], so a card cannot half-land (blank branch, mis-subscribed
 *  store) by being added to one hand-maintained list and missed in another. */
internal class BundledWidgetSpec(
    val uri: String,
    @StringRes val titleRes: Int,
    /** Whether the card merges current nutrition store state over its payload. The
     *  payload-only cards (meal-logged, share, shopping-list) stay false and never
     *  collect the nutrition flows. */
    val liveNutrition: Boolean,
    /** Whether the card follows the household Shopping list. */
    val liveShopping: Boolean = false,
    val render: @Composable (WidgetContext) -> Unit,
)

/** The single source of truth for which `ui://widget/…` URIs are bundled, what they
 *  are called, what they subscribe to and how they render. */
internal object BundledWidgetRegistry {

    /** Declaration order; the transcript still renders cards in message order. */
    val specs: List<BundledWidgetSpec> = listOf(
        BundledWidgetSpec(
            uri = BundledWidgetUris.SUMMARY_WIDGET_URI,
            titleRes = R.string.widget_summary_title,
            liveNutrition = true,
            render = { SummaryWidget(it.dataJson, it.nav, it.live) },
        ),
        BundledWidgetSpec(
            uri = BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI,
            titleRes = R.string.widget_goal_progress_title,
            liveNutrition = true,
            render = { GoalProgressWidget(it.dataJson, it.nav, it.live) },
        ),
        BundledWidgetSpec(
            uri = BundledWidgetUris.MEAL_LOGGED_WIDGET_URI,
            titleRes = R.string.widget_meal_logged_title,
            liveNutrition = false,
            render = { MealLoggedWidget(it.dataJson, it.nav) },
        ),
        BundledWidgetSpec(
            uri = BundledWidgetUris.TRENDS_WIDGET_URI,
            titleRes = R.string.widget_trends_title,
            liveNutrition = true,
            render = { TrendsWidget(it.dataJson, it.nav, it.live) },
        ),
        BundledWidgetSpec(
            uri = BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI,
            titleRes = R.string.widget_weight_trends_title,
            liveNutrition = true,
            render = { WeightTrendsWidget(it.dataJson, it.nav, it.live) },
        ),
        BundledWidgetSpec(
            uri = BundledWidgetUris.NUTRITION_HERO_WIDGET_URI,
            titleRes = R.string.widget_hero_title,
            liveNutrition = true,
            render = { NutritionHeroWidget(it.dataJson, it.nav, it.wide, it.live) },
        ),
        BundledWidgetSpec(
            uri = BundledWidgetUris.SHARE_WIDGET_URI,
            titleRes = R.string.widget_share_title,
            liveNutrition = false,
            render = { ShareWidget(it.dataJson) },
        ),
        BundledWidgetSpec(
            uri = BundledWidgetUris.SHOPPING_LIST_WIDGET_URI,
            titleRes = R.string.shopping_list_title,
            liveNutrition = false,
            liveShopping = true,
            render = { ShoppingListWidget(it.dataJson, it.nav, it.liveShopping) },
        ),
    )

    private val byUri: Map<String, BundledWidgetSpec> = specs.associateBy { it.uri }

    /** The spec for [uri], or null when the URI is not one of the bundled cards. */
    fun spec(uri: String): BundledWidgetSpec? = byUri[uri]
}

/** Whether [BundledWidget] can render [uri]; cheap non-composable check. */
fun isBundledWidget(uri: String): Boolean = BundledWidgetRegistry.spec(uri) != null

@Composable
internal fun BundledWidget(
    uri: String,
    dataJson: String,
    nav: WidgetNav = WidgetNav.NoOp,
    /** Transcript-resolved width class (see WidgetSlot); only the hero layout splits on it. */
    wide: Boolean = false,
    live: LiveNutrition? = null,
    liveShopping: LiveShopping? = null,
) {
    // An unlisted URI renders nothing: WidgetSlot shows widget_unavailable before
    // it reaches this point (see isBundledWidget).
    val spec = BundledWidgetRegistry.spec(uri) ?: return
    spec.render(WidgetContext(dataJson, nav, wide, live, liveShopping))
}
