package app.frank.db

import androidx.room3.ColumnTypeConverter
import app.frank.health.ActivityLevel
import app.frank.health.DietStyle
import app.frank.health.GoalDirection
import app.frank.health.Sex
import app.frank.household.HouseholdActor
import app.frank.household.MealSlot
import app.frank.household.MenuPlanSlotStatus
import app.frank.household.RecipeIngredient
import app.frank.llm.ToolCall
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.MetricKind
import kotlinx.serialization.json.Json
import timber.log.Timber

/**
 * Column type converters for [app.frank.db.AppDatabase].
 *
 * Decode-failure policy — deliberately lossy, never throwing: a value that cannot be
 * decoded is preserved as a readable-but-empty value (`null` / `emptyList()`) instead
 * of failing the read. A throwing `@ColumnTypeConverter` aborts Room's cursor mapping,
 * so ONE corrupt cell would make the whole database unreadable (every screen, every
 * export, every backup) — strictly worse than one missing field. Every failure is
 * logged at error level with the target type and the raw cell value, so the offending
 * column can still be diagnosed from a bug report; nothing is repaired or retyped.
 *
 * The one exception is a non-nullable enum column ([decodeStrictEnum]): those are chart
 * dimensions, and a silent fallback would retype e.g. a corrupt BODY_FAT into a WEIGHT
 * point that pollutes the weight chart.
 */
class AppConverters {
    companion object {
        val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }

    @ColumnTypeConverter
    fun fromMetricKind(value: MetricKind): String = value.name

    @ColumnTypeConverter
    fun toMetricKind(value: String): MetricKind = decodeStrictEnum(value)

    @ColumnTypeConverter
    fun fromHouseholdActor(value: HouseholdActor): String = value.name

    @ColumnTypeConverter
    fun toHouseholdActor(value: String): HouseholdActor = decodeStrictEnum(value)

    @ColumnTypeConverter
    fun fromMealSlot(value: MealSlot): String = value.name

    @ColumnTypeConverter
    fun toMealSlot(value: String): MealSlot = decodeStrictEnum(value)

    @ColumnTypeConverter
    fun fromMenuPlanSlotStatus(value: MenuPlanSlotStatus): String = value.name

    @ColumnTypeConverter
    fun toMenuPlanSlotStatus(value: String): MenuPlanSlotStatus = decodeStrictEnum(value)

    @ColumnTypeConverter
    fun fromSex(value: Sex?): String? = value?.name

    @ColumnTypeConverter
    fun toSex(value: String?): Sex? = decodeNullableEnum(value)

    @ColumnTypeConverter
    fun fromActivityLevel(value: ActivityLevel?): String? = value?.name

    @ColumnTypeConverter
    fun toActivityLevel(value: String?): ActivityLevel? = decodeNullableEnum(value)

    @ColumnTypeConverter
    fun fromGoalDirection(value: GoalDirection?): String? = value?.name

    @ColumnTypeConverter
    fun toGoalDirection(value: String?): GoalDirection? = decodeNullableEnum(value)

    @ColumnTypeConverter
    fun fromDietStyle(value: DietStyle?): String? = value?.name

    @ColumnTypeConverter
    fun toDietStyle(value: String?): DietStyle? = decodeNullableEnum(value)

    /** Non-nullable enum columns fail LOUDLY on a corrupt cell: a silent fallback
     *  would retype the row (a corrupt BODY_FAT turning into a WEIGHT point that
     *  pollutes the weight chart) instead of surfacing the corruption. The store
     *  load then completes exceptionally and startup shows the error; clearing app
     *  data from system settings is the only in-app recovery — deliberate, so a
     *  corrupt row is never silently retyped. Corrupt values cannot arrive through
     *  app paths — backup JSON parsing rejects unknown enum names before anything
     *  is written. */
    private inline fun <reified T : Enum<T>> decodeStrictEnum(value: String): T =
        runCatching { enumValueOf<T>(value) }
            .getOrElse { e ->
                Timber.e(
                    e,
                    "AppConverters: corrupt %s column value %s",
                    T::class.java.simpleName,
                    value
                )
                // The cause chain carries what the raw cell actually contained.
                throw IllegalArgumentException(
                    "Corrupt ${T::class.java.simpleName} value: $value",
                    e
                )
            }

    /** Nullable enum columns degrade a corrupt cell to null (see the class KDoc) and
     *  log the column type and the raw value so the corrupt field is identifiable. */
    private inline fun <reified T : Enum<T>> decodeNullableEnum(value: String?): T? =
        value?.let { raw ->
            runCatching { enumValueOf<T>(raw) }
                .onFailure { e ->
                    Timber.e(
                        e,
                        "AppConverters: corrupt %s column value \"%s\"; keeping null",
                        T::class.java.simpleName,
                        raw.abbreviateForLog(),
                    )
                }
                .getOrNull()
        }

    /** JSON column decode: null on a corrupt cell (see the class KDoc), with the
     *  expected type and the raw cell logged so the field can be diagnosed. */
    private inline fun <reified T> decodeColumn(value: String): T? =
        runCatching { json.decodeFromString<T>(value) }
            .onFailure { e ->
                Timber.e(
                    e,
                    "AppConverters: corrupt %s column value \"%s\"; keeping empty",
                    T::class.java.simpleName,
                    value.abbreviateForLog(),
                )
            }
            .getOrNull()

    /** Keeps a corrupt cell in the log without dumping a multi-kilobyte JSON blob. */
    private fun String.abbreviateForLog(max: Int = 256): String =
        if (length <= max) this else take(max) + "…($length chars)"

    @ColumnTypeConverter
    fun fromStringList(value: List<String>?): String? = value?.let { json.encodeToString(it) }

    @ColumnTypeConverter
    fun toStringList(value: String?): List<String>? = value?.let { decodeColumn<List<String>>(it) }

    @ColumnTypeConverter
    fun fromGoalLimits(value: List<GoalLimit>): String = json.encodeToString(value)

    @ColumnTypeConverter
    fun toGoalLimits(value: String): List<GoalLimit> =
        decodeColumn<List<GoalLimit>>(value) ?: emptyList()

    @ColumnTypeConverter
    fun fromRecipeIngredients(value: List<RecipeIngredient>?): String? =
        value?.let { json.encodeToString(it) }

    @ColumnTypeConverter
    fun toRecipeIngredients(value: String?): List<RecipeIngredient>? =
        value?.let { decodeColumn<List<RecipeIngredient>>(it) }

    @ColumnTypeConverter
    fun fromToolCalls(value: List<ToolCall>?): String? = value?.let { json.encodeToString(it) }

    @ColumnTypeConverter
    fun toToolCalls(value: String?): List<ToolCall>? =
        value?.let { decodeColumn<List<ToolCall>>(it) }
}
