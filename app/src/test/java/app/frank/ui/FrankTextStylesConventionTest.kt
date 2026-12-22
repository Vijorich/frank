package app.frank.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The `tnum` feature string has one home: [FrankTextStyles] in `ui/AppFonts.kt`.
 *  Hand-rolled `.copy(fontFeatureSettings = ...)` at call sites had already
 *  drifted into a dozen token variants with no shared rationale, so the
 *  convention is pinned here: the first stray assignment fails the build with
 *  its file and line. (Android's Paint.setFontFeatureSettings spells the call
 *  differently and is not TextStyle, so it does not trip this.) */
class FrankTextStylesConventionTest {

    @Test
    fun `fontFeatureSettings is assigned only inside AppFonts`() {
        val assignment = Regex("""fontFeatureSettings\s*=""")
        val offenders = File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { f ->
                f.readLines().mapIndexedNotNull { i, line ->
                    if (f.name != "AppFonts.kt" && assignment.containsMatchIn(line)) {
                        "${f.path}:${i + 1}"
                    } else {
                        null
                    }
                }
            }
            .sorted()
            .toList()
        assertTrue("raw fontFeatureSettings outside ui/AppFonts.kt: $offenders", offenders.isEmpty())
    }
}
