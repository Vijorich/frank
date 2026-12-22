package app.frank.visual

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import app.frank.chatvm.ChatSettings
import app.frank.context.ContextSettings
import app.frank.notify.RemindersScreen
import app.frank.notify.RemindersScreenDeps
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import app.frank.settings.AboutScreen
import app.frank.settings.AppearanceScreen
import app.frank.settings.AppearanceScreenDeps
import app.frank.settings.CoachMemoryScreen
import app.frank.settings.CoachMemoryScreenDeps
import app.frank.settings.CoachScreen
import app.frank.settings.DangerZoneScreen
import app.frank.settings.DiaryDataScreen
import app.frank.settings.SettingsScreen
import app.frank.settings.ThemeMode
import app.frank.settings.UiPrefs
import app.frank.settings.UiPrefsSnapshot
import app.frank.settings.coachScreenDeps
import app.frank.settings.testDiaryDataDeps
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The settings family at the review default size: settings (light and dark),
 * appearance, coach, coach memory, diary data, about, danger zone and the
 * reminders list in both themes.
 *
 * Opt-in: the [VisualReviewGate] runner fires zero test events unless
 * VISUAL_REVIEW is set (see [ReviewDevice] for the matrix classes).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class SettingsVisualReview {

    @get:Rule
    val rule = createComposeRule()

    // Settings family

    @Test
    fun `settings`() {
        rule.setContent { ReviewChrome { SettingsScreen() } }
        rule.snap("settings")
    }

    @Test
    fun `settings dark`() {
        rule.setContent { ReviewChrome(mode = ThemeMode.DARK) { SettingsScreen() } }
        rule.snap("settings_dark")
    }

    @Test
    fun `appearance`() {
        rule.setContent {
            ReviewChrome { AppearanceScreen(deps = AppearanceScreenDeps(UiPrefs(reviewContext()))) }
        }
        rule.snap("appearance")
    }

    @Test
    fun `appearance palettes`() {
        rule.setContent {
            ReviewChrome { AppearanceScreen(deps = AppearanceScreenDeps(UiPrefs(reviewContext()))) }
        }
        rule.onNodeWithTag("paletteOption-ocean").performScrollTo()
        rule.snap("appearance_palettes")
    }

    @Test
    fun `appearance palettes dark`() {
        rule.setContent {
            ReviewChrome(mode = ThemeMode.DARK) {
                AppearanceScreen(deps = AppearanceScreenDeps(UiPrefs(reviewContext())))
            }
        }
        rule.onNodeWithTag("paletteOption-ocean").performScrollTo()
        rule.snap("appearance_palettes_dark")
    }

    @Test
    fun `appearance amoled`() {
        val prefs = UiPrefs(reviewContext()).apply {
            setTheme(ThemeMode.DARK)
            setUseDynamicColor(false)
            setAmoledDark(true)
        }
        try {
            rule.setContent {
                ReviewChrome(mode = ThemeMode.DARK, amoledDark = true) {
                    AppearanceScreen(deps = AppearanceScreenDeps(prefs))
                }
            }
            rule.onNodeWithTag("amoled-dark-row").performScrollTo()
            rule.snap("appearance_amoled")
        } finally {
            prefs.replaceAll(UiPrefsSnapshot())
        }
    }

    @Test
    fun `coach`() {
        rule.setContent {
            ReviewChrome {
                CoachScreen(
                    deps = coachScreenDeps(
                        reviewContext(),
                        contextSettings = ContextSettings(reviewContext()),
                        chatSettings = ChatSettings(reviewContext()).apply { setSystemPromptEnabled(true) },
                    ),
                )
            }
        }
        rule.snap("coach")
    }

    @Test
    fun `coach memory`() {
        val repo = nutritionRepo()
        repo.addMemory("Prefers salmon over red meat", createdByUser = true)
        repo.addMemory("Runs 5k every morning before work", createdByUser = false)
        repo.addMemory("Allergic to peanuts", createdByUser = true)
        rule.setContent {
            ReviewChrome {
                CoachMemoryScreen(
                    onBack = {},
                    deps = CoachMemoryScreenDeps(repo),
                )
            }
        }
        rule.snap("coach_memory")
    }

    @Test
    fun `diary data`() {
        rule.setContent {
            ReviewChrome { DiaryDataScreen(deps = testDiaryDataDeps()) }
        }
        rule.snap("diary_data")
    }

    @Test
    fun `about`() {
        rule.setContent { ReviewChrome { AboutScreen() } }
        rule.snap("about")
    }

    @Test
    fun `danger zone`() {
        rule.setContent {
            ReviewChrome { DangerZoneScreen(deps = testDiaryDataDeps()) }
        }
        rule.snap("danger_zone")
    }

    // Reminders

    private fun setReminders(dark: Boolean, name: String) {
        rule.setContent {
            ReviewChrome(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                RemindersScreen(
                    onBack = {},
                    deps = RemindersScreenDeps(
                        MutableStateFlow(NutritionGoals(dailyWaterMl = 2500)),
                        MutableStateFlow(NutritionSettings(waterTrackingEnabled = true)),
                        reminderStore(),
                    ),
                )
            }
        }
        rule.snap(name)
    }

    @Test
    fun `reminders`() = setReminders(dark = false, name = "reminders")

    @Test
    fun `reminders dark`() = setReminders(dark = true, name = "reminders_dark")
}
