package app.frank.settings

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.frank.chat.ChatStore
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DangerZoneScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun chatStore(): ChatStore {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = File(ctx.filesDir, "dangerzone_${System.nanoTime()}")
            .apply { deleteRecursively() }
        return TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
    }

    @Test
    fun `renders the destructive actions and their confirm dialogs`() {
        val repo = TestRepos.nutrition()
            // The wipe action needs nutrition data: meals or (tracked) water.
            .apply { updateSettings { it.copy(waterTrackingEnabled = true) } }
            .also { it.logWaterNow(250) }
        val chat = chatStore().also { it.create() }
        rule.setContent {
            DangerZoneScreen(
                deps = testDiaryDataDeps(chatStore = chat, nutritionRepo = repo),
            )
        }

        rule.onNodeWithTag("diary-wipe-action").assertIsEnabled()
        rule.onNodeWithTag("diary-delete-chats-action").assertIsEnabled()
        // No measurements: the body-records wipe stays armed off.
        rule.onNodeWithTag("diary-wipe-measurements-action").assertIsNotEnabled()
        // Start-over resets are always meaningful: armed with no data too.
        rule.onNodeWithTag("diary-reset-action").assertIsEnabled()
        rule.onNodeWithTag("diary-reset-full-action").assertIsEnabled()

        rule.onNodeWithTag("diary-wipe-action").performClick()
        rule.onNodeWithText("Delete nutrition data?").assertExists()

        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithTag("diary-delete-chats-action").performClick()
        rule.onNodeWithText("Delete all chats?").assertExists()
    }

    @Test
    fun `actions stay visible but disabled when there is nothing to delete`() {
        rule.setContent { DangerZoneScreen(deps = testDiaryDataDeps()) }
        rule.onNodeWithTag("diary-wipe-action").assertIsNotEnabled()
        rule.onNodeWithTag("diary-wipe-measurements-action").assertIsNotEnabled()
        rule.onNodeWithTag("diary-delete-chats-action").assertIsNotEnabled()
        rule.onNodeWithText("Delete nutrition data?").assertDoesNotExist()
        rule.onNodeWithText("Delete measurements?").assertDoesNotExist()
        rule.onNodeWithText("Delete all chats?").assertDoesNotExist()
        rule.onNodeWithTag("diary-reset-action").assertIsEnabled()
        rule.onNodeWithTag("diary-reset-full-action").assertIsEnabled()
    }

    @Test
    fun `one weight record arms the measurements wipe and not the nutrition one`() {
        val repo = TestRepos.nutrition()
            .also { it.logWeight(80_000.0, "2026-06-20T08:00:00Z", "w1") }
        rule.setContent {
            DangerZoneScreen(
                deps = testDiaryDataDeps(nutritionRepo = repo),
            )
        }

        // Body records are not nutrition: each data kind gates its own action.
        rule.onNodeWithTag("diary-wipe-action").assertIsNotEnabled()
        rule.onNodeWithTag("diary-wipe-measurements-action").assertIsEnabled()

        rule.onNodeWithTag("diary-wipe-measurements-action").performClick()
        rule.onNodeWithText("Delete measurements?").assertExists()
        rule.onNodeWithText("Delete").performClick()
        rule.runOnIdle {
            org.junit.Assert.assertTrue(repo.weight.value.isEmpty())
        }
    }

    @Test
    fun `the nutrition wipe leaves body records alone`() {
        val repo = TestRepos.nutrition()
            .also {
                it.logMeal(
                    NutritionRepository.MealFields(
                        description = "Oats",
                        mealType = "breakfast",
                        calories = 300.0,
                        proteinG = null,
                        carbsG = null,
                        fatG = null,
                        fiberG = null,
                        sugarG = null,
                        caffeineMg = null,
                        notes = null,
                    ),
                    "2026-06-20T08:00:00Z", "",
                )
                it.logWeight(80_000.0, "2026-06-20T08:10:00Z", "w1")
            }
        rule.setContent {
            DangerZoneScreen(
                deps = testDiaryDataDeps(nutritionRepo = repo),
            )
        }

        rule.onNodeWithTag("diary-wipe-action").performClick()
        rule.onNodeWithText("Delete nutrition data?").assertExists()
        rule.onNodeWithText("Delete").performClick()
        rule.runOnIdle {
            org.junit.Assert.assertTrue(repo.meals.value.isEmpty())
            // The weigh-in survives: measurements own their own action.
            org.junit.Assert.assertEquals(1, repo.weight.value.size)
        }
    }

    @Test
    fun `back navigation returns to the caller`() {
        var backPressed = false
        rule.setContent {
            DangerZoneScreen(
                onBack = { backPressed = true },
                deps = testDiaryDataDeps(),
            )
        }
        rule.onNodeWithContentDescription("Back").performClick()
        assertTrue(backPressed)
    }
}
