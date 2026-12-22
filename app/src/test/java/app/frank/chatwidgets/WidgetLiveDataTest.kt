package app.frank.chatwidgets

import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.Meal
import app.frank.nutrition.WeightEntry
import app.frank.widgetpayload.WidgetGoals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The live-store card path: a card carrying `live` state recomputes from the
 * store instead of trusting the payload snapshot, and matches the frozen card
 * where both carry the same values.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WidgetLiveDataTest : BundledWidgetHarness() {

    @Test
    fun `live day card replaces a stale payload with current store totals`() {
        val today = LocalDate.now()
        val live = LiveNutrition(
            meals = listOf(
                Meal(
                    id = "m1",
                    description = "Live lunch",
                    mealType = "lunch",
                    calories = 1234.0,
                    proteinG = 10.0,
                    loggedAtIso = today.atTime(12, 0).atZone(ZoneOffset.UTC)
                        .toInstant().toString(),
                ),
            ),
            water = emptyList(),
            goals = WidgetGoals(calories = 2200.0, proteinG = 160.0),
            zone = ZoneOffset.UTC,
        )
        val stale = """
            {"date": "${today}", "meal_count": 9, "water_entries": 0,
             "goals": {"calories": 2200, "protein_g": 160},
             "totals": {"calories": 999, "protein_g": 99}}
        """.trimIndent()

        setLiveWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, stale, live)

        rule.onNodeWithText("1,234 2,200").assertExists()
        rule.onNodeWithText("10 160").assertExists()
        rule.onNodeWithText("999 2,200").assertDoesNotExist()
    }

    @Test
    fun `live historical day card updates the payload date`() {
        val date = "2026-07-10"
        val live = LiveNutrition(
            meals = listOf(
                Meal(
                    id = "m2",
                    description = "Historical lunch",
                    mealType = "lunch",
                    calories = 900.0,
                    loggedAtIso = "$date" + "T12:00:00Z",
                ),
            ),
            water = emptyList(),
            goals = WidgetGoals(calories = 2200.0),
            zone = ZoneOffset.UTC,
        )

        setLiveWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_JSON, live)

        rule.onNodeWithText("900 2,200").assertExists()
        rule.onNodeWithText("1,980 2,200").assertDoesNotExist()
    }

    @Test
    fun `frozen payload keeps a fractional calorie goal instead of truncating it`() {
        // goalsPayload used to floor the double goal, so a stored card showed 2,200
        // while the same goal rendered 2,201 from the live store.
        val fractionalGoal = """
            {"date": "2026-07-11", "meal_count": 1, "water_entries": 0,
             "goals": {"calories": 2200.7},
             "totals": {"calories": 1600}}
        """.trimIndent()

        setWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, fractionalGoal)

        rule.onNodeWithText("1,600 2,201").assertExists()
        rule.onNodeWithText("1,600 2,200").assertDoesNotExist()
    }

    @Test
    fun `live store renders a fractional calorie goal exactly like the frozen payload`() {
        val live = LiveNutrition(
            meals = listOf(
                Meal(
                    id = "m3",
                    description = "Live lunch",
                    mealType = "lunch",
                    calories = 1600.0,
                    loggedAtIso = "2026-07-11T12:00:00Z",
                ),
            ),
            water = emptyList(),
            goals = WidgetGoals(calories = 2200.7),
            zone = ZoneOffset.UTC,
        )

        setLiveWidget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI, NUTRITION_HERO_JSON, live)

        rule.onNodeWithText("1,600 2,201").assertExists()
        rule.onNodeWithText("1,600 2,200").assertDoesNotExist()
    }

    @Test
    fun `live goal progress weight row follows the stored weigh-in`() {
        val live = LiveNutrition(
            meals = emptyList(),
            water = emptyList(),
            goals = WidgetGoals(calories = 2200.0),
            zone = ZoneOffset.UTC,
            weights = listOf(
                WeightEntry(id = "w1", weightG = 74_000.0, loggedAtIso = "2026-07-10T08:00:00Z"),
            ),
            weightTargetG = 75_000.0,
            weightUnit = "kg",
        )

        setLiveWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_JSON, live)

        rule.onNodeWithText("74.0 75.0 kg").assertExists()
        // The payload's coach-turn weight snapshot no longer drives the row, and the
        // derived caption layer is gone with it.
        rule.onNodeWithText("1 kg to gain · last logged 10.07.2026").assertDoesNotExist()
        rule.onNodeWithText("78.4 75.0 kg").assertDoesNotExist()
        rule.onNodeWithText("3.4 kg to lose · last logged 09.07.2026").assertDoesNotExist()
    }

    @Test
    fun `live weight row prints the store's weight precision`() {
        val live = LiveNutrition(
            meals = emptyList(),
            water = emptyList(),
            goals = WidgetGoals(calories = 2200.0),
            zone = ZoneOffset.UTC,
            weights = listOf(
                WeightEntry(id = "w1", weightG = 74_000.0, loggedAtIso = "2026-07-10T08:00:00Z"),
            ),
            weightTargetG = 75_000.0,
            weightUnit = "kg",
            weightPrecision = 0.05,
        )

        setLiveWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_JSON, live)

        // The 0.05 kg setting keeps two decimals with trailing zeros, matching the
        // weight section for the same readings.
        rule.onNodeWithText("74.00 75.00 kg").assertExists()
    }
}
