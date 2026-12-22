package app.frank.chatwidgets

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The day hero: compact vs wide macro layout, limit grid, water row and empty states. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NutritionHeroWidgetTest : BundledWidgetHarness() {

    @Test
    fun `nutrition hero renders calories and macros in the compact layout`() {
        setWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, NUTRITION_HERO_JSON)
        rule.onNodeWithText("Today's nutrition").assertExists()
        rule.onNodeWithText("1,600 2,200").assertExists()
        rule.onNodeWithText("148 160").assertExists()
        rule.onNodeWithText("175 220").assertExists()
        rule.onNodeWithText("58 70").assertExists()
        // The hero panel is clickable (tap-through navigation), so it merges its
        // descendants: layout testTags inside only exist in the unmerged tree.
        rule.onNodeWithTag("widget-hero-macros-row", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("widget-hero-macros-column", useUnmergedTree = true).assertDoesNotExist()
        // The limit grid/water row render directly (no expand toggle); the card
        // carries no controls of its own.
        rule.onNodeWithTag("widget-hero-nutrients", useUnmergedTree = true).assertExists()
        // The limit grid renders its values directly; the "of limit" captions were cut.
        rule.onNodeWithText("38.4", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `nutrition hero renders the remaining nutrients directly`() {
        setWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, NUTRITION_HERO_JSON)
        rule.onNodeWithTag("widget-hero-nutrients", useUnmergedTree = true).assertExists()
        // Values without the cut caption layer: sugar 38.4 g, caffeine 165 mg, fiber 21.8 g.
        rule.onNodeWithText("38.4").assertExists()
        rule.onNodeWithText("165").assertExists()
        rule.onNodeWithText("21.8").assertExists()
        rule.onNodeWithText("of 45 g", substring = true).assertDoesNotExist()
        rule.onNodeWithText("of 400 mg", substring = true).assertDoesNotExist()
        rule.onNodeWithText("of 30 g", substring = true).assertDoesNotExist()
        rule.onNodeWithText("2.1 2.5 L").assertExists()
    }

    @Test
    fun `nutrition hero switches to the stacked layout on wide windows`() {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                Box(Modifier.requiredWidth(640.dp)) {
                    // The wide/compact split is resolved once above the chat transcript
                    // and threaded down (no per-item BoxWithConstraints), so the test
                    // drives the flag directly instead of relying on a wide container.
                    BundledWidget(
                        BundledWidgetUris.NUTRITION_HERO_WIDGET_URI,
                        NUTRITION_HERO_JSON,
                        wide = true,
                    )
                }
            }
        }
        rule.onNodeWithTag("widget-hero-macros-column", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("widget-hero-macros-row", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("1,600 2,200").assertExists()
    }

    @Test
    fun `nutrition hero with nothing logged shows the empty state`() {
        setWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, NUTRITION_HERO_EMPTY_JSON)
        rule.onNodeWithText("Nothing logged yet for 10.07.2026").assertExists()
    }

    @Test
    fun `water-only hero drops the calorie strip instead of zero counters`() {
        // Empty ≠ Zero (DESIGN.md §6.1): water alone is not "0 of 2200 kcal".
        val waterOnlyHero = """
            {"date": "2026-07-10", "meal_count": 0, "water_entries": 2,
             "goals": {"calories": 2200, "water_ml": 2500},
             "totals": {"water_ml": 500}}
        """.trimIndent()
        setWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, waterOnlyHero)
        rule.onNodeWithText("Today's nutrition").assertExists()
        rule.onNodeWithTag("widget-hero-macros-row", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("widget-hero-macros-column", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `the goal-only water row prints litres like the logged row`() {
        val waterGoalOnly = """
            {"date": "2026-07-11", "meal_count": 1, "water_entries": 0,
             "goals": {"calories": 2200, "water_ml": 2500},
             "totals": {"calories": 500, "protein_g": 30}}
        """.trimIndent()
        setWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, waterGoalOnly)
        rule.onNodeWithText("Goal: 2.5 L").assertExists()
        // Never the raw millilitres the payload carries.
        rule.onNodeWithText("2500").assertDoesNotExist()
    }

    @Test
    fun `goal-free logged water stays visible on the hero`() {
        val waterOnlyHero = """
            {"date": "2026-07-10", "meal_count": 0, "water_entries": 2,
             "goals": null, "totals": {"water_ml": 500}}
        """.trimIndent()
        setWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, waterOnlyHero)
        rule.onNodeWithText("0.5 L").assertExists()
        rule.onNodeWithText("Nothing logged", substring = true).assertDoesNotExist()
    }

    @Test
    fun `macros-only hero with no set limits shows no nutrients block`() {
        // Without optional goals (fiber/sugar/caffeine/sodium/water) there is
        // nothing for the limit grid or water row to say: the card ends after
        // the calorie and macro figures instead of rendering empty rows.
        val macrosOnlyHero = """
            {"date": "${java.time.LocalDate.now()}", "meal_count": 1, "water_entries": 0,
             "goals": null, "totals": {"calories": 500, "protein_g": 30, "carbs_g": 50, "fat_g": 20}}
        """.trimIndent()
        setWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, macrosOnlyHero)
        rule.onNodeWithTag("widget-hero-nutrients", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Calories today", useUnmergedTree = true).assertExists()
    }
}
