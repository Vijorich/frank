package app.frank.nutritionui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Portion-dialog behaviour: validation and recovery, scaling by the product's
 * own basis, presentation precision, preset options, secondary nutrient rows and
 * state restoration. The layout/viewport contracts live in
 * [PortionDialogLayoutTest]; the food-search surfaces in `FoodSearch*Test`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class PortionDialogTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `portion errors explain the range and recover after correction`() {
        var added: Double? = null
        var addedCount: Int? = null
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "How much did you eat?",
                    kcal = 100.0,
                    proteinG = 10.0,
                    carbsG = 20.0,
                    fatG = 5.0,
                ),
                onDismiss = {},
                onAdd = { grams, count ->
                    added = grams
                    addedCount = count
                },
            )
        }

        for (input in listOf("", "0", "-1", "abc", "10001")) {
            rule.onNodeWithTag("portionGrams").performTextReplacement(input)
            rule.onNodeWithTag("portionAdd").assertIsNotEnabled()
            assertTrue(
                "No error semantics for '$input'",
                rule.onNodeWithTag("portionGrams").fetchSemanticsNode()
                    .config.contains(SemanticsProperties.Error),
            )
        }

        rule.onNodeWithTag("portionGrams").performTextReplacement("250")
        assertFalse(
            rule.onNodeWithTag("portionGrams").fetchSemanticsNode()
                .config.contains(SemanticsProperties.Error),
        )
        rule.onNodeWithTag("portionAdd").assertIsEnabled().performClick()
        assertEquals(250.0, added!!, 0.0)
        assertEquals(1, addedCount)
    }

    @Test
    fun `portion dialog states and scales by the product's own basis`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Oats",
                    kcal = 100.0,
                    proteinG = 10.0,
                    carbsG = 20.0,
                    fatG = 5.0,
                    basisGrams = 34.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        // One basis unit is the offered default, so the preview starts unscaled.
        rule.onNodeWithTag("portionTotalGrams").assertTextContains("34 g", substring = true)
        rule.onNodeWithTag("portionKcal").assertTextContains("100 kcal", substring = true)

        rule.onNodeWithTag("portionGrams").performTextReplacement("68")
        rule.onNodeWithTag("portionKcal").assertTextContains("200 kcal", substring = true)
    }

    @Test
    fun `portion dialog shows a product's serving precision as a portion figure`() {
        // The Publix cola: OFF derives the 8 fl oz serving as 236.588 g and the
        // caffeine as 8.7 mg per 100 g. Neither the three-decimal weight nor the
        // binary tail of the scaled figure belongs on screen.
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Cola",
                    brand = "Publix",
                    kcal = 20.4,
                    proteinG = 0.0,
                    carbsG = 5.1,
                    fatG = 0.0,
                    basisGrams = 236.588,
                    servingGrams = 236.588,
                    caffeineMg = 8.7,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithTag("portionGrams").assertTextContains("236.6")
        // The option that matches the seeded serving is the selected one even
        // though the field carries the display-rounded weight, not the raw
        // 236.588: the selector's field names it.
        rule.onNodeWithContentDescription("Portion: 1 serving").assertExists()
        rule.onNodeWithTag("portionMacro-carbs").assertTextContains("5.1 g", substring = true)
        // Caffeine is one row in the secondary block: the tag rides the whole row,
        // so the merged node carries the label and the figure.
        rule.onNodeWithText("Caffeine").assertExists()
        rule.onNodeWithTag("portionCaffeine").assertTextContains("9 mg", substring = true)
        // The rounded figure is still a parseable portion, so Add stays live.
        rule.onNodeWithTag("portionAdd").assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "ru-rRU-w360dp-h640dp")
    fun `portion field seeds the locale separator and still parses`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Cola",
                    kcal = 20.4,
                    proteinG = 1.0,
                    carbsG = 5.1,
                    fatG = 0.0,
                    basisGrams = 236.588,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithTag("portionGrams").assertTextContains("236,6")
        // AC-014: the UI locale's comma separator in a rendered macro figure.
        rule.onNodeWithTag("portionMacro-carbs").assertTextContains("5,1 г", substring = true)
        rule.onNodeWithTag("portionAdd").assertIsEnabled()
    }

    @Test
    fun `portion preset options fill the selected serving weight`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Energy drink",
                    kcal = 45.0,
                    proteinG = 0.0,
                    carbsG = 10.0,
                    fatG = 0.0,
                    basisGrams = 100.0,
                    servingGrams = 250.0,
                    packageGrams = 500.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithTag("portionPresets").performClick()
        rule.onNodeWithTag("portionPreset-250.0").performClick()
        rule.onNodeWithTag("portionGrams").assertTextContains("250")
        // The selector now names the portion the user picked, and the menu row
        // carried its grams while it was open.
        rule.onNodeWithContentDescription("Portion: 1 serving").assertExists()
    }

    @Test
    fun `preview shows the scaled energy and macro grams`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Oats",
                    kcal = 200.0,
                    proteinG = 10.0,
                    carbsG = 20.0,
                    fatG = 5.0,
                    basisGrams = 100.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithTag("portionKcal").assertTextContains("200 kcal", substring = true)
        rule.onNodeWithTag("portionMacro-protein").assertTextContains("10 g", substring = true)
        rule.onNodeWithTag("portionMacro-carbs").assertTextContains("20 g", substring = true)
        rule.onNodeWithTag("portionMacro-fat").assertTextContains("5 g", substring = true)

        rule.onNodeWithTag("portionGrams").performTextReplacement("200")
        rule.onNodeWithTag("portionKcal").assertTextContains("400 kcal", substring = true)
        rule.onNodeWithTag("portionMacro-protein").assertTextContains("20 g", substring = true)
    }

    @Test
    fun `macro rows are omitted for nutrients the record lacks`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Partial",
                    kcal = 100.0,
                    proteinG = 10.0,
                    carbsG = 20.0,
                    fatG = null,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithTag("portionMacro-protein").assertExists()
        rule.onNodeWithTag("portionMacro-carbs").assertExists()
        rule.onNodeWithTag("portionMacro-fat").assertDoesNotExist()
        rule.onNodeWithText("Some label values are missing").assertExists()
        // A missing secondary nutrient stays absent, never "0 g".
        rule.onNodeWithText("Fiber").assertDoesNotExist()
    }

    @Test
    fun `partial records keep the energy fallback and still allow adding`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "No energy",
                    kcal = null,
                    proteinG = 10.0,
                    carbsG = 20.0,
                    fatG = 5.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithTag("portionKcal").assertTextContains("–", substring = true)
        rule.onNodeWithText("Some label values are missing").assertExists()
        // Portion validity does not depend on the label's completeness.
        rule.onNodeWithTag("portionAdd").assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-mdpi")
    fun `portion preset menu matches the field width`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Energy drink",
                    kcal = 45.0,
                    proteinG = 0.0,
                    carbsG = 10.0,
                    fatG = 0.0,
                    servingGrams = 250.0,
                    packageGrams = 500.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }
        rule.onNodeWithTag("portionPresets").performClick()
        rule.waitForIdle()
        val field = rule.onNodeWithTag("portionPresets").fetchSemanticsNode().boundsInRoot
        val row = rule.onNodeWithTag("portionPreset-250.0").fetchSemanticsNode().boundsInRoot
        val itemInset = with(rule.density) { 8.dp.toPx() }
        assertEquals(field.width - itemInset, row.width, 1f)
    }

    @Test
    fun `preset options cover serving, package and half package`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Energy drink",
                    kcal = 45.0,
                    proteinG = 0.0,
                    carbsG = 10.0,
                    fatG = 0.0,
                    servingGrams = 250.0,
                    packageGrams = 500.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        // The menu carries the full portion: its name plus its grams underneath.
        rule.onNodeWithTag("portionPresets").performClick()
        rule.onNodeWithTag("portionPreset-100.0").assertExists()
        rule.onNodeWithTag("portionPreset-250.0").assertExists()
        rule.onNodeWithTag("portionPreset-500.0").assertExists()
        rule.onNodeWithText("1 serving").assertExists()
        rule.onNodeWithText("1 package").assertExists()
        rule.onNodeWithText("250 g").assertExists()
        rule.onNodeWithText("500 g").assertExists()
        // Half a 500 g package is the serving: one option, not two.
        assertEquals(
            1,
            rule.onAllNodesWithTag("portionPreset-250.0").fetchSemanticsNodes().size,
        )
        rule.onNodeWithTag("portionPreset-250.0").performClick()
        rule.onNodeWithTag("portionGrams").assertTextContains("250")
        rule.onNodeWithContentDescription("Portion: 1 serving").assertExists()
    }

    @Test
    fun `preset options collapse when grams coincide`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Box",
                    kcal = 100.0,
                    proteinG = 1.0,
                    carbsG = 1.0,
                    fatG = 1.0,
                    basisGrams = 100.0,
                    packageGrams = 100.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithTag("portionPresets").performClick()
        assertEquals(
            1,
            rule.onAllNodesWithTag("portionPreset-100.0").fetchSemanticsNodes().size,
        )
        // Only half the package is a new option.
        assertEquals(
            1,
            rule.onAllNodesWithTag("portionPreset-50.0").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `a typed weight that matches no preset clears the selection`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Energy drink",
                    kcal = 45.0,
                    proteinG = 0.0,
                    carbsG = 10.0,
                    fatG = 0.0,
                    servingGrams = 250.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithContentDescription("Portion: 100 g").assertExists()
        rule.onNodeWithTag("portionGrams").performTextReplacement("180")
        // No preset is 180 g, so the selector says so instead of keeping a name.
        rule.onNodeWithContentDescription("Portion: Custom").assertExists()
    }

    @Test
    fun `secondary rows show their own units`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Label",
                    kcal = 100.0,
                    proteinG = 1.0,
                    carbsG = 1.0,
                    fatG = 1.0,
                    fiberG = 3.1,
                    sugarG = 2.0,
                    sodiumMg = 120.0,
                    caffeineMg = 8.7,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithText("3.1 g").assertExists()
        rule.onNodeWithText("2 g").assertExists()
        rule.onNodeWithText("120 mg").assertExists()
        rule.onNodeWithText("Caffeine").assertExists()
        rule.onNodeWithTag("portionCaffeine").assertTextContains("9 mg", substring = true)
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `portion draft survives recreation with the dialog open`() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Oats",
                    kcal = 100.0,
                    proteinG = 10.0,
                    carbsG = 20.0,
                    fatG = 5.0,
                    basisGrams = 100.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
                stateKey = "portion-recreation",
            )
        }

        rule.onNodeWithTag("portionGrams").performTextReplacement("68")
        rule.onNodeWithTag("portionCountPlus").performClick()
        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithTag("portionGrams").assertTextContains("68")
        rule.onNodeWithTag("portionCount").assertTextContains("2")
        rule.onNodeWithTag("portionTotalGrams").assertTextContains("136 g", substring = true)
        rule.onNodeWithTag("portionKcal").assertTextContains("136 kcal", substring = true)
        rule.onNodeWithTag("portionAdd").assertIsEnabled()
    }

    @Test
    fun `portion count multiplies the preview and hands back one portion and count`() {
        var added: Pair<Double, Int>? = null
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Onigiri",
                    kcal = 120.0,
                    proteinG = 4.0,
                    carbsG = 25.0,
                    fatG = 1.0,
                    basisGrams = 100.0,
                    servingGrams = 100.0,
                ),
                onDismiss = {},
                onAdd = { grams, count -> added = grams to count },
            )
        }

        rule.onNodeWithTag("portionTotalGrams").assertTextContains("100 g", substring = true)
        rule.onNodeWithTag("portionKcal").assertTextContains("120 kcal", substring = true)

        rule.onNodeWithTag("portionCountPlus").performClick()
        rule.onNodeWithTag("portionCount").assertTextContains("2")
        rule.onNodeWithTag("portionTotalGrams").assertTextContains("200 g", substring = true)
        rule.onNodeWithTag("portionKcal").assertTextContains("240 kcal", substring = true)
        rule.onNodeWithTag("portionMacro-protein").assertTextContains("8 g", substring = true)
        rule.onNodeWithTag("portionCountMinus").assertIsEnabled()

        // Changing the one-portion weight keeps the chosen count.
        rule.onNodeWithTag("portionPresets").performClick()
        rule.onNodeWithTag("portionPreset-100.0").performClick()
        rule.onNodeWithTag("portionCount").assertTextContains("2")
        rule.onNodeWithTag("portionTotalGrams").assertTextContains("200 g", substring = true)

        rule.onNodeWithTag("portionAdd").performClick()
        assertEquals(100.0 to 2, added)
    }

    @Test
    fun `portion count validates whole numbers in range and disables add`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Oats",
                    kcal = 100.0,
                    proteinG = 10.0,
                    carbsG = 20.0,
                    fatG = 5.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        for (input in listOf("", "0", "-1", "1.5", "100", "abc")) {
            rule.onNodeWithTag("portionCount").performTextReplacement(input)
            rule.onNodeWithTag("portionAdd").assertIsNotEnabled()
            assertTrue(
                "No error semantics for count '$input'",
                rule.onNodeWithTag("portionCount").fetchSemanticsNode()
                    .config.contains(SemanticsProperties.Error),
            )
        }

        rule.onNodeWithTag("portionCount").performTextReplacement("3")
        rule.onNodeWithTag("portionAdd").assertIsEnabled()
        rule.onNodeWithTag("portionTotalGrams").assertTextContains("300 g", substring = true)
        rule.onNodeWithTag("portionKcal").assertTextContains("300 kcal", substring = true)

        // A valid count still moves the preview while the grams field is invalid;
        // Add stays gated until both fields parse.
        rule.onNodeWithTag("portionGrams").performTextReplacement("")
        rule.onNodeWithTag("portionAdd").assertIsNotEnabled()
        rule.onNodeWithTag("portionTotalGrams").assertTextContains("300 g", substring = true)

        // Either stepper button re-seeds a valid count from an invalid draft.
        rule.onNodeWithTag("portionCount").performTextReplacement("100")
        rule.onNodeWithTag("portionCountPlus").assertIsEnabled().performClick()
        rule.onNodeWithTag("portionCount").assertTextContains("1")
        rule.onNodeWithTag("portionGrams").performTextReplacement("100")
        rule.onNodeWithTag("portionAdd").assertIsEnabled()
    }

    @Test
    fun `portion count stepper steps within its bounds`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Oats",
                    kcal = 100.0,
                    proteinG = 10.0,
                    carbsG = 20.0,
                    fatG = 5.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithTag("portionCountMinus").assertIsNotEnabled()
        rule.onNodeWithTag("portionCountPlus").assertIsEnabled().performClick()
        rule.onNodeWithTag("portionCount").assertTextContains("2")
        rule.onNodeWithTag("portionCountMinus").performClick()
        rule.onNodeWithTag("portionCount").assertTextContains("1")
        rule.onNodeWithTag("portionCountMinus").assertIsNotEnabled()

        rule.onNodeWithTag("portionCount").performTextReplacement(MAX_PORTION_COUNT.toString())
        rule.onNodeWithTag("portionCountPlus").assertIsNotEnabled()
        rule.onNodeWithTag("portionCountMinus").assertIsEnabled()
    }
}
