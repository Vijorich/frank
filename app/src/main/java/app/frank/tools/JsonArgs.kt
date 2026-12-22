package app.frank.tools

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The one reading layer for JSON an agent or a third party hands the app.
 *
 * Two shapes of read live here on purpose:
 *
 *  - **Strict** ([str], [d], [i], [b], `strict*OrNull`): they call `jsonPrimitive`, so a
 *    JSON object or array is an error. Tool arguments are model-authored, and a field of
 *    the wrong shape must fail loudly instead of being skipped.
 *  - **Lenient** ([lenientText], [lenientChild]): the cast is soft, so a non-primitive
 *    reads as null. Open Food Facts payloads are untrusted; one field changing shape must
 *    not break the whole product.
 *
 * The split is deliberate — do not collapse it into one behaviour.
 */

internal fun JsonElement.strictStringOrNull(): String? = jsonPrimitive.contentOrNull

internal fun JsonElement.strictDoubleOrNull(): Double? = jsonPrimitive.doubleOrNull

internal fun JsonElement.strictIntOrNull(): Int? = jsonPrimitive.intOrNull

internal fun JsonElement.strictBooleanOrNull(): Boolean? = jsonPrimitive.booleanOrNull

internal fun JsonObject.str(key: String): String? = this[key]?.strictStringOrNull()

internal fun JsonObject.d(key: String): Double? = this[key]?.strictDoubleOrNull()

internal fun JsonObject.i(key: String): Int? = this[key]?.strictIntOrNull()

internal fun JsonObject.b(key: String): Boolean? = this[key]?.strictBooleanOrNull()

internal fun JsonObject.lenientText(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.lenientChild(key: String): JsonObject? = this[key] as? JsonObject

/**
 * A tool argument in its three distinguishable states. The state stays explicit and
 * the meaning of an explicit null is decided at the call site through [resolve] or
 * [required].
 */
internal sealed interface Arg<out T> {
    /** The key is not in the object at all. */
    data object Absent : Arg<Nothing>

    /** The key is present with an explicit JSON null. */
    data object Null : Arg<Nothing>

    data class Value<out T>(val value: T) : Arg<T>
}

/** The one argument decoder: absent, explicit null and value never collapse here. */
internal fun <T> JsonObject.arg(key: String, decode: (JsonElement) -> T): Arg<T> =
    when (val element = this[key]) {
        null -> Arg.Absent
        else -> if (element is JsonNull) Arg.Null else Arg.Value(decode(element))
    }

/** What an explicit JSON null means to the tool that reads the argument. */
internal enum class NullPolicy {
    /** A JSON null is the same as an omitted key. */
    KEEP,

    /** A JSON null erases the stored value; the call site passes null as `onNull`. */
    CLEAR,

    /** A JSON null restores a default; the call site passes that default as `onNull`. */
    RESET,
}

/**
 * Applies the call site's [NullPolicy]: an absent key always keeps [current].
 * [NullPolicy.CLEAR] call sites pass null as [onNull]; [NullPolicy.RESET] call sites
 * pass the default. A present value, however decoded and validated, wins.
 */
internal fun <T> Arg<T>.resolve(policy: NullPolicy, current: T, onNull: T = current): T =
    when (this) {
        is Arg.Absent -> current
        is Arg.Null -> if (policy == NullPolicy.KEEP) current else onNull
        is Arg.Value -> value
    }

/** A required argument: absent and explicit null both fail with the call site's message. */
internal fun <T : Any> Arg<T>.required(onMissing: () -> String): T =
    when (this) {
        is Arg.Absent, is Arg.Null -> throw IllegalArgumentException(onMissing())
        is Arg.Value -> value
    }

/** A required, non-blank string argument: absent, null or blank is a loud error. */
internal fun requireStr(args: JsonObject, key: String): String =
    args.str(key)?.takeIf { it.isNotBlank() }
        ?: throw IllegalArgumentException("Missing required field: $key")
