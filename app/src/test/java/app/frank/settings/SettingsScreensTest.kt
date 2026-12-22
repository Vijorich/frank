package app.frank.settings

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.frank.BuildConfig
import app.frank.chatvm.ChatSettings
import app.frank.context.ContextSettings
import app.frank.settings.NavLabelMode
import app.frank.ui.FrankTheme
import app.frank.ui.LocalWidthClass
import app.frank.ui.WidthClass
import app.frank.settings.UiPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsScreensTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `settings column balance follows row-major pairing`() {
        fun groups(vararg rows: Int): List<Pair<String, List<Int>>> =
            rows.mapIndexed { index, count -> "g$index" to List(count) { it } }

        assertTrue(groupsBalanced(groups(2, 2, 3, 2)))
        org.junit.Assert.assertFalse(groupsBalanced(groups(2, 1, 2, 1)))
        org.junit.Assert.assertFalse(groupsBalanced(groups(2, 2, 2)))
    }

    @Test
    fun `about renders the version row and the legal rows`() {
        rule.setContent { AboutScreen() }
        rule.onNodeWithText(
            "${BuildConfig.VERSION_NAME} · Build ${BuildConfig.VERSION_CODE}",
        ).assertIsDisplayed()
        rule.onNodeWithText("Privacy policy").assertIsDisplayed()
        rule.onNodeWithText("Terms of use").assertIsDisplayed()
    }

    @Test
    fun `about version row is informational and opens no dialog`() {
        rule.setContent { AboutScreen() }
        rule.onNodeWithText(
            "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
            substring = true
        ).assertDoesNotExist()
        rule.onNodeWithText(
            "${BuildConfig.VERSION_NAME} · Build ${BuildConfig.VERSION_CODE}",
        ).assertIsDisplayed()
    }

    @Test
    fun `privacy policy shows its body`() {
        rule.setContent { LegalScreen(LegalDocument.PRIVACY) }
        rule.onNodeWithText("Privacy policy").assertExists()
        rule.onNodeWithText("local-first nutrition and health app", substring = true)
            .assertExists()
    }

    @Test
    fun `terms show their body`() {
        rule.setContent { LegalScreen(LegalDocument.TERMS) }
        rule.onNodeWithText("Terms of use").assertExists()
        rule.onNodeWithText("By using Frank you agree", substring = true).assertExists()
    }

    @Test
    fun `appearance renders the theme language and keep-screen-on rows`() {
        val uiPrefs = UiPrefs(ctx).apply {
            setTheme(ThemeMode.LIGHT)
            setUseDynamicColor(false)
            setAmoledDark(false)
        }
        rule.setContent { AppearanceScreen(deps = AppearanceScreenDeps(uiPrefs)) }
        rule.onNodeWithTag("theme-row").assertExists()
        rule.onNodeWithText("Palette").assertExists()
        rule.onNodeWithTag("paletteOption-forest").assertExists()
        rule.onNodeWithTag("paletteOption-ocean").assertExists()
        rule.onNodeWithTag("paletteOption-amber").assertExists()
        rule.onNodeWithTag("paletteOption-berry").assertExists()
        rule.onNodeWithTag("paletteOption-slate").assertDoesNotExist()
        // AMOLED is dark-only, so its row is hidden while the theme resolves light.
        rule.onNodeWithTag("amoled-dark-row").assertDoesNotExist()
        rule.onNodeWithTag("language-row").assertExists()
        rule.onNodeWithTag("system-font-row").assertExists()
        rule.onNodeWithTag("keep-screen-on-row").assertExists()
        rule.onNodeWithTag("start-destination-row").assertExists()
        rule.onNodeWithTag("show-nav-labels-row").assertExists()
        rule.onNodeWithTag("show-diary-tab-row").assertDoesNotExist()
    }

    @Test
    fun `appearance shows amoled only while the theme resolves dark`() {
        val uiPrefs = UiPrefs(ctx).apply { setTheme(ThemeMode.LIGHT) }
        rule.setContent { AppearanceScreen(deps = AppearanceScreenDeps(uiPrefs)) }

        rule.onNodeWithTag("amoled-dark-row").assertDoesNotExist()
        uiPrefs.setTheme(ThemeMode.DARK)
        rule.waitForIdle()
        rule.onNodeWithTag("amoled-dark-row").performScrollTo().assertExists()
        uiPrefs.setTheme(ThemeMode.LIGHT)
        rule.waitForIdle()
        rule.onNodeWithTag("amoled-dark-row").assertDoesNotExist()
    }

    @Test
    fun `nav labels dropdown offers the two modes and writes the pref`() {
        val uiPrefs = UiPrefs(ctx).apply { setNavLabels(NavLabelMode.ALL) }
        rule.setContent { AppearanceScreen(deps = AppearanceScreenDeps(uiPrefs)) }

        rule.onNodeWithTag("show-nav-labels-row").performScrollTo()
        rule.onNodeWithTag("show-nav-labels-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("show-nav-labels-radio-ALL").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("show-nav-labels-radio-SELECTED").assertDoesNotExist()
        rule.onNodeWithTag("show-nav-labels-radio-NONE").assertExists()
        rule.onNodeWithTag("show-nav-labels-radio-NONE").performClick()
        assertEquals(NavLabelMode.NONE, uiPrefs.navLabels.value)
    }

    @Test
    fun `appearance palette rows write the selected palette`() {
        val uiPrefs = UiPrefs(ctx).apply {
            setUseDynamicColor(false)
            setPalette(ThemePalette.FOREST)
        }
        rule.setContent { AppearanceScreen(deps = AppearanceScreenDeps(uiPrefs)) }

        rule.onNodeWithTag("paletteOption-ocean").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(ThemePalette.OCEAN, uiPrefs.palette.value)
        rule.onNodeWithTag("paletteOption-ocean").assertIsSelected()
        rule.onNodeWithTag("paletteOption-forest").assertIsNotSelected()
        uiPrefs.setPalette(ThemePalette.FOREST)
    }

    @Test
    fun `appearance hides palette rows while dynamic color is active`() {
        val uiPrefs = UiPrefs(ctx).apply {
            setUseDynamicColor(true)
            setPalette(ThemePalette.AMBER)
        }
        rule.setContent { AppearanceScreen(deps = AppearanceScreenDeps(uiPrefs)) }

        rule.onNodeWithText("Wallpaper colors are in use").assertDoesNotExist()
        rule.onNodeWithTag("paletteOption-forest").assertDoesNotExist()
        rule.onNodeWithTag("paletteOption-ocean").assertDoesNotExist()
        rule.onNodeWithTag("paletteOption-amber").assertDoesNotExist()
        rule.onNodeWithTag("paletteOption-berry").assertDoesNotExist()
        assertEquals(ThemePalette.AMBER, uiPrefs.palette.value)

        // Turning wallpaper colors off brings the fixed palette back.
        uiPrefs.setUseDynamicColor(false)
        rule.waitForIdle()
        rule.onNodeWithTag("paletteOption-amber").performScrollTo().assertIsSelected()
        uiPrefs.setPalette(ThemePalette.FOREST)
    }

    @Test
    fun `appearance amoled toggle stays available with dynamic color active`() {
        val uiPrefs = UiPrefs(ctx).apply {
            setTheme(ThemeMode.DARK)
            setUseDynamicColor(false)
            setAmoledDark(false)
        }
        rule.setContent { AppearanceScreen(deps = AppearanceScreenDeps(uiPrefs)) }

        rule.onNodeWithTag("amoled-dark-row").performScrollTo().assertIsOff().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("amoled-dark-row").assertIsOn()
        assertTrue(uiPrefs.amoledDark.value)

        uiPrefs.setUseDynamicColor(true)
        rule.waitForIdle()
        rule.onNodeWithTag("amoled-dark-row").performScrollTo().assertIsEnabled().assertIsOn()
        // The subtitle is stable regardless of wallpaper colors.
        rule.onNodeWithText("Pure black surfaces").assertExists()
        // The toggle remains usable with wallpaper colors on.
        rule.onNodeWithTag("amoled-dark-row").performClick()
        rule.waitForIdle()
        assertFalse(uiPrefs.amoledDark.value)
    }

    @Test
    @Config(sdk = [30])
    fun `pre-S appearance ignores dynamic color and keeps palette rows enabled`() {
        val uiPrefs = UiPrefs(ctx).apply {
            setUseDynamicColor(true)
            setPalette(ThemePalette.FOREST)
        }
        rule.setContent { AppearanceScreen(deps = AppearanceScreenDeps(uiPrefs)) }

        rule.onNodeWithText("Wallpaper colors are in use").assertDoesNotExist()
        rule.onNodeWithTag("paletteOption-berry").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(ThemePalette.BERRY, uiPrefs.palette.value)
        uiPrefs.setUseDynamicColor(false)
        uiPrefs.setPalette(ThemePalette.FOREST)
    }

    @Test
    fun `appearance system font toggle is off by default and switches the pref`() {
        val uiPrefs = UiPrefs(ctx).apply { setUseSystemFont(false) }
        rule.setContent { AppearanceScreen(deps = AppearanceScreenDeps(uiPrefs)) }
        rule.onNodeWithTag("system-font-row")
            .assertIsOff()
            .performClick()
            .assertIsOn()
        assertTrue(uiPrefs.useSystemFont.value)
    }

    @Test
    fun `settings root renders the sub-screen links`() {
        rule.setContent { SettingsScreen() }
        rule.onNodeWithText("Appearance").assertExists()
        rule.onNodeWithTag("settingsAiFeaturesRow").assertIsOn()
        rule.onNodeWithTag("settingsCoachLink").assertExists()
        rule.onNodeWithText("AI connections").assertExists()
        rule.onNodeWithTag("settingsProvidersLink").assertExists()
        rule.onNodeWithText("Models").assertExists()
        rule.onNodeWithTag("settingsModelsLink").assertExists()
        rule.onNodeWithText("Diary settings").assertExists()
        rule.onNodeWithTag("settingsDiaryDataLink").assertExists()
        rule.onNodeWithTag("diary-reminders-link").assertExists()
        rule.onNodeWithTag("diary-backup-link").assertExists()
        rule.onNodeWithTag("settingsDangerZoneLink").assertExists()
        rule.onNodeWithTag("settingsAboutLink").assertExists()
    }

    @Test
    fun `ai features off hides the coach group and the toggle reports changes`() {
        var toggled: Boolean? = null
        rule.setContent {
            SettingsScreen(
                aiFeaturesEnabled = false,
                onSetAiFeaturesEnabled = { toggled = it },
            )
        }
        rule.onNodeWithTag("settingsAiFeaturesRow").assertIsOff().performClick()
        assertEquals(true, toggled)
        rule.onNodeWithTag("settingsCoachLink").assertDoesNotExist()
        rule.onNodeWithTag("settingsProvidersLink").assertDoesNotExist()
        rule.onNodeWithTag("settingsModelsLink").assertDoesNotExist()
        rule.onNodeWithText("Coach").assertDoesNotExist()
        rule.onNodeWithTag("settingsAppearanceLink").assertExists()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h2000dp")
    fun `danger zone row sits alone below the routine app group`() {
        rule.setContent { SettingsScreen() }
        val aboutBottom = rule.onNodeWithTag("settingsAboutLink")
            .fetchSemanticsNode().boundsInRoot.bottom
        val dangerTop = rule.onNodeWithTag("settingsDangerZoneLink")
            .fetchSemanticsNode().boundsInRoot.top
        // Its own plate separated from the routine App rows, not another row in that group.
        assertTrue("Danger zone must come after the routine App rows", dangerTop > aboutBottom)
        assertTrue("Danger zone must sit in its own separated plate", dangerTop - aboutBottom >= 16f)
    }

    @Test
    fun `settings root holds no controls - they live one level deeper`() {
        rule.setContent { SettingsScreen() }
        rule.onNodeWithTag("contextSystemDataRow").assertDoesNotExist()
        rule.onNodeWithTag("contextMemoryRow").assertDoesNotExist()
        rule.onNodeWithText("Privacy Policy").assertDoesNotExist()
        rule.onNodeWithText("Version").assertDoesNotExist()
    }

    @Test
    fun `expanded settings headings follow visual row-major order`() {
        rule.setContent {
            FrankTheme {
                CompositionLocalProvider(LocalWidthClass provides WidthClass.EXPANDED) {
                    SettingsScreen()
                }
            }
        }
        val headings = rule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().map { node ->
            node.config[SemanticsProperties.Text].joinToString("") { it.text }
        }
        assertEquals(listOf("You", "Coach", "App"), headings)
    }

    @Test
    fun `coach renders behavior and context rows`() {
        rule.setContent {
            CoachScreen(
                deps = coachScreenDeps(
                    ctx,
                    contextSettings = ContextSettings(ctx),
                    chatSettings = ChatSettings(ctx).apply { setSystemPromptEnabled(true) },
                ),
            )
        }
        rule.onNodeWithText("Personas").assertExists()
        rule.onNodeWithTag("settingsCoachMemoryLink").assertExists()
        rule.onNodeWithTag("settingsSystemPromptRow").assertExists()
        rule.onNodeWithTag("settingsWidgetsRow").assertExists()
        rule.onNodeWithTag("contextSystemDataRow").assertExists()
        rule.onNodeWithTag("contextProfileRow").assertExists()
        rule.onNodeWithTag("contextMemoryRow").assertExists()
        rule.onNodeWithTag("contextWeeklyRow").assertExists()
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `coach numeric drafts survive state restoration`() {
        val tester = StateRestorationTester(rule)
        tester.setContent { CoachScreen(deps = coachScreenDeps(ctx)) }
        val drafts = mapOf(
            "settingsTemperatureRowField" to "1.",
            "settingsMaxTokensRowField" to "4096",
            "settingsTokenBudgetRowField" to "12000",
        )
        drafts.forEach { (tag, draft) ->
            rule.onNodeWithTag(tag).performScrollTo().performTextReplacement(draft)
        }

        tester.emulateSavedInstanceStateRestore()

        drafts.forEach { (tag, draft) ->
            rule.onNodeWithTag(tag).performScrollTo().assertTextContains(draft)
        }
    }

    @Test
    fun `appearance hides the start screen choice while ai features are off`() {
        val uiPrefs = UiPrefs(ctx).apply {
            setAiFeaturesEnabled(false)
            setStartDestination(StartDestination.CHATS)
        }
        rule.setContent { AppearanceScreen(deps = AppearanceScreenDeps(uiPrefs)) }

        rule.onNodeWithTag("start-destination-row").assertDoesNotExist()
        rule.onNodeWithTag("show-nav-labels-row").assertExists()

        uiPrefs.setAiFeaturesEnabled(true)
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("start-destination-row").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("start-destination-row").performScrollTo().assertExists()

        uiPrefs.setAiFeaturesEnabled(false)
        rule.waitForIdle()
    }

    @Test
    fun `coach hosts the in-chat widgets toggle and writes uiPrefs`() {
        val uiPrefs = UiPrefs(ctx).apply { setWidgetsEnabled(true) }
        rule.setContent { CoachScreen(deps = coachScreenDeps(ctx, uiPrefs = uiPrefs)) }

        rule.onNodeWithTag("settingsWidgetsRow").performScrollTo().assertIsOn().performClick()
        rule.waitForIdle()

        assertFalse(uiPrefs.widgetsEnabled.value)
    }

    @Test
    fun `chat suggestions row opens its editor`() {
        rule.setContent { CoachScreen(deps = coachScreenDeps(ctx)) }

        rule.onNodeWithTag("settingsChatSuggestionsLink").performScrollTo().performClick()

        rule.onNodeWithTag("chatSuggestionsField").assertExists()
    }
}
