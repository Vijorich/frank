package app.frank.goals

import app.frank.todayNoonIso

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.GoalDirection
import app.frank.health.HealthProfileRepository
import app.frank.health.Sex
import app.frank.health.withGoal
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.nutritionui.GoalsEditorScreen
import app.frank.ui.Dimens
import app.frank.ui.LocalWidthClass
import app.frank.ui.WidthClass
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class GoalWeightSectionTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setup(): Pair<NutritionRepository, HealthProfileRepository> {
        val dir = Files.createTempDirectory("goal-section").toFile()
        val repo = TestRepos.nutrition()
        val profile = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        repo.logWeight(80_000.0, todayNoonIso())
        return repo to profile
    }

    private fun setScreen(
        repo: NutritionRepository,
        profile: HealthProfileRepository,
        widthClass: WidthClass = WidthClass.COMPACT,
    ) {
        rule.setContent {
            CompositionLocalProvider(LocalWidthClass provides widthClass) {
                GoalsEditorScreen(onBack = {}, repo = repo, profileRepo = profile)
            }
        }
    }

    @Test
    fun `valid goal fields keep only the connected-group seam`() {
        val (repo, profile) = setup()
        setScreen(repo, profile)
        rule.waitForIdle()

        val calories = rule.onNodeWithTag("goal-field-calories").fetchSemanticsNode().boundsInRoot
        val protein = rule.onNodeWithTag("goal-field-protein").fetchSemanticsNode().boundsInRoot
        val expectedGap = with(rule.density) { Dimens.stackedListGap.toPx() }
        assertEquals("blank supporting space inflated the field gap", expectedGap, protein.top - calories.bottom, 0.5f)
    }

    @Test
    fun `without a weight goal the target row and the slider stay hidden`() {
        val (repo, profile) = setup()
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        setScreen(repo, profile)
        rule.onNodeWithTag("goal-target-weight-row").assertDoesNotExist()
        rule.onNodeWithText("Slower").assertDoesNotExist()
    }

    @Test
    fun `choosing lose reveals the target weight row and the pace slider`() {
        val (repo, profile) = setup()
        profile.update { it.withGoal(GoalDirection.LOSE) }
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        setScreen(repo, profile)
        rule.onNodeWithTag("goal-target-weight-row").assertIsDisplayed()
        rule.onNodeWithText("Slower").assertIsDisplayed()
        rule.onNodeWithText("0.5 kg/week").assertIsDisplayed()
    }

    @Test
    fun `a date demanding more than a kilo a week warns and shows the date line`() {
        val (repo, profile) = setup()
        profile.update { it.withGoal(GoalDirection.LOSE) }
        repo.setGoals {
            it.copy(
                dailyCalories = 1800.0,
                targetWeightG = 76_000.0,
                targetDateIso = LocalDate.now().plusDays(7).toString(),
            )
        }
        setScreen(repo, profile)
        rule.onNodeWithTag("goal-pace-warning").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("goal-target-date-line").assertIsDisplayed()
        rule.onNodeWithTag("goal-pace-estimate").assertDoesNotExist()
        rule.onNodeWithText("4 kg/week").assertIsDisplayed()
    }

    @Test
    fun `a date-derived pace renders with at most two decimals`() {
        val (repo, profile) = setup()
        profile.update { it.withGoal(GoalDirection.LOSE) }
        repo.setGoals {
            it.copy(
                dailyCalories = 1800.0,
                targetWeightG = 78_050.0,
                targetDateIso = LocalDate.now().plusDays(12).toString(),
            )
        }
        setScreen(repo, profile)
        rule.onNodeWithText("1.14 kg/week").assertIsDisplayed()
        rule.onNodeWithText("1.1375 kg/week").assertDoesNotExist()
    }

    @Test
    fun `manual pace shows no target date line, arrival estimate or warning`() {
        val (repo, profile) = setup()
        profile.update { it.withGoal(GoalDirection.LOSE) }
        repo.setGoals {
            it.copy(dailyCalories = 1800.0, targetWeightG = 78_000.0, weeklyWeightChangeKg = -0.5)
        }
        setScreen(repo, profile)
        rule.onNodeWithTag("goal-target-date-line").assertDoesNotExist()
        rule.onNodeWithTag("goal-pace-estimate").assertDoesNotExist()
        rule.onNodeWithTag("goal-pace-warning").assertDoesNotExist()
    }

    @Test
    fun `the target dialog opens with the record-field date opener`() {
        val (repo, profile) = setup()
        profile.update { it.withGoal(GoalDirection.LOSE) }
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        setScreen(repo, profile)
        rule.onNodeWithTag("goal-target-weight-row").performClick()
        rule.onNodeWithContentDescription("Target date: No target date").assertExists()
    }

    @Test
    fun `a minor profile shows the medical supervision banner`() {
        val (repo, profile) = setup()
        profile.update {
            it.copy(birthDateIso = LocalDate.now().minusYears(15).toString())
                .withGoal(GoalDirection.LOSE)
        }
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        setScreen(repo, profile)
        rule.onNodeWithTag("goal-minor-warning").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `an adult profile shows no supervision banner`() {
        val (repo, profile) = setup()
        profile.update {
            it.copy(birthDateIso = LocalDate.now().minusYears(30).toString())
                .withGoal(GoalDirection.LOSE)
        }
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        setScreen(repo, profile)
        rule.onNodeWithTag("goal-minor-warning").assertDoesNotExist()
    }

    @Test
    fun `a floored pace shows the calorie floor note instead of a dead slider`() {
        val (repo, profile) = setup()
        // Sedentary 80 kg man losing 0.5 kg/wk: the macro minimums hold the
        // target at 1672 kcal, so the seeded suggestions are floor-limited.
        profile.update {
            it.copy(
                heightCm = 175f,
                birthDateIso = LocalDate.now().minusYears(30).toString(),
                sex = Sex.MALE,
                activityLevel = app.frank.health.ActivityLevel.SEDENTARY
            )
                .withGoal(GoalDirection.LOSE)
        }
        setScreen(repo, profile)
        rule.onNodeWithTag("goal-pace-floor-note").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Calorie minimum").assertExists()
        rule.onNodeWithContentDescription("Weekly rate of change").assertExists()
    }

    @Test
    fun `the calculation inputs section edits the profile and body fat`() {
        val (repo, profile) = setup()
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        profile.update {
            it.copy(
                heightCm = 175f,
                birthDateIso = LocalDate.now().minusYears(30).toString(),
                sex = Sex.MALE
            )
        }
        setScreen(repo, profile)
        rule.onNodeWithTag("goal-inputs").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("goal-body-fat-row").performScrollTo().performClick()
        // The dialog always presents the ruler; an unset value starts at the
        // typical-adult grip, so Save is never blocked on a typed draft.
        rule.onNodeWithTag("goal-body-fat-ruler-value").assertTextEquals("25")
        rule.onNodeWithText("Cancel").assertExists()
        rule.onNodeWithText("Save").assertIsEnabled()

        rule.onNodeWithTag("goal-body-fat-ruler-value").performClick()
        rule.onNodeWithTag("goal-body-fat-ruler-value").performTextReplacement("22.5")
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            repo.latestMeasurement(MetricKind.BODY_FAT) != null
        }
        assertEquals(225.0, repo.latestMeasurement(MetricKind.BODY_FAT)!!.value, 0.0)

        // The field's trailing remove icon clears the saved measurement.
        rule.onNodeWithTag("goal-body-fat-remove").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            repo.latestMeasurement(MetricKind.BODY_FAT) == null
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w700dp-h1000dp-xhdpi")
    fun `body-fat editor stays the compact dialog on medium windows`() {
        val (repo, profile) = setup()
        setScreen(repo, profile, WidthClass.MEDIUM)

        rule.onNodeWithTag("goal-body-fat-row").performScrollTo().performClick()
        // One-value pickers never become adaptive full-screen editors; the
        // dialog is the compact one at every window size.
        rule.onNodeWithTag("adaptive-editor-floating").assertDoesNotExist()
        rule.onNodeWithTag("goal-body-fat-ruler-value").assertIsDisplayed()
        rule.onNodeWithText("Cancel").assertIsDisplayed()
        rule.onNodeWithText("Save").assertIsEnabled()
    }
}
