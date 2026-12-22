package app.frank.health

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class WeightEditorTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `weight record field opens the shared dialog and logs a measurement on Save`() {
        var saved: Pair<Double, String>? = null
        rule.setContent {
            FrankTheme {
                WeightRecordField(
                    valueKg = 75f,
                    weightUnit = "kg",
                    precision = 0.1,
                    zone = java.time.ZoneId.systemDefault(),
                    locale = java.util.Locale.ENGLISH,
                    label = "Weight",
                    onSave = { grams, iso -> saved = grams to iso },
                )
            }
        }

        // The read-only trigger is the single merged TalkBack node: it carries the
        // "Weight: 75.0 kg" announcement (the inner field's semantics are cleared).
        rule.onNodeWithTag("weight-field").assertExists()
        rule.onNode(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf("Weight: 75.0 kg"),
            )
        ).assertExists()
        rule.onNodeWithTag("weight-trigger").performClick()
        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("75.0")
        rule.onNodeWithTag("weight-ruler-plus").performClick()
        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("75.1")
        assertEquals(null, saved)
        rule.onNodeWithText("Save").performClick()

        assertEquals(75_100.0, saved!!.first, 0.0)
        assertTrue(saved.second.isNotBlank())
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `open dialog and pending weight survive state restoration`() {
        var saved: Pair<Double, String>? = null
        val tester = StateRestorationTester(rule)
        tester.setContent {
            FrankTheme {
                WeightRecordField(
                    valueKg = 75f,
                    weightUnit = "kg",
                    precision = 0.1,
                    zone = java.time.ZoneId.systemDefault(),
                    locale = java.util.Locale.ENGLISH,
                    label = "Weight",
                    onSave = { grams, iso -> saved = grams to iso },
                )
            }
        }
        rule.onNodeWithTag("weight-trigger").performClick()
        rule.onNodeWithTag("weight-ruler-plus").performClick()
        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("75.1")

        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("75.1")
        assertEquals(null, saved)
        rule.onNodeWithText("Save").performClick()
        assertEquals(75_100.0, saved!!.first, 0.0)
    }

    @Test
    fun `weight record field cancel logs nothing`() {
        var saved: Pair<Double, String>? = null
        rule.setContent {
            FrankTheme {
                WeightRecordField(
                    valueKg = 75f,
                    weightUnit = "kg",
                    precision = 0.1,
                    zone = java.time.ZoneId.systemDefault(),
                    locale = java.util.Locale.ENGLISH,
                    label = "Weight",
                    onSave = { grams, iso -> saved = grams to iso },
                )
            }
        }

        rule.onNodeWithTag("weight-trigger").performClick()
        rule.onNodeWithTag("weight-ruler-plus").performClick()
        rule.onNodeWithText("Cancel").performClick()

        assertEquals(null, saved)
    }

    @Test
    fun `missing weight starts at the fallback grip without writing it`() {
        var saved: Pair<Double, String>? = null
        rule.setContent {
            FrankTheme {
                WeightRecordField(
                    valueKg = null,
                    weightUnit = "kg",
                    precision = 0.1,
                    zone = java.time.ZoneId.systemDefault(),
                    locale = java.util.Locale.ENGLISH,
                    label = "Weight",
                    onSave = { grams, iso -> saved = grams to iso },
                )
            }
        }

        // The ruler dialog has no date or time: Save logs "now". An unset value
        // starts at the typical-adult grip and writes nothing before Save.
        rule.onNodeWithTag("weight-trigger").performClick()
        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("70.0")
        rule.waitForIdle()
        assertEquals(null, saved)
        rule.onNodeWithText("Save").performClick()

        assertEquals(70_000.0, saved!!.first, 0.0)
        assertTrue(saved.second.isNotBlank())
    }
}
