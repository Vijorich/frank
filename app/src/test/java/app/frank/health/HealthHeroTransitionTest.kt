package app.frank.health

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcherOwner
import app.frank.App
import app.frank.MainActivity
import app.frank.awaitDisplayedText
import app.frank.awaitTag
import app.frank.nutrition.NutritionRepository
import app.frank.onboarding.OnboardingPrefs
import app.frank.scrollPastSuiteBar
import app.frank.todayNoonIso
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The energy hero across the Health to Diary navigation (C10). The element's
 * in-flight interpolation rides the shared layer, which semantics cannot see, so
 * the mid-flight pin here is composition-level (both ends present while the
 * transition runs) and the pixel-level carry evidence lives in the
 * NavTransitionsVisualReview frame set.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HealthHeroTransitionTest {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun waitForStores() {
        rule.waitUntil(timeoutMillis = 10_000) { App.graph.appStartup.dataReady.value }
    }

    @Test
    fun `hero carries from the hub into the diary and settles on today's panel`() {
        rule.runOnIdle { App.graph.nutritionRepo.setGoals { it.copy(dailyCalories = 2000.0) } }
        rule.awaitDisplayedText("Health")
        rule.awaitTag("health-hero")

        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("health-hero").performClick()
        rule.mainClock.advanceTimeBy(225)
        // Mid flight: both ends of the pair compose while the 450 ms transition
        // runs; a snap would have removed the hub end after one frame.
        rule.onNodeWithTag("health-hero").assertExists()
        rule.onNodeWithTag("dashboard-energy-panel").assertExists()

        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("dashboard-energy-panel").assertIsDisplayed()
        rule.onNodeWithTag("health-hero").assertDoesNotExist()
    }

    @Test
    fun `hero carry keeps both ring ends settled instead of replaying entry`() {
        rule.runOnIdle {
            App.graph.nutritionRepo.setGoals { it.copy(dailyCalories = 2000.0) }
            App.graph.nutritionRepo.logMeal(
                NutritionRepository.MealFields(
                    description = "Oatmeal",
                    mealType = "lunch",
                    calories = 1000.0,
                    proteinG = 50.0,
                    carbsG = 120.0,
                    fatG = 35.0,
                    fiberG = null,
                    sugarG = null,
                    caffeineMg = null,
                ),
                todayNoonIso(),
                idempotencyKey = "hero-settled",
            )
        }
        rule.awaitDisplayedText("Health")
        rule.awaitTag("health-hero")
        rule.waitUntil(timeoutMillis = 5_000) { ringProgresses().isNotEmpty() }
        ringProgresses().forEach { progress ->
            assertEquals("hub hero must start settled", 0.5f, progress, 0.02f)
        }

        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("health-hero").performClick()
            rule.mainClock.advanceTimeBy(225)
            val midFlight = ringProgresses()
            assertTrue("both shared-hero ends must be present mid-flight", midFlight.isNotEmpty())
            midFlight.forEach { progress ->
                assertEquals(
                    "shared-element carry must not restart the ring from zero",
                    0.5f,
                    progress,
                    0.02f,
                )
            }
            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    private fun ringProgresses(): List<Float> =
        rule.onAllNodesWithContentDescription("1000 of 2000 kcal", useUnmergedTree = true)
            .fetchSemanticsNodes()
            .mapNotNull { node ->
                val range = runCatching {
                    node.config[SemanticsProperties.ProgressBarRangeInfo]
                }.getOrNull() ?: node.children.firstNotNullOfOrNull { child ->
                    runCatching { child.config[SemanticsProperties.ProgressBarRangeInfo] }
                        .getOrNull()
                }
                range?.current
            }

    @Test
    fun `back from the diary reverses the hero pair`() {
        rule.runOnIdle { App.graph.nutritionRepo.setGoals { it.copy(dailyCalories = 2000.0) } }
        rule.awaitDisplayedText("Health")
        rule.onNodeWithTag("health-hero").performClick()
        rule.awaitTag("dashboard-energy-panel")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()

        // Commit a real gesture back (the plan's predictive reverse), pausing the
        // clock only around the commit so the pop's 450 ms window is observable.
        val input = DirectNavigationEventInput()
        val owner = rule.activity as NavigationEventDispatcherOwner
        rule.runOnIdle { owner.navigationEventDispatcher.addInput(input) }
        rule.runOnIdle {
            input.backStarted(
                androidx.navigationevent.NavigationEvent(
                    progress = 0f,
                    swipeEdge = androidx.navigationevent.NavigationEvent.EDGE_LEFT,
                )
            )
            input.backProgressed(
                androidx.navigationevent.NavigationEvent(
                    progress = 0.5f,
                    swipeEdge = androidx.navigationevent.NavigationEvent.EDGE_LEFT,
                )
            )
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { input.backCompleted() }
        rule.mainClock.advanceTimeBy(225)
        rule.onNodeWithTag("dashboard-energy-panel").assertExists()
        rule.onNodeWithTag("health-hero").assertExists()

        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("health-hero").assertIsDisplayed()
        rule.onNodeWithTag("dashboard-energy-panel").assertDoesNotExist()
    }

    @Test
    fun `opening the diary without a hero pair still navigates plainly`() {
        // No goals, nothing logged: neither end exists, so the forward transition
        // runs unmatched and the diary opens without its panel.
        rule.awaitDisplayedText("Health")
        rule.onNodeWithTag("health-analytics-row").performScrollTo()
        // The root scrolls under the overlay bar: lift the row clear before the tap.
        rule.scrollPastSuiteBar()
        rule.onNodeWithTag("health-analytics-row").performClick()
        rule.awaitDisplayedText("Analytics")
        rule.onNodeWithTag("analyticsOpenDiary").performClick()
        rule.awaitDisplayedText("Diary")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithTag("dashboard-energy-panel").assertDoesNotExist()
        rule.onNodeWithTag("health-hero").assertDoesNotExist()
    }
}
