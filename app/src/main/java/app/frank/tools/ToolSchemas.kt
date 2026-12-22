package app.frank.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal object ToolSchemas {
    const val LOGGED_AT_DESC =
        "When this actually happened: omit to stamp now; never ask the user for the time. Accepts a full ISO 8601 " +
            "timestamp with an offset or Z, an offset-less local time like '2026-01-05T08:30', or a bare date " +
            "'YYYY-MM-DD' (local noon). Offset-less values are resolved in the user's saved timezone: pass the local " +
            "time exactly as given, never convert to UTC yourself. Call get_current_time if you need the local clock."

    const val IDEMPOTENCY_DESC =
        "Optional retry-safety key; the app derives a stable key from the content when omitted, so an identical " +
            "replay returns the original entry instead of duplicating it."

    /** Canonical household "reason" field text: every coach write records why it
     *  happened. Tool-specific wording stays inline where it is genuinely narrower
     *  (why a quantity changed, why a product merge is legitimate, ...). */
    const val REASON_DESC =
        "Why this change is made: recorded with it so the user can see the reason."

    /** Shared by every destructive tool in both registries: the call is refused
     *  until the model re-sends it with "confirm": true after asking the user.
     *  update_health_profile is deliberately NOT confirm-gated (a profile edit is
     *  reversible and its result echoes the previous list values), so it never
     *  carries this parameter. */
    val CONFIRM_DESC: JsonObject = bool(
        "Must be true to execute. This operation is destructive: ask the user first, wait for their next " +
            "message, then repeat this exact call with confirm: true. Without it the call is refused.",
    )

    /** The confirmation-independent argument identity used to match a request from the
     *  previous turn with a confirmed call in the current turn. Canonicalized so
     *  `250` and `250.0` (or reordered JSON keys) compare equal while strings and
     *  numbers stay distinct. */
    fun pendingRequest(name: String, args: JsonObject): PendingDestructive =
        PendingDestructive(name, canonicalArgs(JsonObject(args.filterKeys { it != "confirm" })))

    internal fun canonicalArgs(args: JsonObject): String = canonicalElement(args)

    private fun canonicalElement(element: JsonElement): String = when (element) {
        is JsonObject -> "{" + element.keys.sorted().joinToString(",") { key ->
            canonicalString(key) + ":" + canonicalElement(element.getValue(key))
        } + "}"

        is JsonArray -> "[" + element.joinToString(",") { canonicalElement(it) } + "]"

        JsonNull -> "null"

        is JsonPrimitive -> when {
            element.isString -> "s:" + canonicalString(element.content)
            element.content == "true" || element.content == "false" -> "b:" + element.content
            else -> element.content.toBigDecimalOrNull()
                ?.stripTrailingZeros()
                ?.toPlainString()
                ?.let { "n:$it" } ?: ("p:" + canonicalString(element.content))
        }
    }

    private fun canonicalString(value: String): String = value.length.toString() + ":" + value

    /** True when the tool's object schema declares the destructive `confirm` field;
     *  only such tools participate in the confirmation handshake. */
    fun declaresConfirm(parameters: JsonObject): Boolean =
        (parameters["properties"] as? JsonObject)?.containsKey("confirm") == true

    /** A missing or wrongly-shaped "confirm" (an object, an array) simply means
     *  not confirmed: it yields the refusal, never a cryptic cast error. The
     *  string "true" (case-insensitive) is tolerated alongside the boolean. */
    fun isConfirmed(args: JsonObject): Boolean {
        val confirm = args["confirm"] as? JsonPrimitive ?: return false
        return confirm.booleanOrNull == true ||
            confirm.contentOrNull?.equals("true", ignoreCase = true) == true
    }

    fun destructiveRefusal(what: String): String {
        // Both registries feed this: normalize to a lowercase gerund so the model
        // never sees "Refused: Deleting meal X" and "Refused: deleting recipes"
        // side by side. Matches CONFIRM_DESC: the user's next message is required.
        val action = what.replaceFirstChar(Char::lowercaseChar)
        return "Refused: $action is destructive and requires the user's explicit confirmation. " +
            "Ask the user and wait for their next message; only then repeat this exact call " +
            "with \"confirm\": true."
    }

    /** The executor-level answer to a `confirm: true` that arrives without a matching
     *  destructive request from the previous user turn (or after a refusal this turn). */
    const val SELF_CONFIRM_REFUSAL: String =
        "Refused: this destructive call is not confirmed yet. Ask the user and wait for " +
            "their next message, then repeat the same call with \"confirm\": true."

    fun obj(
        vararg props: Pair<String, JsonObject>,
        required: List<String> = emptyList()
    ): JsonObject =
        buildJsonObject {
            put("type", "object")
            put("additionalProperties", JsonPrimitive(false))
            putJsonObject("properties") {
                props.forEach { (k, v) -> put(k, v) }
            }
            if (required.isNotEmpty()) {
                putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
            }
        }

    fun num(
        desc: String,
        minimum: Double? = null,
        maximum: Double? = null,
        exclusiveMinimum: Double? = null,
    ): JsonObject =
        buildJsonObject {
            require(minimum == null || exclusiveMinimum == null) { "minimum and exclusiveMinimum are mutually exclusive" }
            put("type", "number")
            put("description", desc)
            if (exclusiveMinimum != null) put(
                "exclusiveMinimum",
                exclusiveMinimum
            ) else minimum?.let { put("minimum", it) }
            maximum?.let { put("maximum", it) }
        }

    fun int(
        desc: String,
        minimum: Int? = null,
        maximum: Int? = null,
        exclusiveMinimum: Int? = null,
    ): JsonObject =
        buildJsonObject {
            require(minimum == null || exclusiveMinimum == null) { "minimum and exclusiveMinimum are mutually exclusive" }
            put("type", "integer")
            put("description", desc)
            if (exclusiveMinimum != null) put(
                "exclusiveMinimum",
                exclusiveMinimum
            ) else minimum?.let { put("minimum", it) }
            maximum?.let { put("maximum", it) }
        }

    fun str(desc: String, enum: List<String>? = null): JsonObject =
        buildJsonObject {
            put("type", "string")
            put("description", desc)
            if (enum != null) putJsonArray("enum") { enum.forEach { add(JsonPrimitive(it)) } }
        }

    /** A string the model may set to JSON null to clear the stored value. With an
     *  enum, JsonNull is added as a member — enum validates exact membership and
     *  would otherwise reject the null the type list allows. */
    fun nullableStr(desc: String, enum: List<String>? = null): JsonObject =
        buildJsonObject {
            putJsonArray("type") { add(JsonPrimitive("string")); add(JsonPrimitive("null")) }
            put("description", desc)
            if (enum != null) putJsonArray("enum") {
                enum.forEach { add(JsonPrimitive(it)) }; add(
                JsonNull
            )
            }
        }

    /** An integer the model may set to JSON null to clear the stored value. */
    fun nullableInt(desc: String, maximum: Int? = null, exclusiveMinimum: Int? = null): JsonObject =
        buildJsonObject {
            putJsonArray("type") { add(JsonPrimitive("integer")); add(JsonPrimitive("null")) }
            put("description", desc)
            exclusiveMinimum?.let { put("exclusiveMinimum", it) }
            maximum?.let { put("maximum", it) }
        }

    fun bool(desc: String): JsonObject = buildJsonObject {
        put("type", "boolean")
        put("description", desc)
    }

    /** A boolean the model may set to JSON null to reset the field to its
     *  documented default. */
    fun nullableBool(desc: String): JsonObject = buildJsonObject {
        putJsonArray("type") { add(JsonPrimitive("boolean")); add(JsonPrimitive("null")) }
        put("description", desc)
    }

    fun arr(desc: String, items: JsonObject): JsonObject = buildJsonObject {
        put("type", "array")
        put("description", desc)
        put("items", items)
    }

    /** An array the model may set to JSON null (same as an empty array) to clear the stored list. */
    fun nullableArr(desc: String, items: JsonObject, maxItems: Int? = null): JsonObject =
        buildJsonObject {
            putJsonArray("type") { add(JsonPrimitive("array")); add(JsonPrimitive("null")) }
            put("description", desc)
            maxItems?.let { put("maxItems", it) }
            put("items", items)
        }

    // ---- Shared description text -------------------------------------------
    // Single homes for wording that was previously restated per tool (and was
    // drifting). Every tool def that changes because of these re-pins
    // deliberately via the PIN_TOOL_DIGESTS helper in ToolSchemasPinningTest.

    /** Windowed readers: one source instead of six drifting per-tool copies. */
    fun daysDesc(default: Int, min: Int, max: Int): String =
        "How many days ending at end_date to cover: a whole number between $min and $max (default $default)."

    const val END_DATE_DESC =
        "The last day (YYYY-MM-DD) in the diary's time zone; omit for today."

    /** Household plan day key. */
    const val DAY_DESC =
        "The day (YYYY-MM-DD); omit for today in the diary's time zone."

    /** Household meal slot; the enum is supplied by the caller. */
    const val SLOT_DESC = "Which meal of the day this call applies to."

    const val PRODUCT_NAME_DESC = "Product name as the user would say it"
    const val QTY_DESC = "Amount in the named unit"
    const val UNIT_DESC = "Unit for quantity: g, ml, piece, slice, cup…"

    /** Recipe/plan scope, shared by both needed-ingredients tools. */
    const val RECIPE_ID_SCOPE_DESC =
        "The recipe id from get_recipes (one scope only: recipe_id, or the plan via start_date/end_date)"
    const val PLAN_START_DESC =
        "Plan scope: only slots on or after this day (YYYY-MM-DD); omit for no lower bound; not with recipe_id"
    const val PLAN_END_DESC =
        "Plan scope: only slots on or before this day (YYYY-MM-DD); omit for no upper bound; not with recipe_id"
    const val PLAN_SEMANTICS_DESC =
        "Plan semantics: completed and skipped entries are skipped (only PLANNED meals are being made), " +
            "a recipe entry's servings scale its ingredient amounts from the recipe's stored servings " +
            "(missing yield means one whole dish), and coverage subtracts compatible active Shopping-list " +
            "quantities (g/kg and ml/l convert; a missing unit resolves to the product's default unit) " +
            "so the shortfall is what remains to buy."

    /** Recipe nutrition is stored for the whole dish; readers report per serving. */
    const val WHOLE_DISH_NOTE =
        "Nutrition values are for the whole dish, not per serving; get_recipe reports the per-serving values."

    /** Explicit-range readers share one cap so no range tool is unbounded. */
    const val MAX_RANGE_DAYS = 366

    /** A plain prefix marking every failure tool result, so the model never has
     *  to infer failure from prose tone. */
    const val ERROR_PREFIX = "Error: "

    fun nullableNum(
        desc: String,
        maximum: Double? = null,
        minimum: Double? = null,
        exclusiveMinimum: Double? = null,
    ): JsonObject =
        buildJsonObject {
            require(minimum == null || exclusiveMinimum == null) { "minimum and exclusiveMinimum are mutually exclusive" }
            putJsonArray("type") { add(JsonPrimitive("number")); add(JsonPrimitive("null")) }
            put("description", desc)
            // A nullable number keeps its historical 0.0 floor unless the caller says
            // otherwise: existing tool JSON must not shift under the pinning test.
            if (exclusiveMinimum != null) put(
                "exclusiveMinimum",
                exclusiveMinimum
            ) else put("minimum", minimum ?: 0.0)
            maximum?.let { put("maximum", it) }
        }
}
