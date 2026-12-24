package app.frank.visual

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import app.frank.nutritionui.PortionDialog
import app.frank.nutritionui.PortionFacts
import app.frank.settings.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Visual review for the redesigned portion dialog: the per-100 g product, the
 * serving-based product with caffeine, a partial record, dark theme, the Russian
 * locale, a narrow window and a 2.0 font scale. Opt-in like the rest of the pack
 * (see [VisualReviewGate]); the PNGs land in `app/build/visual-review/`.
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class PortionDialogVisualReview {

    @get:Rule
    val rule = createComposeRule()

    private val oats = PortionFacts(
        name = "Oat flakes",
        brand = "Myllyn Paras",
        kcal = 370.0,
        proteinG = 13.0,
        carbsG = 60.0,
        fatG = 7.0,
        fiberG = 10.0,
        sugarG = 1.0,
        sodiumMg = 5.0,
        basisGrams = 100.0,
        servingGrams = 40.0,
        packageGrams = 500.0,
    )

    private val cola = PortionFacts(
        name = "Cola",
        brand = "Publix",
        kcal = 20.4,
        proteinG = 0.0,
        carbsG = 5.1,
        fatG = 0.0,
        caffeineMg = 8.7,
        basisGrams = 236.588,
        servingGrams = 236.588,
        packageGrams = 2_000.0,
    )

    private val partial = PortionFacts(
        name = "Granola bar",
        brand = "Nature Valley",
        kcal = 190.0,
        proteinG = 4.0,
        carbsG = 29.0,
        fatG = null,
        fiberG = 2.0,
        sugarG = 11.0,
        basisGrams = 40.0,
        servingGrams = 40.0,
    )

    private val noEnergy = PortionFacts(
        name = "Market olives",
        brand = null,
        kcal = null,
        proteinG = 1.0,
        carbsG = 6.0,
        fatG = 15.0,
        basisGrams = 100.0,
    )

    /** A product whose figures are long enough to have been ellipsized by the
     *  former stat grid and macro cells: no value may lose a digit. */
    private val bigValues = PortionFacts(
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
    )

    private fun setDialog(
        facts: PortionFacts,
        mode: ThemeMode = ThemeMode.LIGHT,
    ) {
        rule.setContent {
            ReviewChrome(mode = mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    PortionDialog(
                        facts = facts,
                        onDismiss = {},
                        onAdd = { _, _ -> },
                        stateKey = "portion-review",
                    )
                }
            }
        }
    }

    @Test
    fun `per 100 g product`() {
        setDialog(oats)
        rule.snap("portion_per_100g")
    }

    @Test
    fun `product photo plate`() {
        // A deliberately unloadable URL still reserves the real photo surface,
        // so this capture checks the layout without a network request.
        setDialog(oats.copy(imageUrl = "not a url"))
        rule.snap("portion_photo_plate")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp")
    fun `phone window the dialog has to fit`() {
        // The window the redesign is measured against: the preview used to be
        // clipped mid macro row here, so this capture is the acceptance shot.
        setDialog(oats)
        rule.snap("portion_360")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp")
    fun `two portions on a phone window`() {
        setDialog(oats)
        rule.onNodeWithTag("portionCountPlus").performClick()
        rule.snap("portion_two_portions_360")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp")
    fun `big values on a phone window`() {
        setDialog(bigValues)
        rule.snap("portion_big_values")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h600dp")
    fun `big values on a narrow window`() {
        setDialog(bigValues)
        rule.snap("portion_big_values_320")
    }

    @Test
    fun `typed portion rescales the preview`() {
        setDialog(oats)
        rule.onNodeWithTag("portionGrams").performTextReplacement("50")
        rule.snap("portion_per_100g_typed_50")
    }

    @Test
    fun `serving based product with caffeine`() {
        setDialog(cola)
        rule.snap("portion_serving_caffeine")
    }

    @Test
    fun `partial record without fat`() {
        setDialog(partial)
        rule.snap("portion_partial_fat_missing")
    }

    @Test
    fun `record without energy`() {
        setDialog(noEnergy)
        rule.snap("portion_no_energy")
    }

    @Test
    fun `dark theme`() {
        setDialog(oats, mode = ThemeMode.DARK)
        rule.snap("portion_dark")
    }

    @Test
    @Config(sdk = [34], qualifiers = "ru-rRU-w412dp-h892dp")
    fun `russian locale`() {
        setDialog(oats)
        rule.snap("portion_ru")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h600dp")
    fun `narrow window`() {
        setDialog(oats)
        rule.snap("portion_narrow_320")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h600dp")
    fun `font scale 2`() {
        // Compose's dialog window re-provides LocalDensity from the window's own
        // resources, so a composition-local override never reaches it. Mutating
        // the application configuration before the dialog composes is the only
        // way to exercise the real 2.0 font scale here.
        val resources = reviewContext().resources
        val config = resources.configuration
        val previous = config.fontScale
        config.fontScale = 2f
        @Suppress("DEPRECATION")
        resources.updateConfiguration(config, resources.displayMetrics)
        try {
            setDialog(oats)
            // The dialog grants focus to the only text field, and Compose scrolls
            // it into view; at 2.0 that scroll hides the per-basis line. Scroll
            // the body back so the capture shows the dialog's real top.
            rule.onNodeWithTag("portionDialog")
                .performScrollToNode(hasTestTag("portionPresets"))
            rule.snap("portion_font_scale_2")
            // Second shot of the same window, scrolled to the nutrient rows: the
            // evidence that a figure wraps instead of truncating at 200%.
            rule.onNodeWithTag("portionDialog")
                .performScrollToNode(hasText("Fiber", substring = true))
            rule.snap("portion_font_scale_2_rows")
        } finally {
            config.fontScale = previous
            @Suppress("DEPRECATION")
            resources.updateConfiguration(config, resources.displayMetrics)
        }
    }
}
