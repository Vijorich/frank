package app.frank.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic GitHub-style fallback avatar inputs. */
class ProfileAvatarIdenticonTest {

    @Test
    fun `identicon is deterministic for a normalized name`() {
        val a = identiconSpec("  Ada Lovelace ")
        val b = identiconSpec("ada lovelace")
        assertEquals(a.hueDegrees, b.hueDegrees, 0f)
        assertTrue(a.cells.contentEquals(b.cells))
    }

    @Test
    fun `different names produce different patterns`() {
        val a = identiconSpec("Ada")
        val b = identiconSpec("Grace")
        assertTrue(a.cells.contentEquals(b.cells).not() || a.hueDegrees != b.hueDegrees)
    }

    @Test
    fun `identicon always renders at least one cell`() {
        listOf("", "   ", "Alex", "Мария", "a-b-c", "123").forEach { name ->
            assertTrue(name, identiconSpec(name).cells.any { it })
        }
    }

    @Test
    fun `hue stays inside the color circle`() {
        listOf("Alex", "Ada Lovelace", "Мария", "123").forEach { name ->
            val hue = identiconSpec(name).hueDegrees
            assertTrue("$name: $hue", hue >= 0f && hue < 360f)
        }
    }

    @Test
    fun `identicon uses a 5 by 3 half-grid`() {
        assertEquals(15, identiconSpec("Ada").cells.size)
    }
}
