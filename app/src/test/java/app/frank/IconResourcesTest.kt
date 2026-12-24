package app.frank

import android.app.Application
import android.graphics.drawable.VectorDrawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Launcher icon resources must inflate: malformed pathData in a vector drawable
 *  passes AAPT2 and even Robolectric's lenient vector inflation, but throws in
 *  android.util.PathParser on device and breaks the icon. These tests enforce the
 *  real pathData grammar on every path of every icon vector. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IconResourcesTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `adaptive icon inflates`() {
        assertNotNull(app().getDrawable(R.mipmap.ic_launcher))
    }

    @Test
    fun `launcher foreground inflates`() {
        val d = app().getDrawable(R.drawable.ic_launcher_foreground)
        assertTrue(d is VectorDrawable)
        assertEquals(108, d!!.intrinsicWidth)
        assertEquals(108, d.intrinsicHeight)
    }

    @Test
    fun `launcher monochrome inflates`() {
        val d = app().getDrawable(R.drawable.ic_launcher_monochrome)
        assertTrue(d is VectorDrawable)
        assertEquals(108, d!!.intrinsicWidth)
    }

    @Test
    fun `launcher background color resolves`() {
        assertEquals(
            0xFF17330C.toInt(),
            app().getColor(R.color.ic_launcher_background)
        )
    }

    @Test
    fun `monochrome silhouette matches foreground geometry`() {
        fun paths(res: Int): List<String> {
            val parser = app().resources.getXml(res)
            val out = mutableListOf<String>()
            while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG &&
                    parser.name == "path"
                ) {
                    parser.getAttributeValue(
                        "http://schemas.android.com/apk/res/android",
                        "pathData"
                    )?.let(out::add)
                }
            }
            return out
        }

        assertEquals(
            paths(R.drawable.ic_launcher_foreground),
            paths(R.drawable.ic_launcher_monochrome)
        )
    }

    @Test
    fun `icon path data grammar is valid`() {
        val problems = mutableListOf<String>()
        for (res in intArrayOf(
            R.drawable.ic_launcher_foreground,
            R.drawable.ic_launcher_monochrome
        )) {
            val parser = app().resources.getXml(res)
            var pathIndex = -1
            while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != org.xmlpull.v1.XmlPullParser.START_TAG) continue
                if (parser.name != "path") continue
                pathIndex++
                val d = parser.getAttributeValue(
                    "http://schemas.android.com/apk/res/android",
                    "pathData"
                )
                    ?: continue
                val errors = PathDataGrammar.validate(d)
                if (errors.isNotEmpty()) {
                    problems += "res #${res} path[$pathIndex] '${d.take(40)}…': ${
                        errors.joinToString(
                            "; "
                        )
                    }"
                }
            }
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }
}

/** Strict subset of android.util.PathParser: commands with exact argument counts,
 *  arc flags restricted to 0/1, path must start with a move. */
private object PathDataGrammar {
    private val ARGS = mapOf(
        'M' to 2, 'L' to 2, 'H' to 1, 'V' to 1, 'C' to 6, 'S' to 4,
        'Q' to 4, 'T' to 2, 'A' to 7, 'Z' to 0,
    )

    fun validate(d: String): List<String> {
        val errors = mutableListOf<String>()
        val tokens = Regex("[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?")
            .findAll(d).map { it.value }.toList()
        if (tokens.isEmpty() || tokens[0].length != 1 || tokens[0][0] !in "Mm") {
            errors.add("must start with M/m, starts with '${tokens.firstOrNull()?.take(12)}'")
            return errors
        }
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.length != 1 || t[0].uppercaseChar() !in ARGS.keys) {
                errors.add("unexpected token '$t' at $i")
                i++
                continue
            }
            val cmd = t[0].uppercaseChar()
            val n = ARGS.getValue(cmd)
            i++
            val args = mutableListOf<Float>()
            repeat(n) {
                if (i >= tokens.size || tokens[i].length == 1 && tokens[i][0].isLetter()) {
                    errors.add("$t: expected $n args, got ${args.size}")
                    args.clear()
                    return@repeat
                }
                args.add(tokens[i].toFloat()); i++
            }
            if (cmd == 'A' && args.size == n) {
                if (args[3].toInt() !in 0..1 || args[4].toInt() !in 0..1) {
                    errors.add("A: flags must be 0/1, got ${args[3]},${args[4]}")
                }
            }
        }
        return errors
    }
}
