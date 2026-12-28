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

/** Launcher and notification icon resources must inflate: malformed pathData in
 *  a vector drawable passes AAPT2 and even Robolectric's lenient vector
 *  inflation, but throws in android.util.PathParser on device and breaks the
 *  icon. These tests enforce the real pathData grammar on every path of every
 *  icon vector. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IconResourcesTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun resourcePathData(res: Int): List<String> {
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

    private fun resourceFillColors(res: Int): List<String> {
        val parser = app().resources.getXml(res)
        val out = mutableListOf<String>()
        while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG &&
                parser.name == "path"
            ) {
                parser.getAttributeValue(
                    "http://schemas.android.com/apk/res/android",
                    "fillColor"
                )?.let(out::add)
            }
        }
        return out
    }

    private fun pathCommands(d: String): List<Pair<Char, List<Float>>> {
        val argsCount = mapOf(
            'M' to 2, 'L' to 2, 'H' to 1, 'V' to 1, 'C' to 6, 'S' to 4,
            'Q' to 4, 'T' to 2, 'A' to 7, 'Z' to 0,
        )
        val tokens = Regex("[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?")
            .findAll(d).map { it.value }.toList()
        val out = mutableListOf<Pair<Char, List<Float>>>()
        var i = 0
        while (i < tokens.size) {
            val cmd = tokens[i++].single()
            check(cmd.isUpperCase()) { "expected absolute command, got $cmd" }
            val args = List(argsCount.getValue(cmd)) { tokens[i++].toFloat() }
            out += cmd to args
        }
        return out
    }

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
    fun `notification small icon inflates`() {
        val d = app().getDrawable(R.drawable.ic_stat_frank)
        assertTrue(d is VectorDrawable)
        assertEquals(24, d!!.intrinsicWidth)
        assertEquals(24, d.intrinsicHeight)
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
        assertEquals(
            resourcePathData(R.drawable.ic_launcher_foreground),
            resourcePathData(R.drawable.ic_launcher_monochrome)
        )
    }

    @Test
    fun `launcher mark keeps v7 33dp safe zone reserve`() {
        for (res in intArrayOf(
            R.drawable.ic_launcher_foreground,
            R.drawable.ic_launcher_monochrome
        )) {
            for (d in resourcePathData(res)) {
                var hasOuterArc = false
                for ((cmd, args) in pathCommands(d)) {
                    when (cmd) {
                        'M', 'L' -> {
                            val dx = args[0] - 54f
                            val dy = args[1] - 54f
                            assertTrue(
                                "endpoint (${args[0]},${args[1]}) outside 33dp safe zone",
                                dx * dx + dy * dy <= 33f * 33f
                            )
                        }
                        'A' -> {
                            val rx = args[0]
                            val ry = args[1]
                            assertTrue(
                                "arc radii must not exceed the v7 outer radius 31, got $rx/$ry",
                                rx <= 31f + 0.001f && ry <= 31f + 0.001f
                            )
                            if (Math.abs(rx - 31f) < 0.001f && Math.abs(ry - 31f) < 0.001f) {
                                hasOuterArc = true
                            }
                            val dx = args[5] - 54f
                            val dy = args[6] - 54f
                            assertTrue(
                                "arc endpoint (${args[5]},${args[6]}) outside 33dp safe zone",
                                dx * dx + dy * dy <= 33f * 33f
                            )
                        }
                        'Z' -> Unit
                        else -> fail("unexpected launcher path command $cmd")
                    }
                }
                assertTrue("every leaf must keep the r=31 outer arc", hasOuterArc)
            }
        }
    }

    @Test
    fun `notification glyph is a uniform 10_31 scale of launcher mark`() {
        val foreground = resourcePathData(R.drawable.ic_launcher_foreground)
        val notification = resourcePathData(R.drawable.ic_stat_frank)
        assertEquals(foreground.size, notification.size)
        val scale = 10f / 31f
        fun tx(v: Float): Float = 12f + (v - 54f) * scale
        fun radius(v: Float): Float = v * scale
        for (i in foreground.indices) {
            val a = pathCommands(foreground[i])
            val b = pathCommands(notification[i])
            assertEquals("path $i command count", a.size, b.size)
            for (j in a.indices) {
                val (ca, aa) = a[j]
                val (cb, ab) = b[j]
                assertEquals("path $i command $j", ca, cb)
                assertEquals("path $i command $j arg count", aa.size, ab.size)
                when (ca) {
                    'M', 'L' -> {
                        assertEquals("path $i cmd $j x", tx(aa[0]), ab[0], 0.002f)
                        assertEquals("path $i cmd $j y", tx(aa[1]), ab[1], 0.002f)
                    }
                    'A' -> {
                        assertEquals("path $i cmd $j rx", radius(aa[0]), ab[0], 0.002f)
                        assertEquals("path $i cmd $j ry", radius(aa[1]), ab[1], 0.002f)
                        assertEquals("path $i cmd $j rotation", aa[2], ab[2], 0.0001f)
                        assertEquals("path $i cmd $j large arc flag", aa[3], ab[3], 0.0001f)
                        assertEquals("path $i cmd $j sweep flag", aa[4], ab[4], 0.0001f)
                        assertEquals("path $i cmd $j x", tx(aa[5]), ab[5], 0.002f)
                        assertEquals("path $i cmd $j y", tx(aa[6]), ab[6], 0.002f)
                    }
                    'Z' -> Unit
                    else -> fail("unexpected notification path command $ca")
                }
            }
        }
    }

    @Test
    fun `notification small icon is a white single-colour silhouette`() {
        val fills = resourceFillColors(R.drawable.ic_stat_frank)
        assertEquals(3, fills.size)
        assertTrue(fills.all { it.equals("#FFFFFFFF", ignoreCase = true) })
    }

    @Test
    fun `icon path data grammar is valid`() {
        val problems = mutableListOf<String>()
        for (res in intArrayOf(
            R.drawable.ic_launcher_foreground,
            R.drawable.ic_launcher_monochrome,
            R.drawable.ic_stat_frank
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
