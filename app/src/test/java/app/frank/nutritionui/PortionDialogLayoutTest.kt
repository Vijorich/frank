package app.frank.nutritionui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.FoodAmount
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Portion-dialog layout contracts: order and viewport fit on the 360dp phone,
 * no figure cut at 360/320dp, the photo plate, and the label's modifier.
 * Behaviour lives in [PortionDialogTest].
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class PortionDialogLayoutTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the preview fits the initial viewport and reads energy, macros, then secondary`() {
        // The regression this guards: the macro rows used to be tall enough that
        // the preview was clipped mid-row on a 360x640dp phone.
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Dolce pizza prosciutto",
                    brand = "Sodebo",
                    kcal = 410.0,
                    proteinG = 24.0,
                    carbsG = 54.0,
                    fatG = 10.0,
                    fiberG = 4.2,
                    sugarG = 4.0,
                    sodiumMg = 880.0,
                    basisGrams = 200.0,
                    servingGrams = 200.0,
                    packageGrams = 400.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        val body = rule.onNodeWithTag("portionDialog").fetchSemanticsNode().boundsInRoot
        val energy = rule.onNodeWithTag("portionKcal").fetchSemanticsNode().boundsInRoot
        val macroRow = rule.onNodeWithTag("portionMacro-fat").fetchSemanticsNode().boundsInRoot
        val secondary = rule.onNodeWithText("Fiber").fetchSemanticsNode().boundsInRoot

        // Order: what you get, then where the energy comes from, then the rest.
        assertTrue("energy must precede the macro row", energy.bottom <= macroRow.top)
        assertTrue("the macro row must precede the secondary block", macroRow.bottom <= secondary.top)
        // The whole macro row is inside the first viewport, so the user never
        // scrolls a dialog to see the data they are deciding on.
        assertTrue(
            "the macro row is clipped by the initial viewport: " +
                "row bottom ${macroRow.bottom}, viewport bottom ${body.bottom}",
            macroRow.bottom <= body.bottom,
        )
    }

    @Test
    fun `portion controls read selector, weight, count, then total`() {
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
                onAdd = { _, _ -> },
            )
        }

        val selector = rule.onNodeWithTag("portionPresets").fetchSemanticsNode().boundsInRoot
        val weight = rule.onNodeWithTag("portionGrams").fetchSemanticsNode().boundsInRoot
        val count = rule.onNodeWithTag("portionCount").fetchSemanticsNode().boundsInRoot
        val total = rule.onNodeWithTag("portionTotalGrams").fetchSemanticsNode().boundsInRoot
        assertTrue("weight must follow the selector", selector.bottom <= weight.top)
        assertTrue("count must follow the weight", weight.bottom <= count.top)
        assertTrue("total must follow the count", count.bottom <= total.top)
    }

    @Test
    fun `big values are never cut off at 360dp`() {
        assertBigValuesAreWhole()
    }

    @Test
    @Config(qualifiers = "w320dp-h600dp")
    fun `big values are never cut off at 320dp`() {
        assertBigValuesAreWhole()
    }

    /** The regression this guards: a shared stat cell used to cap values at one
     *  line and ellipsize, silently losing digits, and a mutilated row could push
     *  a figure outside the dialog. Every figure must be present and inside the
     *  body, clear of its label. Ellipsis itself is prevented by the row carrying
     *  no maxLines/overflow; the text semantics keep the whole string even when
     *  ellipsized, so a semantics test cannot assert it (the visual pack is the
     *  pixel evidence). */
    private fun assertBigValuesAreWhole() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Whey isolate",
                    brand = "Bulk",
                    kcal = 1272.0,
                    proteinG = 108.0,
                    carbsG = 120.0,
                    fatG = 40.0,
                    fiberG = 12.8,
                    sugarG = 24.0,
                    sodiumMg = 1760.0,
                    basisGrams = 100.0,
                    servingGrams = 30.0,
                    packageGrams = 900.0,
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        val body = rule.onNodeWithTag("portionDialog").fetchSemanticsNode().boundsInRoot
        val values = listOf("1272 kcal", "108 g", "120 g", "40 g", "12.8 g", "24 g", "1760 mg")
        for (value in values) {
            val bounds = rule.onNodeWithText(value, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue(
                "$value is cut off by the dialog: ${bounds.left}..${bounds.right} " +
                    "against ${body.left}..${body.right}",
                bounds.left >= body.left && bounds.right <= body.right,
            )
        }
        // The figure column never runs into the label or the energy split.
        val rows = listOf(
            "Protein" to "108 g",
            "Carbs" to "120 g",
            "Fat" to "40 g",
            "Fiber" to "12.8 g",
            "Sugar" to "24 g",
            "Sodium" to "1760 mg",
        )
        for ((label, value) in rows) {
            val labelBounds = rule.onNodeWithText(label, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val valueBounds = rule.onNodeWithText(value, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue(
                "$label and $value overlap: label ends ${labelBounds.right}, " +
                    "value starts ${valueBounds.left}",
                valueBounds.left >= labelBounds.right,
            )
        }
    }

    @Test
    fun `a product photo keeps its plate when the image cannot load`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Oats",
                    kcal = 100.0,
                    proteinG = 10.0,
                    carbsG = 20.0,
                    fatG = 5.0,
                    imageUrl = "not a url",
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        rule.onNodeWithTag("productImage").assertExists()
        rule.onNodeWithTag("portionDialog").assertExists()
    }

    @Test
    fun `portion rows keep the label's less-than modifier`() {
        rule.setContent {
            PortionDialog(
                facts = PortionFacts(
                    name = "Spread",
                    kcal = 100.0,
                    proteinG = 1.0,
                    carbsG = 1.0,
                    fatG = 1.0,
                    sodiumMg = 50.0,
                    modifiers = mapOf(FoodAmount.SODIUM to "<"),
                ),
                onDismiss = {},
                onAdd = { _, _ -> },
            )
        }

        // The figure is present, but it is visibly "less than", not exactly 50 mg.
        rule.onNodeWithText("<50 mg", substring = true).assertExists()
        // One compact source link, not a license paragraph in the dialog.
        rule.onNodeWithTag("portionSource").assertExists()
    }
}
