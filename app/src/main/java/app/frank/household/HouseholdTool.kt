package app.frank.household

import app.frank.llm.ToolDef
import app.frank.llm.ToolFunctionDef
import app.frank.nutrition.nf
import app.frank.nutrition.roundTo
import app.frank.tools.DestructiveRefusal
import app.frank.tools.LocalToolRegistry
import app.frank.tools.Tool
import app.frank.tools.ToolResult
import app.frank.tools.ToolSchemas
import app.frank.tools.str
import kotlinx.serialization.json.JsonObject

interface HouseholdTool : Tool {
    override suspend fun execute(args: JsonObject): HouseholdToolResult
}

typealias HouseholdToolResult = ToolResult

typealias HouseholdToolRegistry = LocalToolRegistry<HouseholdTool>

// Shared helpers for the household tool groups.

internal fun def(name: String, description: String, parameters: JsonObject): ToolDef =
    ToolDef(
        function = ToolFunctionDef(
            name = name,
            description = description,
            parameters = parameters
        )
    )

/** Destructive-op gate, mirror of [app.frank.nutrition.NutritionToolGroup.requireConfirmed]:
 *  an unconfirmed call is refused. The turn-level rejection of a self-issued
 *  `confirm: true` lives in the tool executors, which hold the turn's state. */
internal fun requireConfirmed(args: JsonObject, what: String) {
    if (!ToolSchemas.isConfirmed(args)) throw DestructiveRefusal(refusal(what))
}

internal fun requireReasonForChange(args: JsonObject): String = requireReason(
    args,
    "Missing required field: reason. Every coach change records why it happened; the user sees it with the change",
)

internal fun requireReasonForShopping(args: JsonObject): String = requireReason(
    args,
    "Missing required field: reason. Every coach change records why it happened; the user sees it in the Shopping list",
)

private fun requireReason(args: JsonObject, message: String): String =
    args.str("reason")?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException(message)

internal fun refusal(what: String): String = ToolSchemas.destructiveRefusal(what)

/** Strictly positive, matching the schema's exclusiveMinimum and the ops layer. */
internal fun bounded(v: Double): Double {
    if (v !in 0.0..MAX_QUANTITY || v == 0.0) {
        throw IllegalArgumentException("quantity must be positive and at most ${MAX_QUANTITY.toLong()}: ${nf(v)}")
    }
    return v
}

internal fun qtyText(quantity: Double, unit: String?): String =
    HouseholdRepository.formatQuantity(quantity) + unit?.let { " $it" }.orEmpty()

/** Deterministic content key for the household create tools: a model replay of the
 *  same call returns the original row instead of duplicating it, mirroring
 *  [app.frank.nutrition.NutritionRepository.autoKey]. Numbers are rounded to the
 *  stored precision (0.30000000000000004 and 0.3 are the same amount) and the
 *  reason is deliberately NOT part of the key: rewording why the same thing was
 *  added must not double-add it. */
internal fun contentKey(prefix: String, vararg parts: Any?): String {
    val joined = parts.joinToString("\u0000") { part ->
        when (part) {
            null -> ""
            is Double -> roundTo(part, 1).toString()
            is Float -> roundTo(part.toDouble(), 1).toString()
            else -> part.toString()
        }
    }
    val hash = java.security.MessageDigest.getInstance("SHA-256")
        .digest(joined.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    return "auto:$prefix:$hash"
}

internal const val MAX_QUANTITY = 100_000.0
