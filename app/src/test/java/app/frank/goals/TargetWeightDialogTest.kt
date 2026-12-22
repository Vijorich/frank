package app.frank.goals

import app.frank.todayNoonIso

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.GoalDirection
import app.frank.health.HealthProfileRepository
import app.frank.health.withGoal
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.nutritionui.GoalsEditorScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class TargetWeightDialogTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setup(): Pair<NutritionRepository, HealthProfileRepository> {
        val dir = Files.createTempDirectory("target-dialog").toFile()
        return TestRepos.nutrition() to HealthProfileRepository(
            TestStores.health(TestDb.inMemory())
        )
    }

    private fun setScreen(repo: NutritionRepository, profile: HealthProfileRepository) {
        rule.setContent { GoalsEditorScreen(onBack = {}, repo = repo, profileRepo = profile) }
    }

    @Test
    fun `dialog saves the target weight with the slider pace when no date is chosen`() {
        val (repo, profile) = setup()
        profile.update { it.withGoal(GoalDirection.LOSE) }
        repo.logWeight(80_000.0, todayNoonIso())
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        setScreen(repo, profile)

        rule.onNodeWithTag("goal-target-weight-row").performClick()
        rule.onNodeWithTag("goal-ruler-value").assertTextEquals("80.0")
        rule.onNodeWithTag("goal-ruler-unit").assertDoesNotExist()
        rule.onNodeWithTag("goal-ruler-plus").performClick()
        rule.onNodeWithTag("goal-dialog-save").performClick()

        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.goals.value.targetWeightG == 80_100.0 }
        assertEquals(80_100.0, repo.goals.value.targetWeightG!!, 0.0)
        assertNull(repo.goals.value.targetDateIso)
        assertEquals(-0.5, repo.goals.value.weeklyWeightChangeKg!!, 0.0)
    }

    @Test
    fun `target without any weight history requires an explicit value`() {
        val (repo, profile) = setup()
        profile.update { it.withGoal(GoalDirection.LOSE) }
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        setScreen(repo, profile)

        rule.onNodeWithTag("goal-target-weight-row").performClick()
        rule.onNodeWithTag("goal-dialog-save").assertIsNotEnabled()

        rule.onNodeWithTag("goal-ruler-value").performTextInput("75.0")
        rule.onNodeWithTag("goal-dialog-save").assertIsEnabled().performClick()
        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.goals.value.targetWeightG == 75_000.0 }
        assertEquals(75_000.0, repo.goals.value.targetWeightG!!, 0.0)
    }

    @Test
    fun `a target date shows its derived pace on the slider and stores it on save`() {
        val (repo, profile) = setup()
        profile.update { it.withGoal(GoalDirection.LOSE) }
        repo.logWeight(80_000.0, todayNoonIso())
        val targetDate = LocalDate.now().plusDays(14)
        repo.setGoals {
            it.copy(
                dailyCalories = 1800.0,
                targetWeightG = 79_600.0,
                targetDateIso = targetDate.toString()
            )
        }
        setScreen(repo, profile)

        rule.onNodeWithText("0.2 kg/week").assertExists()
        rule.onNodeWithText("Target date:", substring = true).assertExists()

        rule.onNodeWithTag("goal-target-weight-row").performClick()
        rule.onNodeWithTag("goal-ruler-minus").performClick()
        rule.onNodeWithTag("goal-dialog-save").performClick()
        rule.onNodeWithTag("dirtySaveBar").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { repo.goals.value.weeklyWeightChangeKg != null }
        assertEquals(79_500.0, repo.goals.value.targetWeightG!!, 0.0)
        assertEquals(targetDate.toString(), repo.goals.value.targetDateIso)
        assertEquals(-0.25, repo.goals.value.weeklyWeightChangeKg!!, 1e-9)
    }
}
