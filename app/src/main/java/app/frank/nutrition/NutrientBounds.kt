package app.frank.nutrition

/** The accepted maximum for each nutrient field, in one table: the coach's write paths,
 *  the ops layer's re-validation and the import path all read it instead of re-stating
 *  "field -> limit" beside every parse. A missing entry means the field is not bounded.
 *
 *  An unknown field name is deliberately unbounded rather than an error: the table only
 *  guards the fields some write path bounds, and a name it does not know (a future field,
 *  a read-only label) must not turn into a 0..0 window. */
object NutrientBounds {

    /** The table itself, exposed to the test that pins it: a changed maximum must fail
     *  the mapping test instead of being read back from the table it is meant to guard. */
    internal val maxima: Map<String, Double> = mapOf(
        "calories" to NutritionLimits.MAX_CALORIES,
        "protein_g" to NutritionLimits.MAX_MACRO_G,
        "carbs_g" to NutritionLimits.MAX_MACRO_G,
        "fat_g" to NutritionLimits.MAX_MACRO_G,
        "fiber_g" to NutritionLimits.MAX_MACRO_G,
        "sugar_g" to NutritionLimits.MAX_MACRO_G,
        "caffeine_mg" to NutritionLimits.MAX_CAFFEINE_MG,
        "sodium_mg" to NutritionLimits.MAX_SODIUM_MG,
        "saturated_fat_g" to NutritionLimits.MAX_MACRO_G,
        "added_sugar_g" to NutritionLimits.MAX_MACRO_G,
        // A portion's quantity is unit-relative, but it shares the grams ceiling.
        "quantity" to NutritionLimits.MAX_GRAMS_G,
        "grams" to NutritionLimits.MAX_GRAMS_G,
        // Goal targets are their own bound family: a daily ceiling is a target, not a
        // single entry, and the tool names the field `daily_*`.
        "daily_calories" to NutritionLimits.MAX_CALORIES,
        "daily_protein_g" to NutritionLimits.MAX_GOAL_G,
        "daily_carbs_g" to NutritionLimits.MAX_GOAL_G,
        "daily_fat_g" to NutritionLimits.MAX_GOAL_G,
        "daily_fiber_g" to NutritionLimits.MAX_GOAL_G,
        "daily_sugar_g" to NutritionLimits.MAX_GOAL_G,
        "daily_caffeine_mg" to NutritionLimits.MAX_GOAL_MG,
        "daily_sodium_mg" to NutritionLimits.MAX_GOAL_MG,
        "daily_water_ml" to 100_000.0,
    )

    /** The ceiling for [field], or null when the field is unbounded. */
    fun maxOf(field: String): Double? = maxima[field]

    /** [value] when it is inside 0..max (NaN and the infinities are rejected because
     *  `value in 0.0..max` is false for them); throws [IllegalArgumentException] naming
     *  [field] and the bound otherwise. A field with no entry is unbounded. */
    fun requireValue(field: String, value: Double): Double {
        val max = maxOf(field) ?: return value
        if (value !in 0.0..max) {
            throw IllegalArgumentException("$field out of range (0..${nf(max)}): ${nf(value)}")
        }
        return value
    }

    /** [requireValue] with the null case kept null, so a call site can stay an expression:
     *  `calories = NutrientBounds.require("calories", row.d("calories"))`. */
    fun require(field: String, value: Double?): Double? = value?.let { requireValue(field, it) }
}
