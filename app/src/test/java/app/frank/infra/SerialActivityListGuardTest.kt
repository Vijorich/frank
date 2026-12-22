package app.frank.infra

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Meta-guard for the serial test list. A real-activity test — one that declares or
 * inherits `createAndroidComposeRule<MainActivity>` — waits on the whole app-startup
 * chain, so a parallel fork's nativeruntime/sqlite init race can wedge it
 * (robolectric#10116 family). Both directions are checked: every concrete
 * real-activity class must be serial-listed or `VisualReviewGate`-wrapped, and every
 * pattern must still match a concrete class.
 *
 * The gate exemption is measured, not assumed: without `VISUAL_REVIEW` the runner
 * fires zero test events, and Gradle fails a selection that executes nothing
 * (`No tests found for given includes`, tried with `NavTransitionsWideVisualReview`).
 * That is why the wide review stays out of the file while its sibling
 * `NavTransitionsVisualReview` is listed for the VISUAL_REVIEW=1 pack.
 *
 * `app/build.gradle.kts` reads the same file; the last test pins that.
 */
class SerialActivityListGuardTest {

    private val sourceRoot = File("src/test/java")
    private val patternsFile = File("serial-activity-tests.txt")
    private val buildFile = File("build.gradle.kts")

    @Test
    fun `every real-activity test class is serial-listed or visual-gate wrapped`() {
        val patterns = serialPatterns()
        assertTrue("serial-activity-tests.txt is empty", patterns.isNotEmpty())

        val classes = testClasses()
        val offenders = classes
            .filter { !it.isAbstract && !it.isGated && usesActivityRule(it, classes) }
            .filterNot { decl -> patterns.any { globMatches(it, decl.path) } }
            .map { "${it.path}*" }

        assertTrue(
            "Real-activity tests missing from app/serial-activity-tests.txt " +
                "(list them, or wrap the class in VisualReviewGate): " +
                offenders.joinToString(),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `every serial pattern matches a concrete test class`() {
        val concretePaths = testClasses().filterNot { it.isAbstract }.map { it.path }
        val dead = serialPatterns().filter { pattern ->
            concretePaths.none { globMatches(pattern, it) }
        }

        assertTrue(
            "Serial patterns matching no concrete test class (renamed or deleted?): " +
                dead.joinToString(),
            dead.isEmpty(),
        )
    }

    @Test
    fun `gradle reads the serial list from the guarded file`() {
        assertTrue(
            "app/build.gradle.kts must read app/serial-activity-tests.txt",
            buildFile.readText().contains("serial-activity-tests.txt"),
        )
    }

    private fun serialPatterns(): List<String> = patternsFile.readLines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }

    /** `*` matches the rest of the path; every other character matches literally. */
    private fun globMatches(pattern: String, path: String): Boolean =
        Regex(
            "^" + Regex.escape(pattern).replace("*", "\\E.*\\Q") + "$",
        ).matches(path)

    private data class TestClass(
        /** Package path plus simple name, the form the patterns use. */
        val path: String,
        val isAbstract: Boolean,
        val isGated: Boolean,
        val supertypes: List<String>,
        val body: String,
    )

    /**
     * Every top-level class declaration, scanned per class rather than per file:
     * `AdaptiveNavTest.kt` and `NavTransitionsVisualReview.kt` each host an abstract
     * base plus the concrete classes that inherit its compose rule, so a file-level
     * `abstract class` check would hide them all.
     */
    private fun testClasses(): List<TestClass> = sourceRoot.walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        // Names the marker string; matching itself would be a false positive.
        .filter { it.name != "SerialActivityListGuardTest.kt" }
        .flatMap { declarationsIn(it) }
        .toList()

    private fun declarationsIn(file: File): List<TestClass> {
        val lines = file.readLines()
        val packagePath = lines.firstOrNull { it.startsWith("package ") }
            ?.removePrefix("package ")
            ?.trim()
            ?.replace('.', '/')
            .orEmpty()

        val starts = lines.indices.filter { declaration.find(lines[it])?.range?.first == 0 }

        return starts.mapIndexed { index, lineIndex ->
            val match = declaration.find(lines[lineIndex])!!
            val header = generateSequence(lineIndex - 1) { it - 1 }
                .takeWhile { it >= 0 && lines[it].trimStart().startsWith("@") }
                .map { lines[it].trim() }
                .toList()
            val end = starts.getOrElse(index + 1) { lines.size }
            TestClass(
                path = "$packagePath/${match.groupValues[2]}",
                isAbstract = match.groupValues[1].isNotEmpty(),
                isGated = header.any { it.contains("VisualReviewGate") },
                supertypes = supertypesOf(lines, lineIndex),
                body = lines.subList(lineIndex, end).joinToString("\n"),
            )
        }
    }

    /** `class Foo : Base(), Other` -> the constructor-less type names. */
    private fun supertypesOf(lines: List<String>, lineIndex: Int): List<String> {
        val declarationLine = lines[lineIndex]
        val head = if (declarationLine.trimEnd().endsWith(":")) {
            declarationLine + lines.getOrElse(lineIndex + 1) { "" }
        } else {
            declarationLine
        }
        return head.substringAfter(':', "")
            .split(',')
            .map { it.trim().substringBefore('(').substringBefore('<').trim() }
            .filter { it.isNotEmpty() }
    }

    /** The declared rule, or one inherited from a base class in the same test tree. */
    private fun usesActivityRule(
        decl: TestClass,
        classes: List<TestClass>,
        seen: MutableSet<String> = mutableSetOf(decl.path),
    ): Boolean {
        if (ACTIVITY_RULE in decl.body) return true
        return decl.supertypes.any { name ->
            val base = classes.firstOrNull { it.path.substringAfterLast('/') == name }
            base != null && seen.add(base.path) && usesActivityRule(base, classes, seen)
        }
    }

    private companion object {
        const val ACTIVITY_RULE = "createAndroidComposeRule<MainActivity>"
        val declaration = Regex("""^(abstract\s+)?class\s+(\w+)""")
    }
}
