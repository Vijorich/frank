package app.frank.visual

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chat.ChatListScreen
import app.frank.chat.ChatListScreenDeps
import app.frank.chatvm.ChatListDeps
import app.frank.chatvm.ChatListViewModel
import app.frank.chatvm.IoHop
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.householdui.MenuPlanScreen
import app.frank.householdui.MenuPlanScreenDeps
import app.frank.nutritionui.NutritionScreen
import app.frank.nutritionui.NutritionScreenDeps
import app.frank.ui.Dimens
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Width-cap contract of the three capped list screens (diary, chat list, menu
 * plan): on every non-compact window the content column stays inside
 * [Dimens.contentListMaxWidth] and is centered, and on a narrow phone nothing
 * escapes the window horizontally. This is the app-wide "tablet looks like a
 * phone app with margins, not a stretched one" invariant; the hub grid has its
 * own stricter contract in [app.frank.health.HealthHubSizesTest].
 *
 * The three screens were chosen because each applies the same `TopCenter` Box +
 * `widthIn(max = contentListMaxWidth)` pattern on a tagged element: the diary
 * meals card inside the capped column, the first chat row, and the plan
 * LazyColumn itself. A screen that drops the cap or the centering fails here
 * before anyone opens a tablet.
 *
 * `-mdpi` pins 1dp to 1px so the assertions read in dp; the 2000dp viewport
 * keeps scrollable content composed and visible (semantics bounds of
 * off-viewport nodes read clipped, which would fake a pass).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w412dp-h2000dp-mdpi")
class AdaptiveContentCapTest {

    @get:Rule
    val rule = createComposeRule()

    // Invariants

    private fun assertCapped(what: String, bounds: Rect, screenW: Float, capPx: Float) {
        assertTrue(
            "$what is not centered: left=${bounds.left}, right=${bounds.right}, screen=$screenW",
            abs(bounds.left - (screenW - bounds.right)) <= PX_TOL,
        )
        assertTrue(
            "$what is wider than the ${capPx}dp cap: ${bounds.width}dp",
            bounds.width <= capPx + PX_TOL,
        )
        if (screenW > capPx) {
            assertTrue(
                "$what is not capped: left margin ${bounds.left}dp, expected at least ${(screenW - capPx) / 2}dp",
                bounds.left >= (screenW - capPx) / 2f - PX_TOL,
            )
        }
    }

    private fun assertWithinWindow(what: String, bounds: Rect, screenW: Float) {
        assertTrue(
            "$what escapes the window horizontally: [$bounds], screen=$screenW",
            bounds.left >= -PX_TOL && bounds.right <= screenW + PX_TOL,
        )
    }

    private fun bounds(tag: String): Rect =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun screenW(): Float = rule.onRoot().fetchSemanticsNode().boundsInRoot.width

    // Diary

    @Test
    @Config(qualifiers = "w320dp-h2000dp-mdpi")
    fun `diary at 320dp stays inside the window`() {
        val repo = nutritionRepo()
        seedDiary(repo)
        rule.setContent { ReviewChrome { NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo)) } }
        assertWithinWindow("diary card", bounds("diary-list"), screenW())
    }

    @Test
    @Config(qualifiers = "w600dp-h2000dp-mdpi")
    fun `diary at 600dp fills the medium width`() {
        val repo = nutritionRepo()
        seedDiary(repo)
        rule.setContent { ReviewChrome { NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo)) } }
        assertCapped("diary card", bounds("diary-list"), screenW(), capPx())
    }

    @Test
    @Config(qualifiers = "w840dp-h2000dp-mdpi")
    fun `diary at 840dp is capped and centered`() {
        val repo = nutritionRepo()
        seedDiary(repo)
        rule.setContent { ReviewChrome { NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo)) } }
        assertCapped("diary card", bounds("diary-list"), screenW(), capPx())
    }

    @Test
    @Config(qualifiers = "w1280dp-h2000dp-mdpi")
    fun `diary at 1280dp is capped and centered`() {
        val repo = nutritionRepo()
        seedDiary(repo)
        rule.setContent { ReviewChrome { NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo)) } }
        assertCapped("diary card", bounds("diary-list"), screenW(), capPx())
    }

    // Chat list

    private fun showChatList(): String {
        val dir = java.nio.file.Files.createTempDirectory("cap-chats")
        val store = TestStores.chat(TestDb.forDir(dir.toFile()), dir.resolve("chats").toFile())
        val session = store.create()
        store.rename(session.id, "Cutting plan check-in")
        val listVm = ChatListViewModel(deps = ChatListDeps.preview(store), onIo = IoHop.Direct)
        rule.setContent {
            ReviewChrome {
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
        return session.id
    }

    @Test
    @Config(qualifiers = "w320dp-h2000dp-mdpi")
    fun `chat list at 320dp stays inside the window`() {
        val id = showChatList()
        assertWithinWindow("chat row", bounds("chat-row-$id"), screenW())
    }

    @Test
    @Config(qualifiers = "w600dp-h2000dp-mdpi")
    fun `chat list at 600dp fills the medium width`() {
        val id = showChatList()
        assertCapped("chat row", bounds("chat-row-$id"), screenW(), capPx())
    }

    @Test
    @Config(qualifiers = "w840dp-h2000dp-mdpi")
    fun `chat list at 840dp is capped and centered`() {
        val id = showChatList()
        assertCapped("chat row", bounds("chat-row-$id"), screenW(), capPx())
    }

    @Test
    @Config(qualifiers = "w1280dp-h2000dp-mdpi")
    fun `chat list at 1280dp is capped and centered`() {
        val id = showChatList()
        assertCapped("chat row", bounds("chat-row-$id"), screenW(), capPx())
    }

    // Menu plan

    private fun showMenuPlan() {
        val repo = householdRepo()
        seedHousehold(repo)
        rule.setContent {
            ReviewChrome { MenuPlanScreen(onBack = {}, deps = MenuPlanScreenDeps(repo)) }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h2000dp-mdpi")
    fun `menu plan at 320dp stays inside the window`() {
        showMenuPlan()
        assertWithinWindow("plan list", bounds("menuPlanList"), screenW())
    }

    @Test
    @Config(qualifiers = "w600dp-h2000dp-mdpi")
    fun `menu plan at 600dp fills the medium width`() {
        showMenuPlan()
        assertCapped("plan list", bounds("menuPlanList"), screenW(), capPx())
    }

    @Test
    @Config(qualifiers = "w840dp-h2000dp-mdpi")
    fun `menu plan at 840dp is capped and centered`() {
        showMenuPlan()
        assertCapped("plan list", bounds("menuPlanList"), screenW(), capPx())
    }

    @Test
    @Config(qualifiers = "w1280dp-h2000dp-mdpi")
    fun `menu plan at 1280dp is capped and centered`() {
        showMenuPlan()
        assertCapped("plan list", bounds("menuPlanList"), screenW(), capPx())
    }

    private fun capPx(): Float = Dimens.contentListMaxWidth.value

    companion object {
        private const val PX_TOL = 2f
    }
}
