@file:OptIn(ExperimentalSerializationApi::class)

package app.frank.widgetpayload

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement

/**
 * The widget-payload wire contract, shared by the producers (`nutrition`) and the
 * renderers (`chatwidgets`).
 *
 * Payloads are persisted with their messages in released transcripts, so a field
 * name, type, key order or null here is a stored-transcript format, not an
 * implementation detail: renaming one silently empties cards that are already on
 * users' screens. Adding a field is safe — [widgetPayloadJson] ignores unknown keys
 * when decoding.
 */

@Serializable
data class WidgetGoals(
    /** A `Double` end to end: rounding it here made a stored transcript render a
     *  different goal than the live card (see the chat-widget contract). */
    val calories: Double? = null,
    @SerialName("protein_g") val proteinG: Double? = null,
    @SerialName("carbs_g") val carbsG: Double? = null,
    @SerialName("fat_g") val fatG: Double? = null,
    @SerialName("fiber_g") val fiberG: Double? = null,
    @SerialName("sugar_g") val sugarG: Double? = null,
    @SerialName("caffeine_mg") val caffeineMg: Double? = null,
    @SerialName("sodium_mg") val sodiumMg: Double? = null,
    /** Null while water tracking is off; the renderer hides the row when neither
     *  the goal nor a logged value exists, so the null is the whole mechanism. */
    @SerialName("water_ml") val waterMl: Int? = null,
    @SerialName("hard_ceilings") val hardCeilings: List<String> = emptyList(),
)

@Serializable
data class WidgetTotals(
    val calories: Double? = null,
    @SerialName("protein_g") val proteinG: Double? = null,
    @SerialName("carbs_g") val carbsG: Double? = null,
    @SerialName("fat_g") val fatG: Double? = null,
    @SerialName("fiber_g") val fiberG: Double? = null,
    @SerialName("sugar_g") val sugarG: Double? = null,
    @SerialName("caffeine_mg") val caffeineMg: Double? = null,
    @SerialName("sodium_mg") val sodiumMg: Double? = null,
    /** Null while water tracking is off, like [WidgetGoals.waterMl]. */
    @SerialName("water_ml") val waterMl: Int? = null,
)

@Serializable
data class SummaryDay(
    val date: String = "",
    val calories: Double? = null,
)

@Serializable
data class SummaryPayload(
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("logged_days") val loggedDays: Int = 0,
    @SerialName("days_in_range") val daysInRange: Int? = null,
    val goals: WidgetGoals? = null,
    val averages: WidgetTotals? = null,
    val days: List<SummaryDay> = emptyList(),
)

@Serializable
data class NutritionHeroPayload(
    val date: String? = null,
    @SerialName("meal_count") val mealCount: Int = 0,
    @SerialName("water_entries") val waterEntries: Int = 0,
    val goals: WidgetGoals? = null,
    val totals: WidgetTotals? = null,
)

@Serializable
data class WidgetWeight(
    val current: Double? = null,
    val target: Double? = null,
    val unit: String? = null,
    @SerialName("logged_on") val loggedOn: String? = null,
    /** The weight-precision setting the figures were produced at (0.05 → two
     *  decimals, anything else → the 0.1 default's one), so a stored card prints
     *  the same decimals as the live card. Null means the 0.1 default. Declared
     *  last so the keys already stored keep their order. */
    val precision: Double? = null,
)

@Serializable
data class GoalProgressPayload(
    val date: String? = null,
    @SerialName("meal_count") val mealCount: Int = 0,
    @SerialName("water_entries") val waterEntries: Int = 0,
    val goals: WidgetGoals? = null,
    val totals: WidgetTotals? = null,
    val weight: WidgetWeight? = null,
)

@Serializable
data class LoggedMealInfo(
    val description: String? = null,
    @SerialName("meal_type") val mealType: String? = null,
    val calories: Double? = null,
)

@Serializable
data class MealLoggedPayload(
    val action: String? = null,
    val date: String? = null,
    /** Omitted when absent rather than stored as null: the update confirmation
     *  carries neither a count nor added energy. */
    @SerialName("logged_count")
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val loggedCount: Int? = null,
    /** Omitted when absent: the batch confirmation carries the count instead. */
    @SerialName("logged_meal")
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val loggedMeal: LoggedMealInfo? = null,
    /** Omitted when absent: the singular confirmation carries the meal's own energy
     *  instead. A batch of meals with no recorded calories therefore stores no
     *  `added_kcal` at all — it reads back as null either way. */
    @SerialName("added_kcal")
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val addedKcal: Double? = null,
)

/** One trends bucket. `date` is declared last so the encoded object keeps the key
 *  order of the transcripts written by the pre-typed producer. */
@Serializable
data class TrendsDay(
    val calories: Double? = null,
    @SerialName("protein_g") val proteinG: Double? = null,
    @SerialName("carbs_g") val carbsG: Double? = null,
    @SerialName("fat_g") val fatG: Double? = null,
    @SerialName("fiber_g") val fiberG: Double? = null,
    @SerialName("sugar_g") val sugarG: Double? = null,
    @SerialName("caffeine_mg") val caffeineMg: Double? = null,
    @SerialName("sodium_mg") val sodiumMg: Double? = null,
    /** Null while water tracking is off, like [WidgetTotals.waterMl]. */
    @SerialName("water_ml") val waterMl: Int? = null,
    val date: String = "",
)

@Serializable
data class TrendsPayload(
    @SerialName("default_range") val defaultRange: Int? = null,
    /** The requested window's end; a past window keeps its anchor on the live path. */
    @SerialName("end_date") val endDate: String? = null,
    val goals: WidgetGoals? = null,
    val days: List<TrendsDay> = emptyList(),
)

@Serializable
data class WeightDay(
    val date: String = "",
    val weight: Double = 0.0,
)

/** Share affordance for a locally written file: display name plus the on-device path. */
@Serializable
data class SharePayload(
    val name: String = "",
    val path: String = "",
)

@Serializable
data class ShoppingListPayload(
    @SerialName("active_count") val activeCount: Int = 0,
    val names: List<String> = emptyList(),
)

@Serializable
data class WeightTrendsPayload(
    @SerialName("end_date") val endDate: String? = null,
    val unit: String? = null,
    val target: Double? = null,
    @SerialName("default_range") val defaultRange: Int? = null,
    val days: List<WeightDay> = emptyList(),
    /** The weight-precision setting [days] and [target] were produced at; see
     *  [WidgetWeight.precision]. Declared last so the stored key order is kept. */
    val precision: Double? = null,
)

/** The `default_range` values a stored payload may carry, and the ranges the
 *  cards offer. Anything else falls back to 30 days. */
internal val WIDGET_RANGES = listOf(7, 14, 30)

internal fun widgetRange(defaultRange: Int?): Int =
    if (defaultRange != null && defaultRange in WIDGET_RANGES) defaultRange else 30

/** The one JSON configuration for widget payloads: producers encode with it and
 *  renderers decode with it, so a stored payload and the live card cannot disagree
 *  about a field. Encoding repeats defaulted fields — the stored format spells an
 *  absent nutrient as an explicit null, not a missing key. */
internal val widgetPayloadJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}

/** Encode a payload to the object stored as a tool result's `structuredContent`. */
internal inline fun <reified T> T.toStructuredContent(): JsonObject =
    widgetPayloadJson.encodeToJsonElement(this) as JsonObject
