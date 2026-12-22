package app.frank.nutrition

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Ignore
import androidx.room3.Index
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "meals", primaryKeys = ["id"])
data class Meal(
    val id: String,
    val description: String,
    val mealType: String,
    val calories: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    val caffeineMg: Double? = null,
    val sodiumMg: Double? = null,
    /** Label nutrients OFF publishes and the portion dialog shows. Stored so a
     *  logged product keeps its saturated-fat and added-sugar figures. */
    val saturatedFatG: Double? = null,
    val addedSugarG: Double? = null,
    val loggedAtIso: String,
    val notes: String? = null,
    val idempotencyKey: String = "",
    val sourceId: String? = null,
    /** Zone id of the profile zone the meal was logged in. The diary day of a meal
     *  is derived from THIS zone, so changing the profile timezone later does not move
     *  an already-logged meal across days. Null on rows without a zone: those keep
     *  following the current profile zone (the diary index still rebuilds on a zone
     *  change for them). Meals only — water and weight day keys stay on the current
     *  profile zone. */
    val zoneId: String? = null,
)

@Serializable
@Entity(tableName = "water_entries", primaryKeys = ["id"])
data class WaterEntry(
    val id: String,
    val amountMl: Int,
    val loggedAtIso: String,
    val idempotencyKey: String = "",
)

/** A product or dish inside a meal. The parent [Meal] keeps aggregate totals so
 *  every daily query stays a single-row read; items exist for provenance,
 *  editing and per-product analysis. The FK cascades item deletion to the
 *  parent meal (matching shopping_items→products and chat_messages→chat_sessions),
 *  so a meal delete can never leave orphan items behind. */
@Serializable
@Entity(
    tableName = "meal_items",
    primaryKeys = ["id"],
    indices = [Index("mealId")],
    foreignKeys = [
        ForeignKey(
            entity = Meal::class,
            parentColumns = ["id"],
            childColumns = ["mealId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
)
data class MealItem(
    val id: String,
    val mealId: String,
    val name: String,
    val normalizedName: String = name.lowercase(),
    val quantity: Double? = null,
    val unit: String? = null,
    val grams: Double? = null,
    val calories: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    val caffeineMg: Double? = null,
    val sodiumMg: Double? = null,
    val saturatedFatG: Double? = null,
    val addedSugarG: Double? = null,
    val source: String? = null,
    val sourceId: String? = null,
    val sortIndex: Int = 0,
)

/** An item before it gets an id and a parent meal. */
@Serializable
data class MealItemInput(
    val name: String,
    val quantity: Double? = null,
    val unit: String? = null,
    val grams: Double? = null,
    val calories: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    val caffeineMg: Double? = null,
    val sodiumMg: Double? = null,
    val saturatedFatG: Double? = null,
    val addedSugarG: Double? = null,
    val source: String? = null,
    val sourceId: String? = null,
)

@Serializable
data class WeightEntry(
    val id: String,
    val weightG: Double,
    val loggedAtIso: String,
    val idempotencyKey: String = "",
    /** Device-local progress-photo ids attached to this weigh-in. */
    val photoIds: List<String> = emptyList(),
)

@Serializable
@Entity(
    tableName = "measurements",
    primaryKeys = ["id"],
    indices = [Index("loggedAtIso")],
)
data class MeasurementEntry(
    val id: String,
    val metric: MetricKind,
    val value: Double,
    val loggedAtIso: String,
    val idempotencyKey: String = "",
    /** Device-local progress-photo ids attached to a weight entry. */
    val photoIds: List<String> = emptyList(),
)

fun MeasurementEntry.toWeightEntry(): WeightEntry =
    WeightEntry(id, value, loggedAtIso, idempotencyKey, photoIds)

fun WeightEntry.toMeasurement(): MeasurementEntry =
    MeasurementEntry(id, MetricKind.WEIGHT, weightG, loggedAtIso, idempotencyKey, photoIds)

@Serializable
enum class GoalLimit {
    CALORIES,
    SUGAR,
    CAFFEINE,
    SODIUM,
}

/** Sugar, caffeine and sodium are maxima by nature: more of them is never
 *  progress, so their daily value reads as a limit whatever the user's
 *  excess-highlight choice. Calories stay the user's call - a target by default,
 *  and a highlighted ceiling only when they opt in ([NutritionGoals.hardCeilings]). */
val GoalLimit.ceilingByNature: Boolean
    get() = when (this) {
        GoalLimit.SUGAR, GoalLimit.CAFFEINE, GoalLimit.SODIUM -> true
        GoalLimit.CALORIES -> false
    }

@Serializable
data class NutritionGoals(
    val dailyCalories: Double? = null,
    val dailyProteinG: Double? = null,
    val dailyCarbsG: Double? = null,
    val dailyFatG: Double? = null,
    val dailyFiberG: Double? = null,
    val dailySugarG: Double? = null,
    val dailyCaffeineMg: Double? = null,
    val dailySodiumMg: Double? = null,
    val dailyWaterMl: Int? = null,
    val targetWeightG: Double? = null,
    val targetDateIso: String? = null,
    val targetSetDateIso: String? = null,
    val weeklyWeightChangeKg: Double? = null,

    /** Goals treated as hard ceilings. Calories default on; the other limits are opt-in. */
    val hardCeilings: List<GoalLimit> = listOf(GoalLimit.CALORIES),

    /** Set by every goals write through the repository (editor or onboarding
     *  save, a coach tool, apply-suggestions). After it, an all-empty goals
     *  state is the writer's own deletion, so the goals editor stops seeding
     *  suggestions over it. Bookkeeping only: [isEmpty] ignores it. */
    val everSaved: Boolean = false,
) {
    // Computed helper, not a column: Room 3.1 maps non-constructor properties by
    // default, so explicitly ignore it.
    @Ignore
    val isEmpty: Boolean
        get() = copy(everSaved = false, hardCeilings = emptyList()) ==
            NutritionGoals(hardCeilings = emptyList())

    fun isHardCeiling(limit: GoalLimit): Boolean = limit in hardCeilings
}

/** The goal value a [GoalLimit] guards, or null when that goal is unset. */
fun NutritionGoals.limitValue(limit: GoalLimit): Double? = when (limit) {
    GoalLimit.CALORIES -> dailyCalories
    GoalLimit.SUGAR -> dailySugarG
    GoalLimit.CAFFEINE -> dailyCaffeineMg
    GoalLimit.SODIUM -> dailySodiumMg
}

/** Only an exceeded *ceiling* is "over": passing a minimum (protein, fiber, water) is
 *  success and keeps the metric's series colour. One home for the rule - the diary card,
 *  the analytics hero and the chat widget payloads ask this instead of comparing a value
 *  against a goal themselves. A zero target means "any consumption breaks it"; a negative
 *  target is never over (it cannot be produced by a validated write). */
fun exceedingTarget(isCeiling: Boolean, value: Double, target: Double?): Boolean = when {
    !isCeiling || target == null -> false
    target > 0 -> value > target
    target == 0.0 -> value > 0
    else -> false
}

/** [exceedingTarget] against this goal set: the ceiling classification and the target
 *  both come from the goals, so a caller cannot pair one goal's limit with another's. */
fun NutritionGoals.isExceeded(limit: GoalLimit, value: Double): Boolean =
    exceedingTarget(isHardCeiling(limit), value, limitValue(limit))

@Serializable
data class NutritionSettings(
    val timezone: String? = null,
    val weightUnit: String? = null,
    val weightPrecision: Double? = null,
    val heightPrecision: Double? = null,
    val trendSmoothing: String? = null,
    val lengthUnit: String? = null,
    val dateFormat: String? = null,
    val weekStart: Int? = null,
    val enabledMetrics: List<String>? = null,
    val advisorMutedSignature: String? = null,
    /** Water tracking is opt-in: while off, every water surface is hidden from
     *  the user and the coach (rows, dialog, widgets, reminders, reports) and
     *  the water tools refuse with a pointer to set_water_tracking. Logged
     *  entries are kept — turning it back on restores everything. */
    val waterTrackingEnabled: Boolean = false,
)

@Serializable
@Entity(tableName = "memory_entries", primaryKeys = ["id"])
data class MemoryEntry(
    val id: String,
    val text: String,
    val createdAtIso: String,
    val updatedAtIso: String? = null,
    val createdByUser: Boolean = false,
) {
    // Computed helper, not a column: Room 3.1 maps non-constructor properties by
    // default, so explicitly ignore it.
    @Ignore
    val shortId: String get() = id.take(MEMORY_SHORT_ID_LEN)
}

const val MEMORY_SHORT_ID_LEN = 8

@Serializable
data class NutritionBackup(
    val meals: List<Meal> = emptyList(),
    val mealItems: List<MealItem> = emptyList(),
    val water: List<WaterEntry> = emptyList(),
    val measurements: List<MeasurementEntry> = emptyList(),
    val goals: NutritionGoals? = null,
    val settings: NutritionSettings? = null,
    val memory: List<MemoryEntry> = emptyList(),
)

object NutritionLimits {
    const val MAX_CALORIES = 10_000.0
    const val MAX_MACRO_G = 10_000.0
    const val MAX_CAFFEINE_MG = 100_000.0
    const val MAX_SODIUM_MG = 100_000.0

    /** Ceiling for a food item's weight in grams (per-portion grams column). */
    const val MAX_GRAMS_G = 100_000.0
    const val MAX_GOAL_G = 9_999.99
    const val MAX_GOAL_MG = 99_999.99

    /** Text ceilings shared by the import path and the hand-typed editors, so
     *  a typed meal can never outgrow an imported one. */
    const val MAX_DESCRIPTION_CHARS = 2_000
    const val MAX_NOTES_CHARS = 4_000
}
