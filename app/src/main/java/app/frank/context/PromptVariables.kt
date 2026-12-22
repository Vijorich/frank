package app.frank.context

import app.frank.nutrition.nf1

data class PromptVariables(
    val date: String = "",
    val timezone: String = "",
    val locale: String = "",
    val username: String = "",
    val age: Int? = null,
    val heightCm: Float? = null,
    val weightKg: Float? = null,
    val bmi: Float? = null,
    val sex: String = "",
    val activityLevel: String = "",
    val goalSentence: String? = null,
    val targetWeightKg: Float? = null,
    val diet: String = "",
    val allergies: List<String> = emptyList(),
    val healthConditions: List<String> = emptyList(),
    val likedFoods: List<String> = emptyList(),
    val dislikedFoods: List<String> = emptyList(),
    val memoryBlock: String = "",
    val weeklySnapshot: String? = null,
    val widgetsStatus: String = "",
) {
    companion object {

        fun resolve(template: String, vars: PromptVariables): String =
            VARIABLE_PATTERN.replace(template) { match ->
                valuesOf(vars)[match.groupValues[1]] ?: ""
            }

        fun catalog(): Map<String, String> = buildMap {
            put("{{USERNAME}}", "User's name from the health profile.")
            put("{{AGE}}", "User's age in years.")
            put("{{HEIGHT_CM}}", "User's height in centimetres.")
            put("{{WEIGHT_KG}}", "User's current weight in kilograms.")
            put("{{BMI}}", "Body mass index computed from height and weight.")
            put("{{SEX}}", "User's biological sex.")
            put("{{ACTIVITY_LEVEL}}", "User's self-reported activity level.")
            put("{{GOAL}}", "The full weight-goal sentence.")
            put("{{TARGET_WEIGHT_KG}}", "Goal weight in kilograms (number only).")
            put("{{DIET}}", "The user's stated eating pattern (vegetarian, vegan, …).")
            put("{{ALLERGIES}}", "Comma-separated list of allergies.")
            put("{{HEALTH_CONDITIONS}}", "Comma-separated list of health conditions.")
            put("{{LIKED_FOODS}}", "Comma-separated list of foods the user likes.")
            put("{{DISLIKED_FOODS}}", "Comma-separated list of foods the user dislikes.")
            put("{{MEMORY}}", "The rendered coach-memory facts block.")
            put("{{DATE}}", "Today's date in the diary's time zone.")
            put("{{TIMEZONE}}", "The diary's time zone.")
            put("{{LOCALE}}", "The app's current locale.")
            put("{{WEEKLY_SNAPSHOT}}", "The computed weekly nutrition summary text.")
            put("{{WIDGETS_STATUS}}", "Whether in-chat widgets are enabled.")
        }

        private val VARIABLE_PATTERN = Regex("\\{\\{([A-Z0-9_]+)\\}\\}")

        private fun valuesOf(vars: PromptVariables): Map<String, String> = linkedMapOf(
            "USERNAME" to sanitizeLine(vars.username),
            "AGE" to (vars.age?.toString() ?: ""),
            "HEIGHT_CM" to formatOneDecimal(vars.heightCm),
            "WEIGHT_KG" to formatOneDecimal(vars.weightKg),
            "BMI" to formatOneDecimal(vars.bmi),
            "SEX" to sanitizeLine(vars.sex),
            "ACTIVITY_LEVEL" to sanitizeLine(vars.activityLevel),
            "GOAL" to (vars.goalSentence?.let { sanitizeLine(it) } ?: ""),
            "TARGET_WEIGHT_KG" to formatOneDecimal(vars.targetWeightKg),
            "DIET" to sanitizeLine(vars.diet),
            "ALLERGIES" to vars.allergies.joinToString(", ") { sanitizeLine(it) },
            "HEALTH_CONDITIONS" to vars.healthConditions.joinToString(", ") { sanitizeLine(it) },
            "LIKED_FOODS" to vars.likedFoods.joinToString(", ") { sanitizeLine(it) },
            "DISLIKED_FOODS" to vars.dislikedFoods.joinToString(", ") { sanitizeLine(it) },
            "MEMORY" to vars.memoryBlock,
            "DATE" to sanitizeLine(vars.date),
            "TIMEZONE" to sanitizeLine(vars.timezone),
            "LOCALE" to sanitizeLine(vars.locale),
            "WEEKLY_SNAPSHOT" to (vars.weeklySnapshot ?: ""),
            "WIDGETS_STATUS" to sanitizeLine(vars.widgetsStatus),
        )
    }
}

/** One-decimal figure for the prompt: [nf1]'s machine rule (ASCII, half-up,
 *  trailing zeros dropped, `0` for a value that rounds to zero) rather than
 *  `String.format("%.1f")`, whose half-even rounding could print `-0.0` into the
 *  coach's context. */
fun formatOneDecimal(value: Float?): String =
    value?.let { nf1(it.toDouble()) } ?: ""

internal fun sanitizeLine(value: String): String = value.replace(SANITIZE_PATTERN, " ").trim()

internal val SANITIZE_PATTERN = Regex("[\\p{Cntrl}\\p{Zl}\\p{Zp}\\u200B-\\u200D\\uFEFF]")
