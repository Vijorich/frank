package app.frank.chatwidgets

import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The meal-logged confirmation card, singular and batch. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MealLoggedWidgetTest : BundledWidgetHarness() {

    @Test
    fun `meal logged renders the header and the added kcal`() {
        setWidget(BundledWidgetUris.MEAL_LOGGED_WIDGET_URI, MEAL_LOGGED_JSON)
        rule.onNodeWithText("Meal logged").assertExists()
        rule.onNodeWithText("Grilled chicken salad · lunch").assertExists()
        rule.onNodeWithText("+520 kcal").assertExists()
        // The confirmation is event-scoped; the day strip lives on the summary and hero
        // widgets, not on every logged-meal card.
        rule.onNodeWithText("Calories today").assertDoesNotExist()
        rule.onNodeWithText("Alcohol").assertDoesNotExist()
    }

    @Test
    fun `meal logged without goals still shows the added kcal`() {
        setWidget(BundledWidgetUris.MEAL_LOGGED_WIDGET_URI, MEAL_LOGGED_NO_GOALS_JSON)
        rule.onNodeWithText("Meal logged").assertExists()
        rule.onNodeWithText("Grilled chicken salad · lunch").assertExists()
        rule.onNodeWithText("+520 kcal").assertExists()
        rule.onNodeWithText("No goal set").assertDoesNotExist()
    }

    @Test
    fun `meal logged batch payload renders the plural header and added kcal`() {
        setWidget(BundledWidgetUris.MEAL_LOGGED_WIDGET_URI, MEALS_LOGGED_BATCH_JSON)
        rule.onNodeWithText("6 meals logged").assertExists()
        rule.onNodeWithText("+1,850 kcal").assertExists()
        rule.onNodeWithText("Calories today").assertDoesNotExist()
    }

    @Test
    fun `meal logged with logged_count one keeps the singular header`() {
        setWidget(BundledWidgetUris.MEAL_LOGGED_WIDGET_URI, MEALS_LOGGED_SINGLE_COUNT_JSON)
        rule.onNodeWithText("Meal logged").assertExists()
        rule.onNodeWithText("6 meals logged").assertDoesNotExist()
    }
}
