package app.frank.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The APK ships two jtokkit BPE tables (`cl100k_base`, `o200k_base`);
 * `app/build.gradle.kts` filters the two legacy vocabularies out of packaging (~720 KB
 * of the download size). A source that asks for a filtered table still compiles and
 * still passes JVM tests — the unit-test classpath carries every table — and then
 * throws on a device, inside the history trimmer, where the only defence left is a
 * user-visible provider error. So all three sides are pinned here: no main source may
 * request a dropped table (by constant, by name, by model or through the eager
 * registry), the build drops exactly those two paths, and `o200k` must stay packaged
 * (counting o200k-era models with cl100k over-counts Russian text by ~60 %).
 */
class JtokkitPackagingGuardTest {

    private val mainSources = File("src/main/java")
    private val buildFile = File("build.gradle.kts")

    @Test
    fun `no main source asks for an encoding the apk does not ship`() {
        // P50K_EDIT loads the same p50k_base file; getEncoding("p50k_base") and
        // getEncodingForModel() resolve by name; newDefaultEncodingRegistry() registers
        // every EncodingType eagerly, so one call would load both dropped vocabularies.
        val forbidden = listOf(
            "P50K_BASE",
            "P50K_EDIT",
            "R50K_BASE",
            "newDefaultEncodingRegistry",
            "getEncodingForModel",
            "getEncoding(\"",
        )
        val offenders = mainSources.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .mapNotNull { file ->
                val code = codeOf(file)
                val hits = forbidden.filter { code.contains(it) }
                if (hits.isEmpty()) null else "${file.name}: $hits"
            }
            .toList()

        assertTrue(
            "Main sources ask for a jtokkit table that packaging excludes " +
                "(selectEncoding may return cl100k_base or o200k_base only): " +
                offenders.joinToString(),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `build drops exactly the two legacy tables`() {
        // An exact set, not a substring: a wildcard such as `com/knuddels/jtokkit/**`
        // would also swallow o200k_base and this test is what makes that visible.
        assertEquals(
            listOf(
                "com/knuddels/jtokkit/p50k_base.tiktoken",
                "com/knuddels/jtokkit/r50k_base.tiktoken",
            ),
            jtokkitExcludes(),
        )
    }

    /** The `excludes +=` arguments that target jtokkit, in build-file order. */
    private fun jtokkitExcludes(): List<String> = buildFile.readLines()
        .filterNot { it.trimStart().startsWith("//") }
        .filter { it.contains("excludes +=") && it.contains("jtokkit") }
        .map { line -> Regex(""""([^"]+)"""").find(line)?.groupValues?.get(1).orEmpty() }
        .filter { it.isNotEmpty() }
        .sorted()

    /**
     * Source with comment lines removed: the surrounding KDoc names the dropped tables,
     * and a comment must neither trip the guard nor satisfy it.
     */
    private fun codeOf(file: File): String = file.readLines()
        .filterNot { line ->
            val trimmed = line.trimStart()
            trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")
        }
        .joinToString("\n")
}
