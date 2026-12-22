package app.frank.chatwidgets

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.settings.LocalDateFormat
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The bundled renderer's cross-card contracts: URI registration, block order,
 * the narrow transcript slot, tap-through routing and the no-click empty state.
 * Per-card rendering lives in the `*WidgetTest` suites; payload samples live in
 * `BundledWidgetSamples.kt`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BundledWidgetsTest : BundledWidgetHarness() {

    /** Records the routes fired through [WidgetNav] so tap-through tests can assert them. */
    private class RecordingNav {
        val diaryDays = mutableListOf<String?>()
        var analytics = 0
            private set
        var measurements = 0
            private set

        fun nav() = WidgetNav(
            openDiary = { diaryDays += it },
            openAnalytics = { analytics++ },
            openMeasurements = { measurements++ },
        )

        fun reset() {
            diaryDays.clear()
            analytics = 0
            measurements = 0
        }
    }

    private lateinit var switchable: MutableState<Pair<String, String>>

    /** One composition, then switch uri/payload between cases. */
    private fun setSwitchableWidget(
        uri: String,
        json: String,
        nav: WidgetNav = WidgetNav.NoOp,
    ) {
        switchable = mutableStateOf(uri to json)
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                val (currentUri, currentJson) = switchable.value
                BundledWidget(currentUri, currentJson, nav)
            }
        }
    }

    private fun switchWidget(uri: String, json: String) {
        switchable.value = uri to json
        rule.waitForIdle()
    }

    @Test
    fun `unknown uris are not handled by the bundled renderer`() {
        val handled = isBundledWidget("ui://srv/custom.html")
        assertFalse(handled)
    }

    @Test
    fun `summary puts the calorie block before the chart`() {
        setWidget(BundledWidgetUris.SUMMARY_WIDGET_URI, SUMMARY_JSON)
        // The figures first, then the chart that puts them in context.
        assertAbove("2,000 2,200", "Calories per day")
    }

    @Test
    fun `trends puts the range switch and the calorie block before the chart`() {
        setWidget(BundledWidgetUris.TRENDS_WIDGET_URI, trendsJson(defaultRange = 14))
        // Title, then the range switch, then the figures, then the chart.
        assertAbove("7 d", "2,000 2,200")
        assertAbove("2,000 2,200", "Calories per day")
    }

    /** The first line is drawn above the second one. */
    @OptIn(ExperimentalTestApi::class)
    private fun assertAbove(upper: String, lower: String) {
        val upperTop = rule.onNodeWithText(upper, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.top
        val lowerTop = rule.onNodeWithText(lower, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.top
        assertTrue("\"$upper\" should sit above \"$lower\"", upperTop < lowerTop)
    }

    @Test
    fun `summary card text survives a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(BundledWidgetUris.SUMMARY_WIDGET_URI, SUMMARY_JSON)
        // The title owns the card's width: at 320dp it used to collapse to
        // "Nutrition su…" while the meta line survived whole.
        assertNoEllipsis("Nutrition summary")
        assertNoEllipsis("2,000 2,200")
        assertNoEllipsis("150 160")
        assertNoEllipsis("40")
    }

    @Test
    fun `goal progress card text survives a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_JSON)
        assertNoEllipsis("Goal progress")
        assertNoEllipsis("1,980 2,200")
        assertNoEllipsis("148 160")
        assertNoEllipsis("231 220")
    }

    @Test
    fun `trends card title and range selector survive a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(BundledWidgetUris.TRENDS_WIDGET_URI, trendsJson(defaultRange = 14))
        assertNoEllipsis("Trends")
        assertNoEllipsis("Calories per day")
        assertNoEllipsis("14 of 14 days logged")
        // The range switch sits on its own row under the title, so it stays
        // tappable and readable at the narrowest width.
        assertRangeChipsInNarrowSlot()
    }

    @Test
    fun `weight trends card title and range selector survive a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(
            BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI,
            WEIGHT_TRENDS_JSON,
        )
        assertNoEllipsis("Weight")
        assertRangeChipsInNarrowSlot()
    }

    /** The three range chips of the narrow slot, one node each. */
    private fun assertRangeChipsInNarrowSlot() {
        listOf("7 d", "14 d", "30 d").forEach { chip ->
            rule.onAllNodes(
                hasText(chip) and hasAnyAncestor(hasTestTag(NarrowSlotTag)),
                useUnmergedTree = true,
            ).assertCountEquals(1)
        }
    }

    @Test
    fun `hero card text survives a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, NUTRITION_HERO_JSON)
        assertNoEllipsis("Today's nutrition")
        assertNoEllipsis("1,600 2,200")
        assertNoEllipsis("148 160")
        assertNoEllipsis("175 220")
    }

    /**
     * The date lines, at the width where they are longest.
     *
     * A date now follows the user's date setting in full, so it is materially
     * longer than the old `d MMM` form and a line-budget limit would cut it. The
     * width heuristic above cannot tell a wrapped line from a cut one, so each
     * assertion asks the card's own text layout how much of the string it shows.
     */
    @Test
    fun `summary date range survives a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(BundledWidgetUris.SUMMARY_WIDGET_URI, SUMMARY_JSON)
        // The longest date line on any card: a full range plus the logged-days
        // caption, in the setting the harness pins.
        assertDateLineNotTruncated("10.07.2026 – 11.07.2026 · 2 days logged")
    }

    @Test
    fun `summary date range survives a 320dp slot with the iso setting`() {
        setWidgetAtNarrowSlot(
            BundledWidgetUris.SUMMARY_WIDGET_URI,
            SUMMARY_JSON,
            dateFormat = "iso",
        )
        assertDateLineNotTruncated("2026-07-10 – 2026-07-11 · 2 days logged")
    }

    @Test
    fun `goal progress day header survives a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_JSON)
        assertDateLineNotTruncated("10.07.2026 · 5 meals · 6 water entries")
    }

    @Test
    fun `goal progress weigh-in date survives a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(
            BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI,
            GOAL_PROGRESS_NO_TARGET_JSON,
        )
        assertDateLineNotTruncated(
            "Weight 78.4 kg (09.07.2026). No goal set. Set one under Goals to see progress.",
        )
    }

    @Test
    fun `weight trends footer and date span survive a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI, WEIGHT_TRENDS_JSON)
        // The range footer and the "since <first weigh-in>" line.
        assertDateLineNotTruncated("3 weigh-ins · 30.06.2026 → 11.07.2026")
        assertDateLineNotTruncated("−1.5 kg since 30.06.2026")
    }

    @Test
    fun `hero day header survives a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, NUTRITION_HERO_JSON)
        assertDateLineNotTruncated("11.07.2026")
    }

    @Test
    fun `hero nothing-logged note survives a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(
            BundledWidgetUris.NUTRITION_HERO_WIDGET_URI,
            NUTRITION_HERO_EMPTY_JSON,
        )
        assertDateLineNotTruncated("Nothing logged yet for 10.07.2026")
    }

    @Test
    fun `goal progress nothing-logged note survives a 320dp transcript slot`() {
        setWidgetAtNarrowSlot(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_EMPTY_JSON)
        assertDateLineNotTruncated("Nothing logged yet for 10.07.2026")
    }

    /**
     * The same card in two slots: the transcript slot of a 320dp screen (the
     * screen's 16dp gutter leaves 288dp for the card) and a roomy one.
     *
     * A line that fits the roomy slot but not the narrow one was cut in the
     * narrow one, and the card's own 24dp insets take their cut out of the
     * content width, not the slot width.
     */
    private fun setWidgetAtNarrowSlot(
        uri: String,
        json: String,
        dateFormat: String? = WIDGET_TEST_DATE_FORMAT,
    ) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CompositionLocalProvider(LocalDateFormat provides dateFormat) {
                    // The two cards stand side by side in a canvas wide enough for
                    // both. Stacked, the second card would start below the test
                    // viewport and its lines would carry no layout bounds to
                    // measure; side by side, each card keeps the full height and
                    // the roomy one really is 480dp wide.
                    Box(Modifier.requiredSize(800.dp, 2400.dp)) {
                        Row {
                            Box(
                                Modifier
                                    .requiredWidth(288.dp)
                                    .testTag(NarrowSlotTag)
                            ) {
                                BundledWidget(uri, json)
                            }
                            Box(
                                Modifier
                                    .requiredWidth(480.dp)
                                    .testTag(RoomySlotTag)
                            ) {
                                BundledWidget(uri, json)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * The line is not cut in the 320dp slot.
     *
     * The same text at the same style has one intrinsic width; a line the
     * narrow slot had to ellipsize renders measurably shorter there than in
     * the roomy slot, where it fits whole. A text can match more than one node
     * inside a card ("40" is both a figure and part of another one), so the
     * widest match per slot is the one compared.
     */
    @OptIn(ExperimentalTestApi::class)
    private fun assertNoEllipsis(text: String) {
        val narrow = rule
            .onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(NarrowSlotTag)), useUnmergedTree = true)
            .fetchSemanticsNodes()
        val roomy = rule
            .onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(RoomySlotTag)), useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue("no \"$text\" in the narrow slot", narrow.isNotEmpty())
        assertTrue("no \"$text\" in the roomy slot", roomy.isNotEmpty())
        val narrowWidth = narrow.maxOf { it.boundsInRoot.width }
        val roomyWidth = roomy.maxOf { it.boundsInRoot.width }
        assertTrue(
            "\"$text\" is cut in the 320dp slot (narrow $narrowWidth, roomy $roomyWidth)",
            narrowWidth >= roomyWidth - 0.5f,
        )
    }

    /**
     * The date line renders in full in the 320dp slot.
     *
     * Compares what the line actually shows with the whole string: a line whose
     * visible end stops short of the text was ellipsized or clipped by its line
     * budget, while a wrapped line still ends on its last character. (`hasVisualOverflow`
     * is not usable here: Robolectric reports it for lines that fit whole.) A date
     * is now as long as the user's date setting makes it, so this is the assertion
     * that guards it.
     */
    @OptIn(ExperimentalTestApi::class)
    private fun assertDateLineNotTruncated(text: String) {
        val nodes = rule
            .onAllNodes(
                hasText(text) and hasAnyAncestor(hasTestTag(NarrowSlotTag)),
                useUnmergedTree = true,
            )
            .fetchSemanticsNodes()
        assertTrue("no \"$text\" in the narrow slot", nodes.isNotEmpty())
        nodes.forEach { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertTrue("no text layout result for \"$text\"", layouts.isNotEmpty())
            val layout = layouts.first()
            val total = layout.layoutInput.text.length
            val visible = if (layout.lineCount == 0) {
                0
            } else {
                layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)
            }
            assertEquals(
                "\"$text\" is truncated in the 320dp slot " +
                    "(shows $visible of $total characters over ${layout.lineCount} lines)",
                total,
                visible,
            )
        }
    }

    @Test
    fun `panel taps route to the matching destination`() {
        data class Case(
            val uri: String,
            val json: String,
            val tag: String,
            val diaryDays: List<String?> = emptyList(),
            val analytics: Int = 0,
            val measurements: Int = 0,
        )
        val cases = listOf(
            Case(
                BundledWidgetUris.MEAL_LOGGED_WIDGET_URI, MEAL_LOGGED_JSON,
                "widget-meal-logged", listOf("2026-07-11"),
            ),
            Case(
                BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, NUTRITION_HERO_JSON,
                "widget-nutrition-hero", listOf("2026-07-11"),
            ),
            Case(
                BundledWidgetUris.SUMMARY_WIDGET_URI, SUMMARY_JSON,
                "widget-summary", listOf("2026-07-11"),
            ),
            Case(
                BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_JSON,
                "widget-goal-progress", listOf("2026-07-10"),
            ),
            Case(
                BundledWidgetUris.TRENDS_WIDGET_URI, trendsJson(defaultRange = 14),
                "widget-trends", analytics = 1,
            ),
            // The weight chart lives on the body/weight screen, not on Analytics.
            Case(
                BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI, WEIGHT_TRENDS_JSON,
                "widget-weight-trends", measurements = 1,
            ),
        )
        val rec = RecordingNav()
        setSwitchableWidget(cases.first().uri, cases.first().json, rec.nav())
        cases.forEach { case ->
            switchWidget(case.uri, case.json)
            rec.reset()
            rule.onNodeWithTag(case.tag).performClick()
            assertEquals("${case.tag} diary", case.diaryDays, rec.diaryDays)
            assertEquals("${case.tag} analytics", case.analytics, rec.analytics)
            assertEquals("${case.tag} measurements", case.measurements, rec.measurements)
        }
    }

    @Test
    fun `empty panels expose no click action`() {
        data class Case(val uri: String, val json: String, val tag: String)
        val cases = listOf(
            Case(BundledWidgetUris.SUMMARY_WIDGET_URI, EMPTY_SUMMARY_JSON, "widget-summary"),
            Case(
                BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI,
                GOAL_PROGRESS_EMPTY_JSON,
                "widget-goal-progress",
            ),
            Case(
                BundledWidgetUris.NUTRITION_HERO_WIDGET_URI,
                NUTRITION_HERO_EMPTY_JSON,
                "widget-nutrition-hero",
            ),
            Case(
                BundledWidgetUris.TRENDS_WIDGET_URI,
                trendsJson(defaultRange = 14, loggedDays = 0),
                "widget-trends",
            ),
            Case(
                BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI,
                """{"end_date":"2026-07-11","unit":"kg","target":75,"default_range":30,"days":[]}""",
                "widget-weight-trends",
            ),
        )
        setSwitchableWidget(cases.first().uri, cases.first().json)
        cases.forEach { case ->
            switchWidget(case.uri, case.json)
            rule.onNodeWithTag(case.tag).assertHasNoClickAction()
        }
    }

    private companion object {
        /** The two slots [setWidgetAtNarrowSlot] renders the card in. */
        const val NarrowSlotTag = "narrowSlot"
        const val RoomySlotTag = "roomySlot"
    }
}
