package app.frank.nutritionui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi")
class WeightSectionUndoTest {

    @get:Rule
    val rule = createComposeRule()

    private fun deps(): MeasurementsScreenDeps {
        return MeasurementsScreenDeps(
            TestRepos.nutrition(),
            HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        )
    }

    @Test
    fun `deleting from the row menu removes the entry and undo restores the original`() {
        val deps = deps()
        val repo = deps.repo
        val logged = repo.logWeight(75_500.0, "2026-06-20T14:30:00Z").entry
        rule.setContent { MeasurementsScreen(onBack = {}, deps = deps) }

        rule.onNodeWithTag("weight-menu-${logged.id}").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.weight.value.isEmpty() }
        rule.onNodeWithText("Entry deleted").assertExists()

        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.weight.value.size == 1 }
        assertEquals(logged, repo.weight.value.single())
    }

    @Test
    fun `destructive undo remains after the timed snackbar window`() {
        val deps = deps()
        val repo = deps.repo
        val logged = repo.logWeight(75_500.0, "2026-06-20T14:30:00Z").entry
        rule.setContent { MeasurementsScreen(onBack = {}, deps = deps) }

        rule.onNodeWithTag("weight-menu-${logged.id}").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.weight.value.isEmpty() }
        rule.mainClock.advanceTimeBy(20_000)
        rule.onNodeWithText("Undo").assertExists()
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.weight.value.size == 1 }
    }

    @Test
    fun `dismissing the snackbar keeps the entry deleted`() {
        val deps = deps()
        val repo = deps.repo
        val logged = repo.logWeight(75_500.0, "2026-06-20T14:30:00Z").entry
        rule.setContent { MeasurementsScreen(onBack = {}, deps = deps) }

        rule.onNodeWithTag("weight-menu-${logged.id}").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.weight.value.isEmpty() }
        rule.onNodeWithText("Entry deleted").performTouchInput { swipeLeft() }
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals(0, repo.weight.value.size)
    }
}
