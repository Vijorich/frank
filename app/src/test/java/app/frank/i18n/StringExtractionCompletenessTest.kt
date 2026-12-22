package app.frank.i18n

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StringExtractionCompletenessTest {

    // \b so a helper whose name merely ends in Text (argText("birth_date")) is not
    // mistaken for a Compose Text("…") literal.
    private val rawTextLiteral = Regex("""\bText\(\s*"(?!\$\{)""")
    private val rStringRef = Regex("""\bR\.(?:string|plurals)\.([a-zA-Z0-9_]+)""")
    private val xmlStringRef = Regex("""@(?:string|plurals)/([a-zA-Z0-9_]+)""")

    @Test
    fun `no raw Text literals in main sources`() {
        val root = File("src/main/java")
        assertTrue("main source root missing: ${root.absolutePath}", root.isDirectory)
        val violations = mutableListOf<String>()
        root.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            f.readLines().forEachIndexed { i, line ->
                if (rawTextLiteral.containsMatchIn(line)) {
                    violations += "${f.relativeTo(root)}:${i + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue(
            "Found raw Text(\"…\") literals — move them to strings.xml:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private val tagRegex = Regex("""<(?:string|plurals)\b[^>]*>""")
    private val nameRegex = Regex("""\bname="([^"]+)"""")
    private val notTranslatableRegex = Regex("""translatable="false"""")

    @Test
    fun `russian strings mirror english (translatable=false excluded)`() {
        val en = stringNames(File("src/main/res/values/strings.xml"))
        val ru = stringNames(File("src/main/res/values-ru/strings.xml"))
        val missingInRu = en.filterValues { it }.keys - ru.keys
        val extraInRu = ru.keys - en.keys
        assertTrue(
            "Keys present in values/strings.xml but missing in values-ru/ (non-translatable excluded):\n" +
                missingInRu.joinToString("\n"),
            missingInRu.isEmpty(),
        )
        assertTrue(
            "Keys present in values-ru/strings.xml but not in values/strings.xml:\n" +
                extraInRu.joinToString("\n"),
            extraInRu.isEmpty(),
        )
    }

    @Test
    fun `every string in values is referenced in main sources or resources`() {
        val defined = stringNames(File("src/main/res/values/strings.xml")).keys
        val referenced = mutableSetOf<String>()
        File("src/main/java").walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            rStringRef.findAll(f.readText()).forEach { referenced += it.groupValues[1] }
        }
        (File("src/main/res").walkTopDown().filter { it.extension == "xml" && !it.name.equals("strings.xml") } +
            sequenceOf(File("src/main/AndroidManifest.xml"))).forEach { f ->
            if (f.isFile) {
                xmlStringRef.findAll(f.readText()).forEach { referenced += it.groupValues[1] }
            }
        }
        val unused = defined - referenced
        assertTrue(
            "Unused strings in values/strings.xml:\n" + unused.joinToString("\n"),
            unused.isEmpty(),
        )
    }

    private val rDrawableRef = Regex("""\bR\.drawable\.([a-zA-Z0-9_]+)""")
    private val xmlDrawableRef = Regex("""@drawable/([a-zA-Z0-9_]+)""")

    @Test
    fun `every drawable resource is referenced in main sources or resources`() {
        val defined = File("src/main/res/drawable").listFiles()
            .orEmpty()
            .filter { it.extension == "xml" }
            .map { it.nameWithoutExtension }
            .toSet()
        val referenced = mutableSetOf<String>()
        File("src/main/java").walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            rDrawableRef.findAll(f.readText()).forEach { referenced += it.groupValues[1] }
        }
        (File("src/main/res").walkTopDown().filter { it.extension == "xml" } +
            sequenceOf(File("src/main/AndroidManifest.xml"))).forEach { f ->
            if (f.isFile) {
                xmlDrawableRef.findAll(f.readText()).forEach { referenced += it.groupValues[1] }
            }
        }
        val unused = defined - referenced
        assertTrue(
            "Unused drawables in res/drawable:\n" + unused.joinToString("\n"),
            unused.isEmpty(),
        )
    }

    @Test
    fun `ui resources avoid em dash`() {
        val root = File("src/main/res")
        val violations = mutableListOf<String>()
        listOf("values", "values-ru").forEach { locale ->
            val file = File(root, "$locale/strings.xml")
            file.readLines().forEachIndexed { index, line ->
                if (line.contains('\u2014')) violations += "$locale:${index + 1}"
            }
        }
        assertTrue("U+2014 in UI resources: ${violations.joinToString()}", violations.isEmpty())
    }

    @Test
    fun `formatting layer resolves unit labels from string resources`() {
        val formatters = listOf(
            "src/main/java/app/frank/nutrition/Units.kt",
            "src/main/java/app/frank/nutrition/MeasurementFormat.kt",
        )
        val cyrillic = Regex("[\\u0400-\\u04FF]")
        val violations = mutableListOf<String>()
        formatters.forEach { path ->
            File(path).readLines().forEachIndexed { index, line ->
                if (cyrillic.containsMatchIn(line)) violations += "$path:${index + 1}: ${line.trim()}"
            }
        }
        assertTrue(
            "Unit labels are hard-coded in the formatting layer instead of resolved from " +
                "resources:\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )

        val labelsSource = File("src/main/java/app/frank/nutrition/UnitLabels.kt").readText()
        val unitKeys = listOf(
            "unit_kg", "unit_lb", "unit_cm", "unit_in", "unit_min", "unit_hour",
            "unit_kcal", "unit_bpm", "unit_ms", "unit_vo2",
        )
        unitKeys.forEach { key ->
            assertTrue(
                "UnitLabels.kt does not resolve R.string.$key",
                labelsSource.contains("R.string.$key"),
            )
        }
    }

    /** Key → true when it still needs a translation (no translatable="false"). */
    private fun stringNames(file: File): Map<String, Boolean> {
        assertTrue("strings file missing: ${file.absolutePath}", file.isFile)
        return file.readLines().flatMap { line ->
            tagRegex.findAll(line).map { tag ->
                val name = nameRegex.find(tag.value)?.groupValues?.get(1)
                    ?: error("tag without name in $file: $tag")
                name to !notTranslatableRegex.containsMatchIn(tag.value)
            }
        }.toMap()
    }
}