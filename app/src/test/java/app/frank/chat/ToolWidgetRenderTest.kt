package app.frank.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.App
import app.frank.chatwidgets.BundledWidgetUris
import app.frank.chatwidgets.WidgetNav
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ToolWidgetRenderTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `tool message with an unknown widget uri falls back to unavailable`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(
                    role = "tool",
                    toolName = "get_goal_progress",
                    text = "ok",
                    // Not a bundled URI: the unknown-URI note, not a card.
                    widgetUri = "ui://widget/not-a-widget",
                )
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("This widget isn't supported in this version of the app")
            .assertExists()
    }

    @Test
    fun `tool message with a bundled goal progress uri renders the real card`() {
        // The card reads the graph's live diary (the same path the transcript uses),
        // so that store is seeded with the payload's own numbers: the assertion holds
        // on the live path rather than on a private repo the renderer no longer sees.
        rule.waitUntil(timeoutMillis = 10_000) { App.graph.appStartup.dataReady.value }
        rule.runOnIdle {
            App.graph.nutritionRepo.setGoals { NutritionGoals(dailyCalories = 2200.0) }
            App.graph.nutritionRepo.logMeal(
                NutritionRepository.MealFields(
                    description = "Lunch",
                    mealType = "lunch",
                    calories = 1980.0,
                    proteinG = 148.0,
                    carbsG = 231.0,
                    fatG = 74.0,
                    fiberG = null,
                    sugarG = null,
                    caffeineMg = null,
                ),
                loggedAtIso = "2026-07-10T12:00:00Z",
                idempotencyKey = "",
            )
        }

        rule.setContent {
            MessageBubble(
                StoredMessage(
                    role = "tool",
                    toolName = "get_goal_progress",
                    text = "ok",
                    widgetUri = BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI,
                    structuredContent = """{"date":"2026-07-10","meal_count":5,"water_entries":6,"goals":{"calories":2200,"protein_g":160,"carbs_g":220,"fat_g":70},"totals":{"calories":1980,"protein_g":148,"carbs_g":231,"fat_g":74},"weight":{"current":78.4,"target":75,"unit":"kg","logged_on":"2026-07-09"}}""",
                ),
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("widget-goal-progress").assertExists()
        rule.onNodeWithText("Goal progress").assertExists()
        rule.onNodeWithText("1,980 2,200").assertExists()
        rule.onNodeWithText("This widget isn't supported in this version of the app")
            .assertDoesNotExist()
    }

    @Test
    fun `tool message without widget uri renders no widget slot`() {
        rule.setContent {
            MessageBubble(StoredMessage(role = "tool", toolName = "log_meal", text = "ok"))
        }
        rule.waitForIdle()
        assertTrue(
            rule.onAllNodesWithText("Widget: ", substring = true).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun `bundled widget renders natively without loading or retry`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(
                    role = "tool",
                    toolName = "log_meal",
                    text = "ok",
                    widgetUri = BundledWidgetUris.MEAL_LOGGED_WIDGET_URI,
                    structuredContent = """{"action":"logged","date":"2026-07-11","logged_meal":{"description":"Salad","meal_type":"lunch","calories":520},"has_goals":true,"goals":{"calories":2200,"protein_g":160,"carbs_g":220,"fat_g":70,"fiber_g":30,"sugar_g":45,"caffeine_mg":400,"water_ml":2500},"totals":{"calories":1600,"protein_g":125,"carbs_g":175,"fat_g":58,"fiber_g":21.8,"sugar_g":38.4,"caffeine_mg":165,"water_ml":1600}}""",
                )
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Meal logged").assertExists()
        rule.onNodeWithTag("widgetRetry").assertDoesNotExist()
    }

    @Test
    fun `meal logged card opens the diary from its padding`() {
        var opened: String? = null
        rule.setContent {
            MessageBubble(
                StoredMessage(
                    role = "tool",
                    toolName = "log_meal",
                    text = "ok",
                    widgetUri = BundledWidgetUris.MEAL_LOGGED_WIDGET_URI,
                    structuredContent = """{"action":"logged","date":"2026-07-11","logged_meal":{"description":"Salad","meal_type":"lunch","calories":520},"has_goals":true,"goals":{"calories":2200,"protein_g":160,"carbs_g":220,"fat_g":70,"fiber_g":30,"sugar_g":45,"caffeine_mg":400,"water_ml":2500},"totals":{"calories":1600,"protein_g":125,"carbs_g":175,"fat_g":58,"fiber_g":21.8,"sugar_g":38.4,"caffeine_mg":165,"water_ml":1600}}""",
                ),
                widgetNav = WidgetNav(openDiary = { opened = it }),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("widget-meal-logged").performTouchInput {
            click(Offset(center.x, 4f))
        }
        assertEquals("2026-07-11", opened)
    }

    @Test
    fun `share widget with a bad payload renders the invalid-data card instead of nothing`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(
                    role = "tool",
                    toolName = "export_all_data",
                    text = "ok",
                    widgetUri = BundledWidgetUris.SHARE_WIDGET_URI,
                    structuredContent = """{"name":"","path":""}""",
                )
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("This card's data didn't load. Ask the coach to refresh it.")
            .assertExists()
        rule.onNodeWithTag("widgetRetry").assertDoesNotExist()
    }

    @Test
    fun `share widget renders the backup card with a working share button`() {
        val dir = RuntimeEnvironment.getApplication().cacheDir
        val file = java.io.File(dir, "exports/frank-export.zip")
            .apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
        rule.setContent {
            MessageBubble(
                StoredMessage(
                    role = "tool",
                    toolName = "export_all_data",
                    text = "ok",
                    widgetUri = BundledWidgetUris.SHARE_WIDGET_URI,
                    structuredContent = """{"name":"frank-export.zip","path":"${
                        file.absolutePath.replace(
                            "\\",
                            "\\\\"
                        )
                    }"}""",
                )
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Backup ready").assertExists()
        rule.onNodeWithTag("widgetShareButton").assertExists()
        rule.onNodeWithTag("widgetRetry").assertDoesNotExist()
    }
}
