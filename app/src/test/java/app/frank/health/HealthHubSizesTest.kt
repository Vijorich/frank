package app.frank.health

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.DayTotals
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.WeightEntry
import app.frank.ui.Dimens
import app.frank.ui.FrankTheme
import app.frank.ui.LocalWidthClass
import app.frank.settings.ThemeMode
import app.frank.ui.WidthClass
import app.frank.ui.currentWidthClass
import app.frank.visual.writePng
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Size matrix for the health hub: one hand-built [HealthUiState] rendered at
 * four window widths and at the Android "large" font scale, asking the question
 * "are the cards stable in their sizes?". Stability here means:
 *
 * - side-by-side tiles end on the same bottom line (flush rows);
 * - widths follow the grid contract: compact primary full width with even
 *   halves, medium/expanded one row split 1.4:1:1, content capped at 640dp;
 * - tiles respect their minimum heights;
 * - a recomposition reproduces every card exactly.
 *
 * The screen renders through [HealthContent] with fixed state (the preview's
 * seam), so no store timing can enter the geometry. The 2000dp viewport keeps
 * the whole hub inside the window: card bounds outside the viewport read
 * clipped, which would hide a ragged row. Each size writes a full-length PNG to
 * `build/visual-review/health-sizes/` for eyeballing and prints a `HUBGEOM`
 * line with every card's size. `-mdpi` pins 1dp to 1px so the reported numbers
 * read as dp values.
 *
 * `LocalWidthClass` is provided explicitly: only MainActivity does it in
 * production, and the composition local defaults to COMPACT, which would render
 * the wide qualifiers with the compact grid.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w412dp-h2000dp-mdpi")
class HealthHubSizesTest {

    @get:Rule
    val rule = createComposeRule()

    private val state = HealthUiState(
        profileName = "Alex",
        goals = NutritionGoals(
            dailyCalories = 2200.0,
            dailyProteinG = 140.0,
            dailyCarbsG = 210.0,
            dailyFatG = 70.0,
            dailyWaterMl = 2500,
        ),
        latestWeight = WeightEntry(id = "w1", weightG = 81_400.0, loggedAtIso = "2026-09-20T06:30:00Z"),
        settings = NutritionSettings(timezone = "UTC", waterTrackingEnabled = true),
        todayTotals = DayTotals(calories = 1450.0, proteinG = 92.0, carbsG = 160.0, fatG = 48.0),
        todayMealCount = 3,
        todayWaterMl = 1200,
    )

    private var density = 1f
    private var widthClass = WidthClass.COMPACT

    /** Bumped to force a real re-measure pass for the determinism check: the
     *  rule's activity rejects a second setContent. */
    private val renderPass = mutableStateOf(0)

    @Test
    @Config(qualifiers = "w360dp-h2000dp-mdpi")
    fun `compact 360dp`() = runSize("w360")

    @Test
    fun `phone 412dp`() = runSize("w412")

    @Test
    @Config(qualifiers = "w600dp-h2000dp-mdpi")
    fun `medium 600dp`() = runSize("w600")

    @Test
    @Config(qualifiers = "w840dp-h2000dp-mdpi")
    fun `expanded 840dp`() = runSize("w840")

    /** Large Android font (1.3): the grid keeps its rows below 1.3, so this is
     *  the tightest text size that still exercises the side-by-side tiles. */
    @Test
    @Config(qualifiers = "w360dp-h2000dp-mdpi", fontScale = 1.3f)
    fun `compact 360dp large font`() = runSize("w360_fs13")

    @Test
    @Config(qualifiers = "w360dp-h2000dp-mdpi", fontScale = 1.3f)
    fun `hub destination titles do not ellipsize at large font`() {
        setHubContent()
        val layouts = mutableListOf<TextLayoutResult>()
        val action = rule.onNodeWithText("Health Connect", useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
        action?.invoke(layouts)
        assertTrue("no text layout result", layouts.isNotEmpty())
        assertFalse("Health Connect title is ellipsized", layouts.single().hasVisualOverflow)
    }

    @Test
    fun `profile initial stays out of the merged tile announcement`() {
        setHubContent()
        val spoken = rule.onNodeWithTag("health-profile-row")
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .map { it.text }
        assertFalse("decorative initial announced", spoken.any { it == "A" })
    }

    // Run one size

    private fun runSize(label: String) {
        renderPass.value = 0
        setHubContent()

        val wide = widthClass != WidthClass.COMPACT
        val bounds = TAGS.associateWith { measure(it) }
        val screenW = rule.onRoot().fetchSemanticsNode().boundsInRoot.width

        fun dp(v: Float) = v * density
        val contentW = minOf(screenW, dp(640f))
        // Outer gutter follows the width class: 16dp compact, 24dp wide.
        val gutter = dp(if (widthClass == WidthClass.COMPACT) 16f else 24f)
        val rowW = contentW - 2 * gutter
        val gap = dp(8f)
        val wideSplit = rowW - 2 * gap
        val primaryW = if (wide) wideSplit * 1.4f / 3.4f else rowW
        val secondaryW = if (wide) wideSplit / 3.4f else (rowW - gap) / 2f
        val pairW = (rowW - gap) / 2f

        println(
            "HUBGEOM[$label] class=$widthClass density=$density screen=${screenW.roundToInt()}px " +
                TAGS.joinToString(" ") { "$it=${fmt(bounds.getValue(it))}" },
        )

        // Violations collect here so one run reports every broken expectation
        // (and always writes its screenshot), not just the first one.
        val problems = mutableListOf<String>()
        fun violation(message: String) {
            problems += "[$label] $message"
        }
        fun near(what: String, actual: Float, expected: Float) {
            if (abs(actual - expected) > PX_TOL) {
                violation("$what: ${actual.roundToInt()}px, expected ${expected.roundToInt()}px")
            }
        }
        fun atLeast(what: String, actual: Float, min: Float) {
            if (actual < min - PX_TOL) {
                violation("$what: ${actual.roundToInt()}px, below the ${min.roundToInt()}px minimum")
            }
        }
        fun flush(rowName: String, tags: List<String>) {
            val heights = tags.map { bounds.getValue(it).height }
            if (heights.max() - heights.min() > FLUSH_TOL) {
                violation("$rowName is not flush: ${heights.map { it.roundToInt() }}")
            }
        }

        // Flush rows: tiles sharing a row end on the same bottom line. Compact
        // stacks each primary on its own row, so only its secondary pairs share.
        flush("Tracking row", listOf("health-measurements-row", "health-analytics-row"))
        if (wide) {
            flush(
                "You row",
                listOf("health-profile-row", "health-goals-row", "health-health-connect-row"),
            )
            flush(
                "Planning row",
                listOf("health-menu-plan-row", "health-shopping-list-row", "health-recipes-row"),
            )
        } else {
            flush("You secondaries", listOf("health-goals-row", "health-health-connect-row"))
            flush("Planning secondaries", listOf("health-shopping-list-row", "health-recipes-row"))
        }

        // Widths follow the grid contract. DataPanel carries its own 16dp gutter,
        // so the hero card spans the same row width as the water row and tiles.
        val hero = bounds.getValue("health-hero")
        near("hero width", hero.width, rowW)
        near("hero centering", hero.left, (screenW - contentW) / 2f + gutter)
        near("water row width", bounds.getValue("healthWaterRow").width, rowW)
        near("profile tile width", bounds.getValue("health-profile-row").width, primaryW)
        near("menu plan tile width", bounds.getValue("health-menu-plan-row").width, primaryW)
        listOf(
            "health-goals-row" to secondaryW,
            "health-health-connect-row" to secondaryW,
            "health-shopping-list-row" to secondaryW,
            "health-recipes-row" to secondaryW,
            "health-measurements-row" to pairW,
            "health-analytics-row" to pairW,
        ).forEach { (tag, expected) ->
            near("$tag width", bounds.getValue(tag).width, expected)
        }
        if (wide) {
            listOf(
                "You row" to listOf("health-profile-row", "health-goals-row", "health-health-connect-row"),
                "Planning row" to listOf("health-menu-plan-row", "health-shopping-list-row", "health-recipes-row"),
            ).forEach { (rowName, tags) ->
                val sum = tags.sumOf { bounds.getValue(it).width.toDouble() }.toFloat() + 2 * gap
                near("$rowName total width", sum, rowW)
            }
        } else {
            // Side-by-side tiles are separated by exactly the seam, nothing wider.
            listOf(
                "health-goals-row" to "health-health-connect-row",
                "health-measurements-row" to "health-analytics-row",
                "health-shopping-list-row" to "health-recipes-row",
            ).forEach { (left, right) ->
                near(
                    "$left -> $right seam",
                    bounds.getValue(right).left - bounds.getValue(left).right,
                    gap,
                )
            }
        }

        // Minimum heights hold for every card.
        atLeast("profile tile height", bounds.getValue("health-profile-row").height, dp(Dimens.hubTilePrimaryMinHeight.value))
        atLeast("menu plan tile height", bounds.getValue("health-menu-plan-row").height, dp(Dimens.hubTilePrimaryMinHeight.value))
        SECONDARY_TAGS.forEach { tag ->
            atLeast("$tag height", bounds.getValue(tag).height, dp(Dimens.hubTileSecondaryMinHeight.value))
        }

        // A re-measure pass reproduces every card exactly.
        renderPass.value = 1
        rule.waitForIdle()
        val recomposed = TAGS.associateWith { measure(it) }
        TAGS.forEach { tag ->
            val before = bounds.getValue(tag)
            val after = recomposed.getValue(tag)
            if (
                before.left.roundToInt() != after.left.roundToInt() ||
                before.top.roundToInt() != after.top.roundToInt() ||
                before.width.roundToInt() != after.width.roundToInt() ||
                before.height.roundToInt() != after.height.roundToInt()
            ) {
                violation("$tag moved across passes: ${fmt(before)} -> ${fmt(after)}")
            }
        }

        // Visual evidence for the eyeball pass: one full-length shot per size.
        capture(label)

        assertTrue(
            "health hub size discipline broken:\n" + problems.joinToString("\n"),
            problems.isEmpty(),
        )
    }

    // Composition

    private fun setHubContent() {
        rule.setContent {
            val current = currentWidthClass()
            val d = LocalDensity.current
            CompositionLocalProvider(LocalWidthClass provides current) {
                FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                    SideEffect {
                        widthClass = current
                        density = d.density
                    }
                    Box(
                        // Reading the pass counter inside the measure block makes
                        // the bump invalidate and redo the whole measure pass.
                        Modifier.layout { measurable, constraints ->
                            val pass = renderPass.value
                            val placeable = measurable.measure(constraints)
                            check(pass >= 0)
                            layout(constraints.maxWidth, placeable.height) {
                                placeable.placeRelative(0, 0)
                            }
                        },
                    ) {
                        HealthContent(
                            state = state,
                            onOpenProfile = {},
                            onOpenGoals = {},
                            onOpenMeasurements = {},
                            onOpenNutrition = {},
                            onOpenAnalytics = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun measure(tag: String): Rect =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    // Evidence

    private fun fmt(rect: Rect): String = "${rect.width.roundToInt()}x${rect.height.roundToInt()}"

    private fun capture(name: String) {
        val target = writePng(
            Paths.get("build", "visual-review", "health-sizes"),
            name,
            rule.onRoot().captureToImage().asAndroidBitmap(),
        )
        println("HUBSHOT: ${target.toAbsolutePath()} ${Files.size(target)} bytes")
    }

    companion object {
        private const val PX_TOL = 2f
        private const val FLUSH_TOL = 1f

        private val TOP_TAGS = listOf(
            "health-hero",
            "healthWaterRow",
            "health-profile-row",
            "health-goals-row",
            "health-health-connect-row",
        )
        private val TRACKING_ROW = listOf("health-measurements-row", "health-analytics-row")
        private val PLANNING_ROW = listOf(
            "health-menu-plan-row",
            "health-shopping-list-row",
            "health-recipes-row",
        )

        private val SECONDARY_TAGS = listOf(
            "health-goals-row",
            "health-health-connect-row",
            "health-measurements-row",
            "health-analytics-row",
            "health-shopping-list-row",
            "health-recipes-row",
        )

        private val TAGS = TOP_TAGS + TRACKING_ROW + PLANNING_ROW
    }
}
