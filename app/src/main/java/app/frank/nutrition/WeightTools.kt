package app.frank.nutrition

import app.frank.tools.ToolSchemas
import app.frank.tools.str
import kotlinx.serialization.json.JsonObject
import java.util.Locale

/** Body-weight writes merged into measurement tools; this group keeps only the
 *  display-unit pair (weight in kg|lb, lengths in cm|in) that every reader and
 *  writer honours. */
class WeightTools(repo: NutritionRepository, widgets: WidgetsDisplayPort) :
    NutritionToolGroup(repo, widgets) {

    val tools: List<NutritionTool> = listOf(SetUnits())

    /** One pair for both display units: weight (kg|lb) and length (cm|in). The
     *  weight preference has no app default (logging body weight then needs an
     *  explicit unit), the length preference falls back to the device locale's
     *  default — null clears each back to exactly that. A call with neither field
     *  is the read: it echoes both units instead of writing. */
    private inner class SetUnits : NutritionTool {
        override val name = "set_units"
        override val def = def(
            "set_units",
            "Set or read the display units: body weight in 'kg' or 'lb', lengths in 'cm' or 'in'. Call it " +
                "with neither argument to READ the current settings: the result echoes both units and what a " +
                "cleared preference means. To change one, pass only that unit; JSON null resets it to the app " +
                "default (a cleared weight unit means log_measurement for body weight then needs an explicit " +
                "unit; a cleared length unit means the device locale decides).",
            ToolSchemas.obj(
                "weight" to ToolSchemas.nullableStr(
                    "Weight unit: 'kg' or 'lb'. Null resets it to the unset default.",
                    enum = listOf("kg", "lb"),
                ),
                "length" to ToolSchemas.nullableStr(
                    "Length unit: 'cm' or 'in'. Null resets it to the device locale's default.",
                    enum = listOf("cm", "in"),
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val setWeight = args.containsKey("weight")
            val setLength = args.containsKey("length")
            // No field at all is the read arm, not a mistake: an empty call
            // echoes both units instead of writing.
            if (!setWeight && !setLength) return NutritionToolResult(unitsText())
            val weight = args.str("weight")
            if (setWeight && weight != null && !isWeightUnit(weight)) {
                throw IllegalArgumentException("weight must be 'kg' or 'lb'")
            }
            val length = args.str("length")
            if (setLength && length != null && !NutritionFormats.isLengthUnit(length)) {
                throw IllegalArgumentException("length must be 'cm' or 'in'")
            }
            repo.updateSettings {
                it.copy(
                    weightUnit = if (setWeight) weight else it.weightUnit,
                    lengthUnit = if (setLength) length else it.lengthUnit,
                )
            }
            return NutritionToolResult("Units updated.\n" + unitsText())
        }
    }

    /** Both current preferences, one per line, each reset spelled out: the model
     *  must know that a cleared weight unit means logging body weight needs an
     *  explicit one. */
    private fun unitsText(): String {
        val weight = repo.settings.value.weightUnit
        val length = repo.settings.value.lengthUnit
        val weightLine = if (weight == null) {
            "Weight unit: not set (logging body weight needs an explicit unit)."
        } else {
            "Weight unit: $weight."
        }
        val lengthLine = if (length == null) {
            "Length unit: app default (" + NutritionFormats.defaultLengthUnit(Locale.getDefault()) + ")."
        } else {
            "Length unit: $length."
        }
        return weightLine + "\n" + lengthLine
    }
}
