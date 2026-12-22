package app.frank.visual

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import app.frank.chatwidgets.BundledWidget
import app.frank.chatwidgets.BundledWidgetUris
import app.frank.ui.DailyAreaChart
import java.io.File
import java.time.LocalDate
import kotlinx.collections.immutable.toImmutableList
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The bundled chat widgets: the hero and goal-progress pair in one frame, then
 * the whole widget set at the phone, narrow and small transcript widths. The
 * taller windows own the fix for the shrinking-remaining-height constraint a
 * plain Column applies to stacked cards (production measures one card per
 * LazyColumn item).
 *
 * Opt-in: the [VisualReviewGate] runner fires zero test events unless
 * VISUAL_REVIEW is set (see [ReviewDevice] for the matrix classes).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class ChatWidgetsVisualReview {

    @get:Rule
    val rule = createComposeRule()

    // Two full-height cards do not fit the 892dp review window: a plain Column
    // measures its children with the shrinking remaining height, so the goal
    // card's tail (water row, weight row) was squeezed into a sliver. Production
    // never produces that constraint — a BundledWidget is a LazyColumn item
    // measured against the viewport, one card per item — so the harness owns
    // the fix: a taller window gives both cards their natural height. (A
    // method-level qualifier overrides the class one, same as
    // AdaptiveVisualReview's matrix captures.)
    @Config(qualifiers = "w412dp-h2000dp")
    @Test
    fun `chat widgets`() {
        val today = LocalDate.now()
        val heroJson = "{\"date\":\"$today\",\"meal_count\":4,\"water_entries\":5," +
            "\"goals\":{\"calories\":2200,\"protein_g\":160,\"carbs_g\":220,\"fat_g\":70,\"fiber_g\":30,\"sugar_g\":45,\"caffeine_mg\":400,\"water_ml\":2500}," +
            "\"totals\":{\"calories\":1680,\"protein_g\":142,\"carbs_g\":180,\"fat_g\":56,\"fiber_g\":22.0,\"sugar_g\":38.0,\"caffeine_mg\":165,\"water_ml\":2000}}"
        val goalJson = "{\"date\":\"$today\",\"meal_count\":4,\"water_entries\":5," +
            "\"goals\":{\"calories\":2200,\"protein_g\":160,\"carbs_g\":220,\"fat_g\":70,\"fiber_g\":30,\"sugar_g\":45,\"caffeine_mg\":400,\"water_ml\":2500}," +
            "\"totals\":{\"calories\":1980,\"protein_g\":148,\"carbs_g\":231,\"fat_g\":74,\"fiber_g\":24.6,\"sugar_g\":61.3,\"caffeine_mg\":470,\"water_ml\":2100}," +
            "\"weight\":{\"current\":78.4,\"target\":75,\"unit\":\"kg\",\"logged_on\":\"${
                today.minusDays(
                    1
                )
            }\"}}"
        rule.setContent {
            ReviewChrome {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        BundledWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, heroJson)
                        BundledWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, goalJson)
                    }
                }
            }
        }
        rule.snap("chat_widgets")
    }

    // The whole bundled-widget set in one shot per window width, the same way
    // the pair capture above covers two cards: a taller window owns the fix
    // because a plain Column measures its children with the shrinking remaining
    // height and production never produces that constraint. Every card renders
    // from its payload alone (live == null is the previews/tests path), so no
    // store seeds are needed and the shot stays hermetic. The narrow (320dp)
    // and small (360dp) windows are where transcript cards feel the width
    // squeeze first: wrapped rows, ellipsized labels, tightened tiles.
    private fun showChatWidgetSet() {
        val today = LocalDate.now()
        val goalsJson = "\"goals\":{\"calories\":2200,\"protein_g\":160,\"carbs_g\":220," +
            "\"fat_g\":70,\"fiber_g\":30,\"sugar_g\":45,\"caffeine_mg\":400," +
            "\"sodium_mg\":2300,\"water_ml\":2500}"
        val heroJson = "{\"date\":\"$today\",\"meal_count\":4,\"water_entries\":5," +
            goalsJson + ",\"totals\":{\"calories\":1680,\"protein_g\":142," +
            "\"carbs_g\":180,\"fat_g\":56,\"fiber_g\":22.0,\"sugar_g\":38.0," +
            "\"caffeine_mg\":165,\"sodium_mg\":2140,\"water_ml\":2000}}"
        // Sugar and caffeine over their ordinary targets and sodium over its,
        // alongside calories under the hard ceiling: the goal card then shows
        // both limit behaviours in one frame.
        val goalJson = "{\"date\":\"$today\",\"meal_count\":4,\"water_entries\":5," +
            goalsJson + ",\"totals\":{\"calories\":1980,\"protein_g\":148," +
            "\"carbs_g\":231,\"fat_g\":74,\"fiber_g\":24.6,\"sugar_g\":61.3," +
            "\"caffeine_mg\":470,\"sodium_mg\":2680,\"water_ml\":2100}," +
            "\"weight\":{\"current\":78.4,\"target\":75,\"unit\":\"kg\"," +
            "\"logged_on\":\"${today.minusDays(1)}\"}}"
        // Twelve logged days out of fourteen, the two gaps unlogged rather
        // than zero-calorie: a gap keeps the chart honest and exercises the
        // column spacing.
        val summaryDays = (13 downTo 0).joinToString(",") { d ->
            val date = today.minusDays(d.toLong())
            when (d) {
                4, 9 -> "{\"date\":\"$date\"}"
                else -> "{\"date\":\"$date\",\"calories\":${1720 + (d * 173) % 640}}"
            }
        }
        val summaryJson = "{\"start_date\":\"${today.minusDays(13)}\"," +
            "\"end_date\":\"$today\",\"logged_days\":12,\"days_in_range\":14," +
            goalsJson + ",\"averages\":{\"calories\":1936,\"protein_g\":136," +
            "\"carbs_g\":204,\"fat_g\":62,\"fiber_g\":26.4,\"sugar_g\":39.5," +
            "\"caffeine_mg\":140,\"sodium_mg\":2210,\"water_ml\":1980}," +
            "\"days\":[$summaryDays]}"
        val mealJson = "{\"date\":\"$today\",\"logged_meal\":{\"description\":" +
            "\"Grilled chicken salad\",\"meal_type\":\"lunch\",\"calories\":520}}"
        // Fourteen days carried so the 7/14/30 selector stays honest, with an
        // unlogged day inside the default 7-day window: the head shows "6 of 7
        // days logged" and the chart keeps a gap instead of a zero column.
        val trendsDays = (13 downTo 0).joinToString(",") { d ->
            val date = today.minusDays(d.toLong())
            if (d == 3 || d == 10) {
                "{\"date\":\"$date\",\"water_ml\":0}"
            } else {
                "{\"date\":\"$date\",\"calories\":${1680 + (d * 197) % 720}," +
                    "\"protein_g\":${128 + (d % 5) * 4},\"carbs_g\":${176 + (d % 7) * 6}," +
                    "\"fat_g\":${56 + (d % 4) * 3},\"fiber_g\":${21 + (d % 3) * 2}," +
                    "\"sugar_g\":${33 + (d % 6) * 3},\"caffeine_mg\":${85 + (d % 4) * 45}," +
                    "\"sodium_mg\":${2080 + (d % 5) * 140},\"water_ml\":${1750 + (d % 4) * 200}}"
            }
        }
        val trendsJson = "{\"default_range\":7,\"end_date\":\"$today\"," + goalsJson +
            ",\"days\":[$trendsDays]}"
        // Clean one-decimal literals only: string templates of computed doubles
        // can grow float tails that nothing here should carry.
        val weightsKg = listOf(
            78.6, 78.5, 78.4, 78.4, 78.3, 78.2, 78.1,
            78.0, 78.0, 77.9, 77.8, 77.7, 77.6, 77.5,
        )
        val weightDays = weightsKg.mapIndexed { i, kg ->
            "{\"date\":\"${today.minusDays((weightsKg.size - 1 - i).toLong())}\",\"weight\":$kg}"
        }.joinToString(",")
        val weightJson = "{\"end_date\":\"$today\",\"unit\":\"kg\",\"target\":75.0," +
            "\"default_range\":14,\"days\":[$weightDays]}"
        // A real file keeps the share card in its working state: enabled
        // button, no "file gone" note.
        val shareFile = File.createTempFile("frank-backup", ".zip").apply {
            writeBytes(byteArrayOf(0x50, 0x4b, 0x05, 0x06))
        }
        val shareJson = "{\"name\":\"frank-backup.zip\",\"path\":" +
            "\"${shareFile.absolutePath.replace('\\', '/')}\"}"
        val shoppingJson = "{\"active_count\":5," +
            "\"names\":[\"Chicken breast\",\"Oat milk\",\"Bell peppers\"]}"
        val cards = listOf(
            BundledWidgetUris.NUTRITION_HERO_WIDGET_URI to heroJson,
            BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI to goalJson,
            BundledWidgetUris.SUMMARY_WIDGET_URI to summaryJson,
            BundledWidgetUris.MEAL_LOGGED_WIDGET_URI to mealJson,
            BundledWidgetUris.TRENDS_WIDGET_URI to trendsJson,
            BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI to weightJson,
            BundledWidgetUris.SHARE_WIDGET_URI to shareJson,
            BundledWidgetUris.SHOPPING_LIST_WIDGET_URI to shoppingJson,
        )
        // Vico's first host in a JVM can paint blank under Robolectric native
        // graphics — the weight card's area chart fell to this once, while the
        // same test painted on other runs. Warm it with a throwaway chart,
        // then swap to the real cards (one setContent per test rule), the same
        // trick the analytics capture above uses.
        var warmed by mutableStateOf(false)
        rule.setContent {
            ReviewChrome {
                if (warmed) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            cards.forEach { (uri, json) -> BundledWidget(uri, json) }
                        }
                    }
                } else {
                    DailyAreaChart(
                        values = listOf(1f, 2f, 3f).toImmutableList(),
                        goal = 2f,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        warmed = true
        rule.waitForIdle()
    }

    @Config(qualifiers = "w412dp-h3600dp")
    @Test
    fun `chat widgets all`() {
        showChatWidgetSet()
        rule.snap("chat_widgets_all")
    }

    @Config(qualifiers = "w320dp-h3200dp")
    @Test
    fun `chat widgets all narrow`() {
        showChatWidgetSet()
        rule.snap("chat_widgets_all_narrow")
    }

    @Config(qualifiers = "w360dp-h3600dp")
    @Test
    fun `chat widgets all small`() {
        showChatWidgetSet()
        rule.snap("chat_widgets_all_small")
    }
}
