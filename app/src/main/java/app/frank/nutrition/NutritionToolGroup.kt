package app.frank.nutrition

import app.frank.llm.ToolDef
import app.frank.llm.ToolFunctionDef
import app.frank.tools.DestructiveRefusal
import app.frank.tools.ToolSchemas
import app.frank.tools.i
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.ZoneId

abstract class NutritionToolGroup(
    protected val repo: NutritionRepository,
    protected val widgets: WidgetsDisplayPort,
) {
    protected fun def(name: String, description: String, parameters: JsonObject): ToolDef =
        ToolDef(
            function = ToolFunctionDef(
                name = name,
                description = description,
                parameters = parameters
            )
        )

    protected fun zone(): ZoneId = repo.zone()

    protected fun widget(uri: String): String? = if (widgets.isEnabled()) uri else null

    protected fun resolveLoggedAt(raw: String?): Pair<String, String> {
        val tzConfigured = repo.settings.value.timezone != null
        var note = ""
        if (raw == null) {
            if (!tzConfigured) {
                note =
                    "\n\nNote: no timezone is set, so today's date is read in the device timezone (" + zone().id + "). Set one with set_timezone."
            }
            return Instant.now().toString() to note
        }
        val parsed = resolveWriteLoggedAt(raw, zone())
        val extra = if (parsed.usedProfileTimezone && !tzConfigured) {
            "\n\nNote: " + raw + " carries no UTC offset and no timezone is set, so it was read in the device timezone (" + zone().id + ")."
        } else ""
        return parsed.instant.toString() to extra
    }

    /** Destructive-op gate shared with the household registry: see [ToolSchemas.isConfirmed].
     *  The turn-level rejection of a self-issued `confirm: true` is enforced by the tool
     *  executors ([app.frank.tools.ConfirmationGateState]), which hold the turn's state —
     *  a tool has no view of the turn it is running in. */
    protected fun requireConfirmed(args: JsonObject, what: String) {
        if (!ToolSchemas.isConfirmed(args)) throw DestructiveRefusal(refusal(what))
    }

    protected fun refusal(what: String): String = ToolSchemas.destructiveRefusal(what)

    /** A date the model passed must be a real calendar date: "2026-02-30" matches the
     *  shape but no such day exists, and downstream readers (diary routing, day-key
     *  lookups) parse it with [java.time.LocalDate.parse], which throws. */
    protected fun validateDate(s: String): String {
        val match = Regex("(\\d{4})-(\\d{2})-(\\d{2})").matchEntire(s)
            ?: throw IllegalArgumentException("Invalid date format, expected YYYY-MM-DD: $s")
        val (year, month, day) = match.destructured
        if (!isRealCalendarDate(year.toInt(), month.toInt(), day.toInt())) {
            throw IllegalArgumentException("Invalid date (that calendar date does not exist): $s")
        }
        return s
    }

    /** Case-insensitive on purpose: several sibling enums (metric, unit, view)
     *  already tolerate casing, and a schema-constrained model still
     *  occasionally emits "Breakfast". */
    protected fun validateMealType(t: String): String {
        val lowered = t.lowercase()
        if (lowered !in setOf("breakfast", "lunch", "dinner", "snack")) {
            throw IllegalArgumentException("Invalid meal_type: $t (expected breakfast, lunch, dinner, or snack)")
        }
        return lowered
    }

    /**
     * Read-tool integer with its schema bounds re-checked. A schema only constrains
     * providers that validate arguments; on a lenient gateway an out-of-bounds
     * days/limit would silently widen a window or load an unbounded list instead of
     * erroring like the bounds in the description promise. Nutrient and goal bounds are
     * not here: [NutrientBounds] is their one table.
     */
    protected fun JsonObject.boundedInt(key: String, default: Int, range: IntRange): Int {
        val v = i(key) ?: default
        if (v !in range) throw IllegalArgumentException("$key out of range (${range.first}..${range.last}): $v")
        return v
    }
}
