package app.frank.nutritionui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import app.frank.nutrition.MetricKind
import app.frank.ui.FrankTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w700dp-h1000dp-xhdpi")
class MetricHeroTypeTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `weight and body summaries share the top display tabular hero role in semibold italic`() {
        lateinit var expected: TextStyle
        rule.setContent {
            FrankTheme {
                expected = MaterialTheme.typography.displayLargeEmphasized.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Italic,
                )
                Column {
                    MetricHero(
                        value = "72.0 kg",
                        date = null,
                        secondary = persistentListOf(),
                        targetText = null,
                        valueTag = "weight-value",
                    )
                    BodyMetricSummary(
                        kind = MetricKind.BODY_FAT,
                        latest = "22.5 %",
                        date = null,
                        change = null,
                        average = null,
                    )
                }
            }
        }

        val weight = textLayout("72.0 kg", tagged = true)
        val bodyFat = textLayout("22.5 %", tagged = false)
        listOf(weight, bodyFat).forEach { layout ->
            assertEquals(expected.fontSize, layout.layoutInput.style.fontSize)
            assertEquals(expected.fontWeight, layout.layoutInput.style.fontWeight)
            assertEquals(expected.fontStyle, layout.layoutInput.style.fontStyle)
            assertEquals("tnum", layout.layoutInput.style.fontFeatureSettings)
        }
    }

    private fun textLayout(text: String, tagged: Boolean): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = if (tagged) {
            rule.onNodeWithTag("weight-value", useUnmergedTree = true)
        } else {
            rule.onNodeWithText(text, useUnmergedTree = true)
        }
        node.fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        assertTrue(layouts.isNotEmpty())
        return layouts.single()
    }
}
