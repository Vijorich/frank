package app.frank.nutritionui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.todayNoonIso
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class WeightEditDialogTest {

    @get:Rule
    val rule = createComposeRule()

    private fun deps(): MeasurementsScreenDeps {
        return MeasurementsScreenDeps(
            TestRepos.nutrition(),
            HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        )
    }

    @Test
    fun `first add grips the typical-adult dial and saves the typed value`() {
        val deps = deps()
        val repo = deps.repo
        rule.setContent { MeasurementsScreen(onBack = {}, deps = deps) }

        rule.onNodeWithTag("measurement-add-fab").performClick()
        // No records yet: the add dialog is the same ruler as with history, its
        // dial gripping the typical-adult preview — nothing is written until
        // Save, and the readout stays tap-to-type for an exact value.
        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("70.0")
        rule.onNodeWithText("Save").assertIsEnabled()

        rule.onNodeWithTag("weight-ruler-value").performClick()
        rule.onNodeWithTag("weight-ruler-value").performTextReplacement("70.1")
        rule.onNodeWithTag("weight-ruler-value").performImeAction()
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.weight.value.isNotEmpty() }
        assertEquals(70_100.0, repo.weight.value.single().weightG, 0.0)
    }

    @Test
    fun `fine precision shrinks the plus step to a twentieth`() {
        val deps = deps()
        val repo = deps.repo
        repo.updateSettings { it.copy(weightPrecision = 0.05) }
        repo.logWeight(70_000.0, todayNoonIso())
        rule.setContent { MeasurementsScreen(onBack = {}, deps = deps) }

        rule.onNodeWithTag("measurement-add-fab").performClick()
        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("70.00")
        rule.onNodeWithTag("weight-ruler-unit").assertDoesNotExist()

        rule.onNodeWithTag("weight-ruler-plus").performClick()
        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("70.05")
    }

    @Test
    fun `autoAdd opens the log dialog without a tap`() {
        rule.setContent { MeasurementsScreen(onBack = {}, autoAdd = true, deps = deps()) }
        rule.onNodeWithTag("weight-ruler-value").assertExists()
        rule.onNodeWithText("Save").assertExists()
    }

    @Test
    fun `without autoAdd the dialog stays closed`() {
        rule.setContent { MeasurementsScreen(onBack = {}, deps = deps()) }
        rule.waitForIdle()
        rule.onNodeWithTag("weight-ruler-value").assertDoesNotExist()
    }
}
