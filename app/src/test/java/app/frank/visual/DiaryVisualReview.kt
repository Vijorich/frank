package app.frank.visual

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import app.frank.App
import app.frank.backup.BackupAutoSettings
import app.frank.backup.FullBackupSources
import app.frank.backup.local
import app.frank.health.Sex
import app.frank.nutritionui.BackupScreen
import app.frank.nutritionui.DiarySearchScreen
import app.frank.nutritionui.DiarySearchScreenDeps
import app.frank.nutritionui.GoalsEditorScreen
import app.frank.nutritionui.NutritionScreen
import app.frank.nutritionui.NutritionScreenDeps
import app.frank.nutritionui.RollingDateText
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTextStyles
import java.io.File
import java.time.LocalDate
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The diary surfaces at the review default size (w412dp, a Pixel-class phone):
 * the seeded day, its scrolled and dark variants, the date-roll half-way frame,
 * the goals editor, the walked diary-search query and the two backup cards.
 *
 * Opt-in: the [VisualReviewGate] runner fires zero test events unless
 * VISUAL_REVIEW is set (see [ReviewDevice] for the matrix classes).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class DiaryVisualReview {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `nutrition diary`() {
        val repo = nutritionRepo()
        seedDiary(repo)
        rule.setContent {
            ReviewChrome { NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo)) }
        }
        rule.snap("nutrition_diary")
    }

    @Test
    fun `nutrition diary scrolled`() {
        val repo = nutritionRepo()
        seedDiary(repo)
        rule.setContent {
            ReviewChrome { NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo)) }
        }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { swipeUp() }
        rule.snap("nutrition_diary_scrolled")
    }

    @Test
    fun `nutrition diary dark`() {
        val repo = nutritionRepo()
        seedDiary(repo)
        rule.setContent {
            ReviewChrome(mode = ThemeMode.DARK) {
                NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo))
            }
        }
        rule.snap("nutrition_diary_dark")
    }

    @Test
    fun `nutrition diary date roll halfway`() {
        rule.setContent {
            ReviewChrome {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        RollingDateText(
                            from = "09.11.2026",
                            to = "10.11.2026",
                            progressProvider = { 0.5f },
                            accessibleText = "10.11.2026",
                            style = FrankTextStyles.dateRoll(MaterialTheme.typography),
                        )
                    }
                }
            }
        }
        rule.snap("nutrition_diary_date_roll_half")
    }

    @Test
    fun `goals editor`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.setGoals {
            it.copy(
                dailyCalories = 2050.0,
                dailyProteinG = 150.0,
                dailyCarbsG = 210.0,
                dailyFatG = 65.0,
                dailyFiberG = 30.0,
                dailySugarG = 50.0,
                dailyCaffeineMg = 400.0,
                dailyWaterMl = 2500,
                targetWeightG = 75_000.0,
                weeklyWeightChangeKg = -0.5,
            )
        }
        seedWeightHistory(repo)
        profiles.update { it.copy(heightCm = 178f, birthDateIso = LocalDate.now().minusYears(32).toString(), sex = Sex.MALE) }
        rule.setContent {
            ReviewChrome { GoalsEditorScreen(onBack = {}, repo = repo, profileRepo = profiles) }
        }
        rule.snap("goals_editor")
    }

    @Test
    fun `diary search`() {
        val repo = nutritionRepo()
        val zone = repo.zone()
        val seeds = listOf(
            Triple("Chicken caesar salad", "lunch", 3L),
            Triple("Oatmeal with banana", "breakfast", 1L),
            Triple("Chicken noodle soup", "dinner", 6L),
            Triple("Grilled chicken wrap", "lunch", 11L),
            Triple("Salmon teriyaki", "dinner", 13L),
        )
        seeds.forEachIndexed { i, (desc, type, days) ->
            repo.logMeal(
                meal(desc, type, 480.0 + i * 20, 32.0, 40.0, 16.0),
                daysAgoIso(zone, days),
                ""
            )
        }
        rule.setContent {
            ReviewChrome { DiarySearchScreen(onBack = {}, onOpenDate = {}, deps = DiarySearchScreenDeps(repo)) }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("diarySearchBar").performTextInput("chicken")
        rule.waitForIdle()
        rule.waitForIdle()
        rule.snap("diary_search")
    }

    @Test
    fun `backup`() {
        App.graph.backupPrefs.setMode(BackupAutoSettings.Mode.OFF)
        val dir = File(reviewContext().filesDir, "visual-review-backup").apply { deleteRecursively() }
        val sources = FullBackupSources.local(reviewContext(), dir)
        seedBackupCounts(sources.nutritionRepo)
        rule.setContent {
            ReviewChrome { BackupScreen(onBack = {}, sources = sources) }
        }
        rule.snap("backup")
    }

    @Test
    fun `backup auto`() {
        // The busiest automatic-backup state: every segment of the merged card is
        // present (mode, weekly, folder, password, retention, missing-password ask).
        App.graph.backupPrefs.setMode(BackupAutoSettings.Mode.AUTO)
        App.graph.backupPrefs.setWeekly(true)
        App.graph.backupPrefs.setMaxCopies(3)
        val dir = File(reviewContext().filesDir, "visual-review-backup-auto").apply { deleteRecursively() }
        val sources = FullBackupSources.local(reviewContext(), dir)
        seedBackupCounts(sources.nutritionRepo)
        rule.setContent {
            ReviewChrome { BackupScreen(onBack = {}, sources = sources) }
        }
        rule.snap("backup_auto")
    }
}
