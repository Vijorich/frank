package app.frank.visual

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chat.ChatListScreen
import app.frank.chat.ChatListScreenDeps
import app.frank.chatvm.ChatListDeps
import app.frank.chatvm.ChatListViewModel
import app.frank.chatvm.IoHop
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthContent
import app.frank.health.HealthUiState
import app.frank.nutrition.DayTotals
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.WeightEntry
import app.frank.ui.FrankTheme
import app.frank.ui.LocalWidthClass
import app.frank.settings.ThemeMode
import app.frank.ui.WidthClass
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The in-place half of adaptivity: what happens when the width class changes
 * under a live composition. A Robolectric qualifier pins the sandbox window, so
 * a real resize cannot happen mid-test; what CAN be exercised is exactly the
 * mechanism a resize triggers in production: [LocalWidthClass] (provided by
 * MainActivity from `currentWidthClass()`) flips and every consumer must
 * reflow, not skip the invalidation or keep stale measurements. That is the
 * fold-unfold and desktop-window-drag path as far as the JVM can see it;
 * posture changes and freeform drags stay on an emulator.
 *
 * Two contracts:
 * - the hub grid switches between stacked and one-row layouts and back,
 *   reproducing the same geometry on the second pass (the ragged-row bug class
 *   [app.frank.health.HealthHubSizesTest] pins statically, here dynamically);
 * - the chat list's `widthIn(max = 760dp)` binds the moment the class grows.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w412dp-h2000dp-mdpi")
class LiveResizeTest {

    @get:Rule
    val rule = createComposeRule()

    private val hubState = HealthUiState(
        profileName = "Alex",
        goals = NutritionGoals(
            dailyCalories = 2200.0,
            dailyProteinG = 140.0,
            dailyCarbsG = 210.0,
            dailyFatG = 70.0,
            dailyWaterMl = 2500,
        ),
        latestWeight = WeightEntry(id = "w1", weightG = 81_400.0, loggedAtIso = "2026-09-20T06:30:00Z"),
        settings = NutritionSettings(timezone = "UTC"),
        todayTotals = DayTotals(calories = 1450.0, proteinG = 92.0, carbsG = 160.0, fatG = 48.0),
        todayMealCount = 3,
        todayWaterMl = 1200,
    )

    private fun bounds(tag: String): Rect =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    @Test
    fun `hub grid reflows between stacked and wide layouts in place`() {
        var widthClass by mutableStateOf(WidthClass.COMPACT)
        rule.setContent {
            // ReviewChrome provides the window-derived class, which would shadow
            // the flip under test: the override must be the innermost provider.
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CompositionLocalProvider(LocalWidthClass provides widthClass) {
                    HealthContent(
                        state = hubState,
                        onOpenProfile = {},
                        onOpenGoals = {},
                        onOpenMeasurements = {},
                        onOpenNutrition = {},
                        onOpenAnalytics = {},
                    )
                }
            }
        }

        // w412, mdpi: rowW = 412 - 32 compatible gutter = 380, seam = 8;
        // the expanded class widens the outer gutter to 24dp.
        val rowW = 380f
        val seam = 8f
        val wideSplit = (412f - 2 * 24f) - 2 * seam

        // Compact: the primary owns a full row, secondaries split the next one.
        val compactProfile = bounds("health-profile-row")
        val compactGoals = bounds("health-goals-row")
        assertTrue(abs(compactProfile.width - rowW) <= 2f)
        assertTrue(abs(compactGoals.width - (rowW - seam) / 2f) <= 2f)
        assertTrue(compactProfile.bottom <= compactGoals.top)

        // Wide: all three tiles of the You row share one line with 1.4:1:1 weights.
        widthClass = WidthClass.EXPANDED
        rule.waitForIdle()
        val wideProfile = bounds("health-profile-row")
        val wideGoals = bounds("health-goals-row")
        val wideConnect = bounds("health-health-connect-row")
        assertTrue(
            "You row did not collapse to one line: tops " +
                "${wideProfile.top.roundToInt()}/${wideGoals.top.roundToInt()}/${wideConnect.top.roundToInt()}",
            abs(wideProfile.top - wideGoals.top) <= 1f && abs(wideGoals.top - wideConnect.top) <= 1f,
        )
        assertTrue(abs(wideProfile.width - wideSplit * 1.4f / 3.4f) <= 2f)
        assertTrue(abs(wideGoals.width - wideSplit / 3.4f) <= 2f)

        // And back: the stacked layout reproduces the first pass exactly.
        widthClass = WidthClass.COMPACT
        rule.waitForIdle()
        val againProfile = bounds("health-profile-row")
        val againGoals = bounds("health-goals-row")
        assertEquals(compactProfile.top.roundToInt(), againProfile.top.roundToInt())
        assertEquals(compactProfile.width.roundToInt(), againProfile.width.roundToInt())
        assertEquals(compactGoals.top.roundToInt(), againGoals.top.roundToInt())
        assertEquals(compactGoals.width.roundToInt(), againGoals.width.roundToInt())
    }

    @Test
    @Config(qualifiers = "w900dp-h2000dp-mdpi")
    fun `chat list caps its column when the class grows in place`() {
        val dir = Files.createTempDirectory("live-resize-chats")
        val store = TestStores.chat(TestDb.forDir(dir.toFile()), dir.resolve("chats").toFile())
        val session = store.create()
        store.rename(session.id, "Cutting plan check-in")
        val listVm = ChatListViewModel(deps = ChatListDeps.preview(store), onIo = IoHop.Direct)

        // The window is 900dp wide but the delivered class says COMPACT (a window
        // that just shrank): the list must fill the width, cap inactive.
        var widthClass by mutableStateOf(WidthClass.COMPACT)
        rule.setContent {
            // Same shadowing rule as the hub test: the flip must be innermost.
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CompositionLocalProvider(LocalWidthClass provides widthClass) {
                    ChatListScreen(
                        listVm = listVm,
                        deps = ChatListScreenDeps(
                            personaRepo = personaRepo(),
                            listDeps = ChatListDeps.preview(store),
                        ),
                        onOpenChat = {},
                    )
                }
            }
        }
        // The "chatSearch" tag sits on the inner text field, whose width carries
        // the field's own furniture; a chat row spans the capped column, so rows
        // are what measure the cap.
        val row = bounds("chat-row-${session.id}")
        assertTrue("list should fill the 900dp window, row starts at ${row.left}", row.left <= 16f)

        // The class grows to MEDIUM (the window was dragged wide): the 760dp cap
        // binds and centers, without recreating the composition.
        widthClass = WidthClass.MEDIUM
        rule.waitForIdle()
        val capped = bounds("chat-row-${session.id}")
        assertTrue(
            "list should shrink under the 760dp cap, was ${row.width} now ${capped.width}",
            capped.width <= row.width - 130f,
        )
        assertTrue(
            "list should center inside the window, left=${capped.left} right=${capped.right}",
            abs(capped.left - (900f - capped.right)) <= 2f,
        )
    }
}
