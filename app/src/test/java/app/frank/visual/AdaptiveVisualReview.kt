package app.frank.visual

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.frank.App
import app.frank.chat.StoredMessage
import app.frank.chat.testChatScreenDeps
import app.frank.chatvm.ChatVmDepsHarness
import app.frank.chatvm.chatVmOkEngine
import app.frank.chatvm.ChatListDeps
import app.frank.health.HealthScreen
import app.frank.health.HealthScreenDeps
import app.frank.health.Sex
import app.frank.householdui.MenuPlanScreen
import app.frank.householdui.MenuPlanScreenDeps
import app.frank.nav.AppNav
import app.frank.nav.AppNavDeps
import app.frank.nutritionui.NutritionScreen
import app.frank.nutritionui.NutritionScreenDeps
import app.frank.settings.SettingsScreen
import app.frank.settings.ThemeMode
import app.frank.settings.UiPrefs
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The device matrix ([ReviewDevice]) applied to five sentinel screens, one from
 * each layout family: the hub tile grid, the diary (pager + charts + FAB), the
 * chat list-detail scene behind the real [AppNav] (the only place the two-pane
 * layout and the navigation rail exist), the menu-plan week grid, and the
 * settings form. Every profile shoots every sentinel with identical seeds, so
 * one row of PNGs reads as "this screen across the device zoo".
 *
 * Dark theme rides along at two widths and the large font scale at one, because
 * those change pixel outcomes, not geometry (geometry at font 1.3 is pinned by
 * HealthHubSizesTest).
 *
 * Opt-in like the rest of the pack (see [VisualReviewGate]). The structural
 * contracts behind these pictures are asserted always-on by
 * [AdaptiveContentCapTest] and [LiveResizeTest].
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class AdaptiveVisualReview {

    @get:Rule
    val rule = createComposeRule()

    /** Guards the copy-paste hazard of hardcoded @Config strings, then shoots. */
    private fun shotAt(device: ReviewDevice, name: String) {
        rule.assertMatchesConfiguration(device)
        rule.snap(name)
    }

    // Health hub

    private fun showHub(mode: ThemeMode = ThemeMode.LIGHT) {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.setGoals {
            it.copy(
                dailyCalories = 2100.0,
                dailyProteinG = 140.0,
                dailyCarbsG = 210.0,
                dailyFatG = 70.0,
                dailyWaterMl = 2500
            )
        }
        seedWeightHistory(repo)
        profiles.update { it.copy(name = "Alex", heightCm = 178f, birthDateIso = LocalDate.now().minusYears(32).toString(), sex = Sex.MALE) }
        rule.setContent {
            ReviewChrome(mode = mode) {
                HealthScreen(
                    onOpenProfile = {},
                    onOpenGoals = {},
                    onOpenMeasurements = {},
                    onOpenNutrition = {},
                    onOpenAnalytics = {},
                    deps = HealthScreenDeps(
                        profiles,
                        repo,
                        UiPrefs(ApplicationProvider.getApplicationContext()),
                    ),
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h600dp")
    fun `hub phone narrow`() { showHub(); shotAt(ReviewDevice.PHONE_NARROW, "hub_phone-narrow") }

    @Test
    fun `hub phone`() { showHub(); shotAt(ReviewDevice.PHONE, "hub_phone") }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `hub phone small`() { showHub(); shotAt(ReviewDevice.PHONE_SMALL, "hub_phone-small") }

    @Test
    @Config(qualifiers = "w892dp-h412dp")
    fun `hub phone landscape`() { showHub(); shotAt(ReviewDevice.PHONE_LANDSCAPE, "hub_phone-landscape") }

    @Test
    @Config(qualifiers = "w673dp-h840dp")
    fun `hub fold open`() { showHub(); shotAt(ReviewDevice.FOLD_OPEN, "hub_fold-open") }

    @Test
    @Config(qualifiers = "w600dp-h960dp")
    fun `hub tablet portrait`() { showHub(); shotAt(ReviewDevice.TABLET_PORTRAIT, "hub_tablet-portrait") }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `hub tablet desktop`() { showHub(); shotAt(ReviewDevice.TABLET_DESKTOP, "hub_tablet-desktop") }

    @Test
    fun `hub dark`() {
        showHub(mode = ThemeMode.DARK)
        rule.snap("hub_dark")
    }

    @Test
    @Config(qualifiers = "w412dp-h892dp", fontScale = 1.5f)
    fun `hub large font`() { showHub(); rule.snap("hub_font15") }

    // Nutrition diary

    private fun showDiary() {
        val repo = nutritionRepo()
        seedDiary(repo)
        rule.setContent {
            ReviewChrome { NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo)) }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h600dp")
    fun `diary phone narrow`() { showDiary(); shotAt(ReviewDevice.PHONE_NARROW, "diary_phone-narrow") }

    @Test
    fun `diary phone`() { showDiary(); shotAt(ReviewDevice.PHONE, "diary_phone") }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `diary phone small`() { showDiary(); shotAt(ReviewDevice.PHONE_SMALL, "diary_phone-small") }

    @Test
    @Config(qualifiers = "w892dp-h412dp")
    fun `diary phone landscape`() { showDiary(); shotAt(ReviewDevice.PHONE_LANDSCAPE, "diary_phone-landscape") }

    @Test
    @Config(qualifiers = "w673dp-h840dp")
    fun `diary fold open`() { showDiary(); shotAt(ReviewDevice.FOLD_OPEN, "diary_fold-open") }

    @Test
    @Config(qualifiers = "w600dp-h960dp")
    fun `diary tablet portrait`() { showDiary(); shotAt(ReviewDevice.TABLET_PORTRAIT, "diary_tablet-portrait") }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `diary tablet desktop`() { showDiary(); shotAt(ReviewDevice.TABLET_DESKTOP, "diary_tablet-desktop") }

    @Test
    @Config(qualifiers = "w412dp-h892dp", fontScale = 1.5f)
    fun `diary large font`() { showDiary(); rule.snap("diary_font15") }

    // Chat behind the real navigation (two-pane + rail)

    /**
     * Renders [AppNav] and lands on the Chats tab; on a wide window it also
     * opens the first chat so the detail pane shows a transcript beside the
     * list. The sessions must be seeded into `App.graph`'s chat store: the list
     * pane inside AppNav builds its view model from the graph's default deps,
     * so a hermetic store passed through [AppNavDeps] never reaches the list.
     * Each chat carries a short exchange so the opened detail reads as a real
     * conversation instead of the empty-composer state.
     */
    private fun showChats(openDetail: Boolean) {
        rule.waitUntil(timeoutMillis = 20_000) { App.graph.appStartup.dataReady.value }
        val store = App.graph.chatStore
        if (store.sessions.value.isEmpty()) {
            val first = store.create()
            store.rename(first.id, "Cutting plan check-in")
            store.appendMessage(
                first.id,
                StoredMessage(role = StoredMessage.ROLE_USER, text = "How do I hit 150 g of protein today?"),
            )
            store.appendMessage(
                first.id,
                StoredMessage(
                    role = StoredMessage.ROLE_ASSISTANT,
                    text = "Anchor each meal around 35 g of protein and keep snacks light.",
                ),
            )
            val second = store.create()
            store.rename(second.id, "Weekend meal prep")
            store.appendMessage(
                second.id,
                StoredMessage(role = StoredMessage.ROLE_USER, text = "Plan Sunday cooking around chicken and rice."),
            )
        }
        val harness = ChatVmDepsHarness(chatVmOkEngine())
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val runtime = harness.runtime()
        val chatDeps = testChatScreenDeps(
            store = store,
            runtime = runtime,
            vmFactory = { id -> harness.vm(store, id, vmScope, runtimeOverride = runtime) },
        )
        rule.setContent {
            ReviewChrome {
                AppNav(
                    deps = AppNavDeps(
                        chatListDeps = ChatListDeps.preview(store),
                        chatScreenDeps = chatDeps,
                        onboardingDone = MutableStateFlow(true),
                    ),
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Chats").performClick()
        rule.waitForIdle()
        if (openDetail) {
            rule.waitUntil(timeoutMillis = 5_000) {
                rule.onAllNodesWithText("Cutting plan check-in").fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("Cutting plan check-in").performClick()
            rule.waitForIdle()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h600dp")
    fun `chats phone narrow`() { showChats(openDetail = false); shotAt(ReviewDevice.PHONE_NARROW, "chats_phone-narrow") }

    @Test
    fun `chats phone`() { showChats(openDetail = false); shotAt(ReviewDevice.PHONE, "chats_phone") }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `chats phone small`() { showChats(openDetail = false); shotAt(ReviewDevice.PHONE_SMALL, "chats_phone-small") }

    @Test
    @Config(qualifiers = "w892dp-h412dp")
    fun `chats phone landscape`() { showChats(openDetail = true); shotAt(ReviewDevice.PHONE_LANDSCAPE, "chats_phone-landscape") }

    @Test
    @Config(qualifiers = "w673dp-h840dp")
    fun `chats fold open`() { showChats(openDetail = true); shotAt(ReviewDevice.FOLD_OPEN, "chats_fold-open") }

    @Test
    @Config(qualifiers = "w840dp-h800dp")
    fun `chats expanded narrow`() { showChats(openDetail = true); rule.snap("chats_w840") }

    @Test
    @Config(qualifiers = "w600dp-h960dp")
    fun `chats tablet portrait`() { showChats(openDetail = true); shotAt(ReviewDevice.TABLET_PORTRAIT, "chats_tablet-portrait") }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `chats tablet desktop`() { showChats(openDetail = true); shotAt(ReviewDevice.TABLET_DESKTOP, "chats_tablet-desktop") }

    /** The list root at desktop width: with the detail closed the navigation
     *  suite is on the root, so this is the capture where the rail/bar shows. */
    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `chats tablet desktop list root`() { showChats(openDetail = false); rule.snap("chats_tablet-desktop_list") }

    // Menu plan

    private fun showPlan() {
        val repo = householdRepo()
        seedHousehold(repo)
        rule.setContent {
            ReviewChrome { MenuPlanScreen(onBack = {}, deps = MenuPlanScreenDeps(repo)) }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h600dp")
    fun `plan phone narrow`() { showPlan(); shotAt(ReviewDevice.PHONE_NARROW, "plan_phone-narrow") }

    @Test
    fun `plan phone`() { showPlan(); shotAt(ReviewDevice.PHONE, "plan_phone") }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `plan phone small`() { showPlan(); shotAt(ReviewDevice.PHONE_SMALL, "plan_phone-small") }

    @Test
    @Config(qualifiers = "w892dp-h412dp")
    fun `plan phone landscape`() { showPlan(); shotAt(ReviewDevice.PHONE_LANDSCAPE, "plan_phone-landscape") }

    @Test
    @Config(qualifiers = "w673dp-h840dp")
    fun `plan fold open`() { showPlan(); shotAt(ReviewDevice.FOLD_OPEN, "plan_fold-open") }

    @Test
    @Config(qualifiers = "w600dp-h960dp")
    fun `plan tablet portrait`() { showPlan(); shotAt(ReviewDevice.TABLET_PORTRAIT, "plan_tablet-portrait") }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `plan tablet desktop`() { showPlan(); shotAt(ReviewDevice.TABLET_DESKTOP, "plan_tablet-desktop") }

    // Settings

    private fun showSettings() {
        rule.setContent { ReviewChrome { SettingsScreen() } }
    }

    @Test
    @Config(qualifiers = "w320dp-h600dp")
    fun `settings phone narrow`() { showSettings(); shotAt(ReviewDevice.PHONE_NARROW, "settings_phone-narrow") }

    @Test
    fun `settings phone`() { showSettings(); shotAt(ReviewDevice.PHONE, "settings_phone") }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `settings phone small`() { showSettings(); shotAt(ReviewDevice.PHONE_SMALL, "settings_phone-small") }

    @Test
    @Config(qualifiers = "w892dp-h412dp")
    fun `settings phone landscape`() { showSettings(); shotAt(ReviewDevice.PHONE_LANDSCAPE, "settings_phone-landscape") }

    @Test
    @Config(qualifiers = "w673dp-h840dp")
    fun `settings fold open`() { showSettings(); shotAt(ReviewDevice.FOLD_OPEN, "settings_fold-open") }

    @Test
    @Config(qualifiers = "w600dp-h960dp")
    fun `settings tablet portrait`() { showSettings(); shotAt(ReviewDevice.TABLET_PORTRAIT, "settings_tablet-portrait") }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `settings tablet desktop`() { showSettings(); shotAt(ReviewDevice.TABLET_DESKTOP, "settings_tablet-desktop") }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `settings dark tablet`() {
        rule.setContent { ReviewChrome(mode = ThemeMode.DARK) { SettingsScreen() } }
        rule.snap("settings_dark_tablet")
    }

    @Test
    @Config(qualifiers = "w412dp-h892dp", fontScale = 1.5f)
    fun `settings large font`() { showSettings(); rule.snap("settings_font15") }
}
