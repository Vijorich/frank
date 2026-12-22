package app.frank.tools

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The contract of the shared argument layer: the three states never collapse, and the
 * strict/lenient split stays visible (tool arguments fail loudly, OFF payloads read as
 * null). Null policies are asserted per policy because the same JSON null means
 * different things to different tools.
 */
class JsonArgsTest {

    private val args = buildJsonObject {
        put("text", "2000")
        put("word", "abc")
        put("number", 42)
        put("explicit_null", JsonNull)
        put("object", buildJsonObject { put("k", "v") })
    }

    @Test
    fun `absent explicit null and value never collapse`() {
        val absent = args.arg("missing") { it.strictIntOrNull() }
        val nulled = args.arg("explicit_null") { it.strictIntOrNull() }
        val value = args.arg("number") { it.strictIntOrNull() }
        assertTrue(absent is Arg.Absent)
        assertTrue(nulled is Arg.Null)
        assertEquals(Arg.Value(42), value)
    }

    @Test
    fun `keep treats an explicit null like an absent key`() {
        val absent: Int? = args.arg("missing") { it.strictIntOrNull() }
            .resolve(NullPolicy.KEEP, current = 7)
        val nulled: Int? = args.arg("explicit_null") { it.strictIntOrNull() }
            .resolve(NullPolicy.KEEP, current = 7)
        assertEquals(7, absent)
        assertEquals(7, nulled)
    }

    @Test
    fun `clear erases on an explicit null and keeps on an absent key`() {
        val absent: Int? = args.arg("missing") { it.strictIntOrNull() }
            .resolve(NullPolicy.CLEAR, current = 7, onNull = null)
        val nulled: Int? = args.arg("explicit_null") { it.strictIntOrNull() }
            .resolve(NullPolicy.CLEAR, current = 7, onNull = null)
        val value: Int? = args.arg("number") { it.strictIntOrNull() }
            .resolve(NullPolicy.CLEAR, current = 7, onNull = null)
        assertEquals(7, absent)
        assertNull(nulled)
        assertEquals(42, value)
    }

    @Test
    fun `reset restores the default only for an explicit null`() {
        val absent: Int? = args.arg("missing") { it.strictIntOrNull() }
            .resolve(NullPolicy.RESET, current = 7, onNull = 21)
        val nulled: Int? = args.arg("explicit_null") { it.strictIntOrNull() }
            .resolve(NullPolicy.RESET, current = 7, onNull = 21)
        assertEquals(7, absent)
        assertEquals(21, nulled)
    }

    @Test
    fun `strict reads reject a JSON object while lenient reads return null`() {
        // Tool arguments are model-authored: a field of the wrong shape must error.
        assertThrows(IllegalArgumentException::class.java) { args.str("object") }
        assertThrows(IllegalArgumentException::class.java) { args.d("object") }
        // Open Food Facts payloads are untrusted: a changed shape reads as absent.
        assertNull(args.lenientText("object"))
        assertNull(args.lenientText("missing"))
        assertEquals("2000", args.lenientText("text"))
    }

    @Test
    fun `a wrongly typed primitive decodes to null so the call site can reject it`() {
        // Strict reads fail loudly on a JSON object or array (asserted above); a
        // primitive of the wrong shape decodes to null instead, and the call site
        // decides whether that is an error. A numeric-looking string still parses,
        // exactly as the readers this layer replaced did.
        assertEquals(Arg.Value(null), args.arg("word") { it.strictDoubleOrNull() })
        assertEquals(Arg.Value(2000.0), args.arg("text") { it.strictDoubleOrNull() })
    }

    @Test
    fun `required fails on absent and on explicit null with the call site message`() {
        // `required` is the non-null arm, so the decoder yields a String; absent and
        // explicit null never reach it (arg maps them to Arg.Absent / Arg.Null).
        val missing = assertThrows(IllegalArgumentException::class.java) {
            args.arg("missing") { it.strictStringOrNull()!! }.required { "text is required" }
        }
        val nulled = assertThrows(IllegalArgumentException::class.java) {
            args.arg("explicit_null") { it.strictStringOrNull()!! }.required { "text is required" }
        }
        assertEquals("text is required", missing.message)
        assertEquals("text is required", nulled.message)
        assertEquals("2000", args.arg("text") { it.strictStringOrNull()!! }.required { "required" })
    }
}
