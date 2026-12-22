package app.frank.tools

import app.frank.llm.ToolCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject

/** The outcome every tool executor maps into its result type. */
data class ToolCallOutcome(
    val text: String,
    val isError: Boolean,
    val widgetUri: String? = null,
    val structuredContent: JsonObject? = null,
)

/** Cap on one tool result's text. A 366-day range read can produce hundreds of
 *  thousands of characters that then ride every later request of the conversation;
 *  the model can always narrow the range or query for the rest. */
internal const val MAX_TOOL_RESULT_CHARS = 20_000

/** Adds [ToolSchemas.ERROR_PREFIX] unless the text already carries it, so the prefix
 *  is applied exactly once no matter how many layers normalize the same result. */
internal fun ensureErrorPrefix(text: String): String =
    if (text.startsWith(ToolSchemas.ERROR_PREFIX)) text else ToolSchemas.ERROR_PREFIX + text

/** The one text cap for tool results: applied here, at the single dispatch funnel, so
 *  no executor can flood the history window. */
internal fun capToolResultText(text: String): String {
    if (text.length <= MAX_TOOL_RESULT_CHARS) return text
    val omitted = text.length - MAX_TOOL_RESULT_CHARS
    return text.take(MAX_TOOL_RESULT_CHARS) +
        "\n…[$omitted more characters omitted — narrow the range or query]"
}

/** The one dispatch path shared by the nutrition and household tool executors:
 *  readiness await, arguments parse, self-confirm refusal, registry lookup and the
 *  exception ladder, all in one place so a confirmation-policy change cannot be
 *  made twice. [T] is the registry's tool type ([app.frank.nutrition.NutritionTool],
 *  [app.frank.household.HouseholdTool]); [executeTool] adapts its result.
 *
 *  Every failure leaves here with [ToolSchemas.ERROR_PREFIX] and every result passes
 *  [capToolResultText], so both guarantees hold for all tools at once. */
suspend fun <T : Tool> dispatchToolCall(
    call: ToolCall,
    gate: ConfirmationGateState,
    json: Json,
    awaitReady: suspend () -> Unit,
    toolFor: (String) -> T?,
    executeTool: suspend (T, JsonObject) -> ToolCallOutcome,
): ToolCallOutcome = withContext(Dispatchers.IO) {
    // One exit point: prefix failures and bound the text without repeating either at
    // every return below.
    fun finish(outcome: ToolCallOutcome): ToolCallOutcome {
        val text = if (outcome.isError) ensureErrorPrefix(outcome.text) else outcome.text
        return outcome.copy(text = capToolResultText(text))
    }

    awaitReady()
    val name = call.function.name
    val args = try {
        json.parseToJsonElement(call.function.arguments).jsonObject
    } catch (e: Exception) {
        return@withContext finish(
            ToolCallOutcome(
                "invalid arguments JSON: " + e.message,
                isError = true,
            )
        )
    }
    val tool = toolFor(name)
        ?: return@withContext finish(
            ToolCallOutcome("unknown tool: $name", isError = true)
        )
    val schema = tool.def.function.parameters
    validateUnknownArguments(schema, args)?.let { problem ->
        return@withContext finish(ToolCallOutcome(problem, isError = true))
    }
    val destructive = ToolSchemas.declaresConfirm(schema)
    val pending = ToolSchemas.pendingRequest(name, args)
    // Only tools whose schema declares the destructive `confirm` field participate
    // in the two-turn handshake; a stray confirm on a read tool is reported as an
    // unknown argument above and cannot poison a pending confirmation.
    if (destructive && ToolSchemas.isConfirmed(args) && !gate.consumeConfirmation(pending)) {
        gate.markRefused(pending)
        return@withContext finish(
            ToolCallOutcome(ToolSchemas.SELF_CONFIRM_REFUSAL, isError = true)
        )
    }
    val outcome = try {
        executeTool(tool, args)
    } catch (e: DestructiveRefusal) {
        gate.markRefused(pending)
        ToolCallOutcome(e.message ?: "refused", isError = true)
    } catch (e: IllegalArgumentException) {
        ToolCallOutcome(e.message ?: "invalid request", isError = true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ToolCallOutcome(e.message ?: "tool failed", isError = true)
    }
    finish(outcome)
}

/** Rejects unknown argument keys against a schema that declares
 *  `additionalProperties: false`, recursively through object properties and array
 *  items. Type/required validation stays in the tool readers so their messages remain
 *  the specific corrective ones. */
internal fun validateUnknownArguments(
    schema: JsonObject,
    args: JsonObject,
    path: String = "",
): String? {
    val properties = schema["properties"] as? JsonObject ?: return null
    val extra = args.keys.filter { it !in properties.keys }
    val closed = (schema["additionalProperties"] as? JsonPrimitive)?.booleanOrNull == false
    if (extra.isNotEmpty() && closed) {
        val label = if (extra.size == 1) "argument" else "arguments"
        val joined = extra.joinToString(", ") { key -> path + key }
        return "Unknown $label: $joined. Use only the documented fields for this tool."
    }
    for ((key, value) in args) {
        val propertySchema = properties[key] as? JsonObject ?: continue
        val problem = when (value) {
            is JsonObject -> validateUnknownArguments(propertySchema, value, "$path$key.")
            is JsonArray -> validateArrayArguments(propertySchema, value, "$path$key")
            else -> null
        }
        if (problem != null) return problem
    }
    return null
}

private fun validateArrayArguments(
    propertySchema: JsonObject,
    array: JsonArray,
    path: String,
): String? {
    val itemSchema = propertySchema["items"] as? JsonObject ?: return null
    for ((index, item) in array.withIndex()) {
        if (item is JsonObject) {
            validateUnknownArguments(itemSchema, item, "$path[$index].")?.let { return it }
        }
    }
    return null
}
