package app.frank.nutritionui

import app.frank.todayNoonIso
import app.frank.ui.Dimens

import android.content.Context
import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.MealItemInput
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.nutrition.diaryDayKey
import app.frank.nutrition.todayInTz
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class NutritionScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun repo(): NutritionRepository =
        // Water tracking on: this suite exercises the water row and dialog, which
        // are tracking-off-hidden surfaces.
        TestRepos.nutrition()
            .apply { updateSettings { it.copy(waterTrackingEnabled = true) } }

    private fun setScreen(
        repo: NutritionRepository,
        initialDate: String? = null,
        onOpenDiarySearch: () -> Unit = {},
    ) {
        rule.setContent {
            NutritionScreen(
                onBack = {},
                initialDate = initialDate,
                onOpenDiarySearch = onOpenDiarySearch,
                deps = NutritionScreenDeps(repo),
            )
        }
    }

    private fun mealFields(
        description: String,
        calories: Double? = null,
        proteinG: Double? = null,
        carbsG: Double? = null,
    ) = NutritionRepository.MealFields(
        description = description,
        mealType = "lunch",
        calories = calories,
        proteinG = proteinG,
        carbsG = carbsG,
        fatG = null,
        fiberG = null,
        sugarG = null,
        caffeineMg = null,
        notes = null,
    )

    private fun state(text: String) = SemanticsMatcher.expectValue(
        SemanticsProperties.StateDescription,
        text,
    )

    private fun calorieRingContains(color: Int): Boolean {
        val bitmap = rule.onNodeWithContentDescription("2400 of 2000 kcal")
            .captureToImage()
            .asAndroidBitmap()
        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                if (bitmap.getPixel(x, y) == color) return true
            }
        }
        return false
    }

    private fun openBreakdownFor(metricLabel: String) {
        rule.onNodeWithText(metricLabel).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("$metricLabel breakdown").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `search icon opens the diary search`() {
        var opened = 0
        setScreen(repo(), onOpenDiarySearch = { opened += 1 })
        rule.onNodeWithContentDescription("Search the diary").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `pushed diary uses a compact app bar and keeps back and search`() {
        val repo = repo()
        var expectedHeight = 0f
        rule.setContent {
            expectedHeight = with(LocalDensity.current) {
                TopAppBarDefaults.TopAppBarExpandedHeight.toPx() +
                    TopAppBarDefaults.windowInsets.getTop(this)
            }
            NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo))
        }

        val appBar = rule.onNodeWithTag("diaryTopAppBar").fetchSemanticsNode()
        assertEquals(expectedHeight, appBar.boundsInRoot.height, 1f)
        rule.onNodeWithContentDescription("Back").assertExists()
        rule.onNodeWithContentDescription("Search the diary").assertExists()
    }

    @Test
    fun `diary app bar stays pinned while the day scrolls`() {
        val repo = repo()
        val now = todayNoonIso()
        repeat(8) { index ->
            repo.logMeal(mealFields("Meal $index", calories = 100.0), now, idempotencyKey = "")
        }
        var expectedHeight = 0f
        rule.setContent {
            expectedHeight = with(LocalDensity.current) {
                TopAppBarDefaults.TopAppBarExpandedHeight.toPx() +
                    TopAppBarDefaults.windowInsets.getTop(this)
            }
            NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo))
        }
        rule.waitForIdle()

        fun scrollOffset(): Float = rule.onNodeWithTag("diary-list")
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val before = scrollOffset()
        rule.onNodeWithTag("diary-list").performTouchInput { swipeUp() }
        rule.waitForIdle()
        val after = scrollOffset()
        assertTrue("the day did not scroll: $before -> $after", after > before)

        val appBar = rule.onNodeWithTag("diaryTopAppBar").fetchSemanticsNode()
        assertEquals(expectedHeight, appBar.boundsInRoot.height, 1f)
    }

    @Test
    fun `the date band is the header's second line, flush under the bar`() {
        val repo = repo()
        setScreen(repo)

        var expectedBandHeight = 0f
        rule.runOnIdle {
            expectedBandHeight = with(rule.density) {
                // The 48dp interactive row plus the one gap below it; no padding above,
                // because the bar's own 48dp-in-64dp box already leaves its base gap.
                (48.dp + Dimens.space8).toPx()
            }
        }

        val appBar = rule.onNodeWithTag("diaryTopAppBar").fetchSemanticsNode()
        val band = rule.onNodeWithTag("diaryDateBand").fetchSemanticsNode()
        assertEquals(appBar.boundsInRoot.bottom, band.boundsInRoot.top, 1f)
        assertEquals(expectedBandHeight, band.boundsInRoot.height, 1f)
    }

    @Test
    fun `initial date is selected in the diary`() {
        val repo = repo()
        repo.updateSettings { it.copy(dateFormat = "iso") }
        val date = LocalDate.now(repo.zone()).minusDays(3).toString()
        setScreen(repo, initialDate = date)
        rule.onNodeWithText(date).assertExists()
    }

    @Test
    fun `chevrons move the diary date through the pager`() {
        val repo = repo()
        repo.updateSettings { it.copy(dateFormat = "iso") }
        val today = LocalDate.now(repo.zone())
        val yesterday = today.minusDays(1)
        setScreen(repo, initialDate = yesterday.toString())

        rule.onNodeWithContentDescription("Next day").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText(today.toString()).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Next day").assertIsNotEnabled()

        rule.onNodeWithContentDescription("Previous day").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText(yesterday.toString()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `diary hero value is one unmerged talkback target`() {
        val repo = repo()
        repo.setGoals { it.copy(dailyCalories = 2000.0) }
        repo.logMeal(mealFields("Oatmeal", calories = 100.0), todayNoonIso(), idempotencyKey = "")
        setScreen(repo)
        rule.waitForIdle()

        // The Diary panel is not clickable and merges nothing above the hero:
        // the full value must ride the odometer's own semantics node — the SAME
        // unmerged node owns the description and the raw value (a resurrected
        // wrapper Box would fail this), and no orphan bare-number node exists.
        rule.onNodeWithContentDescription("100 kcal", useUnmergedTree = true)
            .assertTextEquals("100")
        rule.onAllNodesWithText("100", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `logged day without a goal rolls the hero figure as one talkback target`() {
        val repo = repo()
        repo.logMeal(mealFields("Oatmeal", calories = 120.0), todayNoonIso(), idempotencyKey = "")
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithContentDescription("120 kcal", useUnmergedTree = true)
            .assertTextEquals("120")
        rule.onAllNodesWithText("120", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `empty day with goals shows targets instead of zeros`() {
        val repo = repo()
        repo.setGoals {
            it.copy(
                dailyCalories = 2200.0,
                dailyProteinG = 120.0,
                dailyCarbsG = 250.0,
                dailyFatG = 70.0,
                dailyFiberG = 25.0,
                dailyWaterMl = 2000,
            )
        }
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithTag("dashboard-energy-panel").assertExists()
        // The unit sits inline after the figure, one text node, like the logged
        // day's "2504 kcal" caption and the macro cells' "120 g".
        rule.onNodeWithText("2200 kcal").assertExists()
        rule.onNodeWithText("Goal for today").assertExists()
        rule.onNodeWithText("120 g").assertExists()
        rule.onNodeWithText("250 g").assertExists()
        rule.onNodeWithText("70 g").assertExists()
        rule.onAllNodesWithText("daily goal").assertCountEquals(0)
        rule.onNodeWithText("0%").assertDoesNotExist()
        rule.onNodeWithText("25 g").assertDoesNotExist()
        rule.onNodeWithText("2000 ml").assertDoesNotExist()
        rule.onNodeWithTag("dashboard-secondary").assertExists()
        rule.onNodeWithText("Goal 25 g").assertExists()
        // Today always keeps the water row, records or not: it is the daily action.
        rule.onNodeWithText("Goal 2000 ml").assertExists()
        // The "Goal for today" hero fills the empty day; no second empty block below it.
        rule.onNodeWithText("No meals logged").assertDoesNotExist()
    }

    @Test
    fun `empty day with only macro goals hides the empty state too`() {
        val repo = repo()
        repo.setGoals {
            it.copy(
                dailyProteinG = 120.0,
                dailyCarbsG = 250.0,
                dailyFatG = 70.0,
            )
        }
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithTag("dashboard-energy-panel").assertExists()
        rule.onNodeWithText("120 g").assertExists()
        rule.onNodeWithText("No meals logged").assertDoesNotExist()
        rule.onNodeWithTag("diaryAddMealFab").assertExists()
    }

    @Test
    fun `empty day with only a secondary goal hides the empty state too`() {
        val repo = repo()
        repo.setGoals { it.copy(dailyFiberG = 25.0) }
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithText("Goal 25 g").assertExists()
        rule.onNodeWithText("No meals logged").assertDoesNotExist()
    }

    @Test
    fun `zero floor fiber goal keeps the empty state`() {
        val repo = repo()
        repo.setGoals { it.copy(dailyFiberG = 0.0) }
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithText("No meals logged").assertExists()
    }

    @Test
    fun `logged day shows the value bare and the goal with its unit below`() {
        val repo = repo()
        repo.setGoals { it.copy(dailyCalories = 2504.0) }
        repo.logMeal(mealFields("Oatmeal", calories = 1210.0), todayNoonIso(), idempotencyKey = "")
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithText("1210").assertExists()
        rule.onNodeWithText("2504 kcal").assertExists()
        rule.onNodeWithText("kcal").assertDoesNotExist()
    }

    @Test
    fun `calorie ring follows the default hard ceiling and an explicit opt out`() {
        val repo = repo()
        repo.setGoals { it.copy(dailyCalories = 2000.0) }
        repo.logMeal(mealFields("Dinner", calories = 2400.0), todayNoonIso(), idempotencyKey = "")
        rule.setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    error = Color.Red,
                    onSurface = Color.Black,
                ),
            ) {
                NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo))
            }
        }
        rule.waitForIdle()

        rule.waitUntil(timeoutMillis = 5_000) { calorieRingContains(android.graphics.Color.RED) }
        rule.onNode(state("Over the daily calorie goal")).assertExists()

        rule.runOnIdle {
            repo.setGoals { it.copy(hardCeilings = emptyList()) }
        }
        rule.waitUntil(timeoutMillis = 5_000) { !calorieRingContains(android.graphics.Color.RED) }
        rule.onNode(state("Over the daily calorie goal")).assertDoesNotExist()
    }

    @Test
    fun `zero sugar ceiling accepts the goal and any positive record exceeds it`() {
        val repo = repo()
        repo.setGoals {
            it.copy(dailySugarG = 0.0, hardCeilings = listOf(GoalLimit.SUGAR))
        }
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Sweet",
                mealType = "snack",
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = 1.0,
                caffeineMg = null,
                notes = null,
            ),
            todayNoonIso(),
            idempotencyKey = "",
        )
        setScreen(repo)

        rule.onNodeWithText("1").assertExists()
        rule.onNodeWithText("0 g").assertExists()
        rule.onNode(state("Over the limit")).assertExists()
    }

    @Test
    fun `sugar reads as a limit on an empty day without the excess highlight`() {
        val repo = repo()
        repo.setGoals { it.copy(dailySugarG = 25.0, hardCeilings = emptyList()) }
        setScreen(repo)

        // The goal-only row says how the goal is read, not what is left of it.
        rule.onNodeWithText("Up to 25 g").assertExists()
        rule.onNode(state("Over the limit")).assertDoesNotExist()
    }

    @Test
    fun `sugar over its limit is not announced while the highlight is off`() {
        val repo = repo()
        repo.setGoals { it.copy(dailySugarG = 25.0, hardCeilings = emptyList()) }
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Sweet",
                mealType = "snack",
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = 30.0,
                caffeineMg = null,
                notes = null,
            ),
            todayNoonIso(),
            idempotencyKey = "",
        )
        setScreen(repo)

        // The figure still reads against the limit, but nothing claims a breach.
        rule.onNodeWithText("30").assertExists()
        rule.onNodeWithText("25 g").assertExists()
        rule.onNode(state("Over the limit")).assertDoesNotExist()
    }

    @Test
    fun `minimum equality is met while ceiling equality is not exceeded`() {
        val repo = repo()
        repo.setGoals {
            it.copy(
                dailyProteinG = 100.0,
                dailyFiberG = 25.0,
                dailyWaterMl = 2000,
                dailySugarG = 25.0,
                hardCeilings = listOf(GoalLimit.SUGAR),
            )
        }
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Exact targets",
                mealType = "lunch",
                calories = null,
                proteinG = 100.0,
                carbsG = null,
                fatG = null,
                fiberG = 25.0,
                sugarG = 25.0,
                caffeineMg = null,
                notes = null,
            ),
            todayNoonIso(),
            idempotencyKey = "",
        )
        repo.logWater(2000, todayNoonIso(), "")
        setScreen(repo)

        rule.onAllNodes(state("Goal met")).assertCountEquals(3)
        rule.onNode(state("Over the limit")).assertDoesNotExist()
    }

    @Test
    fun `a drag on a day that fits the viewport keeps the FAB and app bar still`() {
        val repo = repo()
        val date = LocalDate.now(repo.zone()).minusDays(1).toString()
        setScreen(repo, initialDate = date)
        rule.waitForIdle()

        fun fabWidth(): Float =
            rule.onNodeWithTag("diaryAddMealFab").fetchSemanticsNode().boundsInRoot.width
        fun barPixel(): Int {
            val shot = rule.onNodeWithTag("diaryTopAppBar").captureToImage().asAndroidBitmap()
            return shot.getPixel(shot.width / 2, shot.height - 4)
        }
        val fabBefore = fabWidth()
        val barBefore = barPixel()

        // The empty past day fits the viewport: the list dispatches the drag but
        // consumes nothing. Neither the FAB nor the app bar may react to it.
        rule.onNodeWithTag("diary-list").performTouchInput { swipeUp() }
        rule.waitForIdle()

        assertEquals(
            "a drag the list cannot consume must not collapse the FAB",
            fabBefore,
            fabWidth(),
            0.5f,
        )
        assertEquals(
            "a drag the list cannot consume must not change the app bar colour",
            barBefore,
            barPixel(),
        )
    }

    @Test
    fun `a scrollable day collapses the FAB on a real scroll`() {
        val repo = repo()
        val now = todayNoonIso()
        repeat(8) { index ->
            repo.logMeal(mealFields("Meal $index", calories = 100.0), now, idempotencyKey = "")
        }
        setScreen(repo)
        rule.waitForIdle()
        fun fabWidth(): Float =
            rule.onNodeWithTag("diaryAddMealFab").fetchSemanticsNode().boundsInRoot.width
        val before = fabWidth()

        rule.onNodeWithTag("diary-list").performTouchInput { swipeUp() }
        rule.waitForIdle()

        assertTrue(
            "a real scroll must collapse the extended FAB (before=$before after=${fabWidth()})",
            fabWidth() < before - 1f,
        )
    }

    @Test
    fun `empty past day shows no goal hero and says there are no records`() {
        val repo = repo()
        repo.setGoals {
            it.copy(
                dailyCalories = 2200.0,
                dailyProteinG = 120.0,
                dailyCarbsG = 250.0,
                dailyFatG = 70.0,
            )
        }
        val date = LocalDate.now(repo.zone()).minusDays(1).toString()
        setScreen(repo, initialDate = date)
        rule.waitForIdle()

        rule.onNodeWithTag("dashboard-energy-panel").assertDoesNotExist()
        rule.onNodeWithText("Goal for today").assertDoesNotExist()
        // A past day with nothing in it earns no water row either.
        rule.onNodeWithTag("waterRow").assertDoesNotExist()
        rule.onNodeWithText("No records for this day").assertExists()
    }

    @Test
    fun `past water-only day keeps the water bar but borrows no goal hero`() {
        val repo = repo()
        repo.setGoals {
            it.copy(
                dailyCalories = 2200.0,
                dailyProteinG = 120.0,
                dailyWaterMl = 2000,
            )
        }
        val zone = repo.zone()
        val yesterday = LocalDate.now(zone).minusDays(1)
        repo.logWater(1200, yesterday.atTime(12, 0).atZone(zone).toInstant().toString(), "")
        setScreen(repo, initialDate = yesterday.toString())
        rule.waitForIdle()

        rule.onNodeWithTag("dashboard-energy-panel").assertDoesNotExist()
        rule.onNodeWithText("Goal for today").assertDoesNotExist()
        rule.onNodeWithTag("dashboard-secondary").assertExists()
        rule.onNodeWithText("1200").assertExists()
        rule.onNodeWithText("2000 ml").assertExists()
    }

    @Test
    fun `empty today keeps the water row without a goal`() {
        setScreen(repo())
        rule.waitForIdle()

        rule.onNodeWithTag("dashboard-energy-panel").assertDoesNotExist()
        rule.onNodeWithTag("dashboard-secondary").assertExists()
        // Today always carries the water action, with or without a goal.
        rule.onNodeWithTag("waterRow").assertExists()
        rule.onNodeWithText("No meals logged").assertExists()
        // One add-meal affordance: the FAB leads; the empty state carries no button.
        rule.onNodeWithTag("diaryEmptyAddMeal").assertDoesNotExist()
        rule.onNodeWithTag("diaryAddMealFab").assertExists()
    }

    @Test
    fun `water logged without a goal stays visible in the diary`() {
        val repo = repo()
        repo.logWater(1200, todayNoonIso(), "")
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithTag("waterRow").assertExists()
    }

    @Test
    fun `today with only a water goal keeps the row`() {
        val repo = repo()
        repo.setGoals { it.copy(dailyWaterMl = 2000) }
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithTag("dashboard-energy-panel").assertDoesNotExist()
        rule.onNodeWithTag("waterRow").assertExists()
        // A water goal alone is not food goal content: the empty state stays.
        rule.onNodeWithText("No meals logged").assertExists()
    }

    @Test
    fun `water-only day keeps the live water bar and hides the food zeros`() {
        val repo = repo()
        repo.setGoals {
            it.copy(
                dailyCalories = 2200.0,
                dailyProteinG = 120.0,
                dailyFiberG = 25.0,
                dailyWaterMl = 2000,
            )
        }
        repo.logWater(1200, todayNoonIso(), "")
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithText("Goal for today").assertExists()
        rule.onNodeWithText("120 g").assertExists()
        rule.onNodeWithTag("dashboard-secondary").assertExists()
        rule.onNodeWithText("1200").assertExists()
        rule.onNodeWithText("2000 ml").assertExists()
        rule.onNodeWithText("25 g").assertDoesNotExist()
    }

    @Test
    fun `water row on a day with data opens the water sheet`() {
        val repo = repo()
        repo.setGoals { it.copy(dailyWaterMl = 2000) }
        repo.logWater(1200, todayNoonIso(), "")
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithTag("waterRow").assertExists().performClick()
        // The modal sheet's tag lives in the unmerged tree while the transition settles.
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("waterSheet", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("waterSheet", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `water tracking off hides the row even on a logged day`() {
        // Water is opt-in: the diary row disappears while it is off, stored
        // entries and all — the screen reads the setting, not the data.
        val repo = TestRepos.nutrition()
        repo.setGoals { it.copy(dailyWaterMl = 2000) }
        repo.logWater(1200, todayNoonIso(), "")
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithTag("waterRow").assertDoesNotExist()
        rule.onNodeWithTag("waterSheet").assertDoesNotExist()
    }

    @Test
    fun `a saved meal offers undo and undo removes the log`() {
        val repo = repo()
        setScreen(repo)

        rule.onNodeWithContentDescription("Add meal").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("mealDescription", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("mealDescription").performTextInput("Oatmeal")
        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.meals.value.size == 1 }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Meal logged").fetchSemanticsNodes().isNotEmpty()
        }

        // Undo is the screen's snackbar, not the dialog's: it deletes the log the
        // dialog just made.
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.meals.value.isEmpty() }
        rule.onNodeWithText("Oatmeal").assertDoesNotExist()
    }

    @Test
    fun `fab opens the meal editor directly`() {        setScreen(repo())
        rule.onNodeWithContentDescription("Add meal").performClick()
        // The editor is a windowed fullscreen dialog: its content attaches on a later
        // frame than the click's recomposition, so one idle sync can miss the field
        // under the two-fork full suite. Poll for it like openBreakdownFor does.
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("mealDescription", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("mealDescription", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `tapping a macro shows its per-meal breakdown`() {
        val repo = repo()
        repo.logMeal(mealFields("Chicken", proteinG = 30.6), todayNoonIso(), idempotencyKey = "")
        repo.logMeal(mealFields("Oatmeal", carbsG = 45.0), todayNoonIso(), idempotencyKey = "")
        setScreen(repo)

        openBreakdownFor("Protein")
        rule.onAllNodesWithText("Protein breakdown").assertCountEquals(1)
        assertTrue(rule.onAllNodesWithText("Chicken").fetchSemanticsNodes().isNotEmpty())
        // The sheet is the informational view: it keeps the true per-meal value and
        // states the true day total above the rows, while the ladder row is whole.
        rule.onNodeWithText("Total").assertExists()
        rule.onAllNodesWithText("30.6 g").assertCountEquals(2)

        openBreakdownFor("Carbs")
        rule.onAllNodesWithText("Carbs breakdown").assertCountEquals(1)
        assertTrue(rule.onAllNodesWithText("Oatmeal").fetchSemanticsNodes().isNotEmpty())
        // Total and the single contributing meal both read the true value.
        rule.onAllNodesWithText("45 g").assertCountEquals(2)
    }

    @Test
    fun `breakdown sheet has no redundant close affordance`() {
        // The sheet already closes via scrim tap, swipe-down and back; a dedicated
        // close button was chrome the siblings never had.
        val repo = repo()
        repo.logMeal(mealFields("Chicken", proteinG = 30.0), todayNoonIso(), idempotencyKey = "")
        setScreen(repo)
        openBreakdownFor("Protein")
        rule.onAllNodesWithText("Protein breakdown").assertCountEquals(1)

        rule.onNodeWithContentDescription("Close").assertDoesNotExist()
    }

    @Test
    fun `dashboard groups energy panel and secondary ladder`() {
        val repo = repo()
        repo.setGoals { it.copy(dailyProteinG = 100.0, dailyFiberG = 25.0) }
        repo.logMeal(mealFields("Chicken", proteinG = 30.0), todayNoonIso(), idempotencyKey = "")
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithTag("dashboard-energy-panel").assertExists()
        rule.onNodeWithTag("dashboard-secondary").assertExists()
        rule.onNodeWithText("30").assertExists()
        rule.onNodeWithText("100 g").assertExists()
    }

    @Test
    fun `dashboard rows read current of target in text`() {
        val repo = repo()
        repo.setGoals {
            it.copy(
                dailyProteinG = 100.0,
                dailyFiberG = 25.0,
                dailySugarG = 50.0,
                dailyCaffeineMg = 400.0
            )
        }
        val now = todayNoonIso()
        repo.logMeal(mealFields("Chicken", proteinG = 30.0), now, idempotencyKey = "")
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Latte",
                mealType = "snack",
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = 12.0,
                sugarG = 30.0,
                caffeineMg = 120.0,
                notes = null,
            ),
            now,
            idempotencyKey = "",
        )
        setScreen(repo)
        rule.onAllNodesWithText("30").assertCountEquals(2)
        rule.onNodeWithText("100 g").assertExists()
        rule.onNodeWithText("12").assertExists()
        rule.onNodeWithText("25 g").assertExists()
        rule.onNodeWithText("50 g").assertExists()
        rule.onNodeWithText("120").assertExists()
        rule.onNodeWithText("400 mg").assertExists()
    }

    @Test
    fun `dashboard nutrients round to whole numbers`() {
        val repo = repo()
        repo.setGoals { it.copy(dailyProteinG = 100.0, dailyFiberG = 25.0, dailySugarG = 50.0) }
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Chicken",
                mealType = "lunch",
                calories = 512.6,
                proteinG = 30.6,
                carbsG = null,
                fatG = null,
                fiberG = 12.8,
                sugarG = 30.4,
                caffeineMg = null,
                notes = null,
            ),
            todayNoonIso(),
            idempotencyKey = "",
        )
        setScreen(repo)
        rule.waitForIdle()

        // Every diary nutrient figure is whole, rounded half-up; the stored
        // decimals must never surface on this screen.
        assertTrue(
            rule.onAllNodesWithText("513 kcal").fetchSemanticsNodes().isNotEmpty(),
        )
        rule.onNodeWithText("31").assertExists()
        rule.onNodeWithText("100 g").assertExists()
        rule.onNodeWithText("13").assertExists()
        rule.onNodeWithText("25 g").assertExists()
        rule.onNodeWithText("30").assertExists()
        rule.onNodeWithText("50 g").assertExists()
        rule.onNodeWithText("30.6").assertDoesNotExist()
        rule.onNodeWithText("12.8").assertDoesNotExist()
    }

    @Test
    fun `dashboard rows without goal show bare value with unit`() {
        val repo = repo()
        val now = todayNoonIso()
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Latte",
                mealType = "snack",
                calories = null,
                proteinG = 30.0,
                carbsG = null,
                fatG = null,
                fiberG = 12.0,
                sugarG = 30.0,
                caffeineMg = 120.0,
                notes = null,
            ),
            now,
            idempotencyKey = "",
        )
        setScreen(repo)
        rule.onNodeWithText("12 g").assertExists()
        rule.onNodeWithText("30").assertExists()
        rule.onNodeWithText("30 g").assertExists()
        rule.onNodeWithText("120 mg").assertExists()
    }

    @Test
    fun `tapping a meal opens the editor with its foods`() {
        val repo = repo()
        val logged = repo.logMeal(
            NutritionRepository.MealFields(
                description = "Chicken and rice",
                mealType = "lunch",
                calories = 507.5,
                proteinG = 51.9,
                carbsG = 56.0,
                fatG = 5.4,
                fiberG = 2.0,
                sugarG = 0.5,
                caffeineMg = null,
                items = listOf(
                    MealItemInput("Chicken", grams = 150.0, calories = 247.5),
                    MealItemInput("Rice", grams = 200.0, calories = 260.0),
                ),
            ),
            todayNoonIso(),
            idempotencyKey = "",
        )
        val items = repo.mealItemsFor(logged.meal.id)
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithTag("diary-list")
            .performScrollToNode(hasText("Chicken and rice"))
        rule.onNodeWithTag("meal-row-${logged.meal.id}")
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("mealDescription", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("mealDescription", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Edit meal", useUnmergedTree = true).assertExists()
        items.forEach { item ->
            rule.onNodeWithText(item.name).assertExists()
        }
    }

    @Test
    fun `a 12-hour system reads the meal row and its dialog field on one clock`() {
        // The row and the field beside it follow the system 12/24-hour setting:
        // pin it to 12-hour, as MealDialogTimePickerTest pins the 24-hour case.
        Settings.System.putString(
            ApplicationProvider.getApplicationContext<Context>().contentResolver,
            Settings.System.TIME_12_24,
            "12",
        )
        val repo = repo()
        val zone = repo.zone()
        val iso = LocalDate.now(zone).atTime(7, 30).atZone(zone).toInstant().toString()
        val logged = repo.logMeal(mealFields("Toast"), iso, idempotencyKey = "")
        setScreen(repo)
        rule.waitForIdle()

        val rowTag = "meal-row-${logged.meal.id}"
        rule.onNodeWithTag("diary-list").performScrollToNode(hasText("Toast"))
        rule.onNodeWithTag(rowTag).assertTextContains("7:30 AM", substring = true)

        rule.onNodeWithTag(rowTag)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("mealTimeField", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        // Same clock as the row it opened from.
        rule.onNodeWithContentDescription("Time: 7:30 AM").assertExists()

        // The 12-hour text is display only: the saved draft still writes HH:mm.
        rule.onNodeWithTag("mealDescription").performTextReplacement("Toast and jam")
        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            repo.meals.value.singleOrNull()?.description == "Toast and jam"
        }
        assertEquals(
            "07:30",
            NutritionFormats.formatTime(
                Instant.parse(repo.meals.value.single().loggedAtIso),
                zone,
                is24Hour = true,
                locale = Locale.US,
            ),
        )
    }

    private fun sampleTop(tag: String, frames: Int = 40): List<Float> {
        val tops = mutableListOf<Float>()
        repeat(frames) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.let {
                tops.add(it.boundsInRoot.top)
            }
        }
        return tops
    }

    @Test
    fun `a past meal row menu offers Log again today and logs a copy to today`() {
        val repo = repo()
        val zone = repo.zone()
        val yesterday = LocalDate.now(zone).minusDays(1)
        val iso = yesterday.atTime(12, 0).atZone(zone).toInstant().toString()
        val original = repo.logMeal(
            mealFields("Leftover pasta", calories = 420.0),
            iso,
            idempotencyKey = "orig",
        ).meal
        setScreen(repo, initialDate = yesterday.toString())
        rule.waitForIdle()

        rule.onNodeWithTag("diary-list").performScrollToNode(hasText("Leftover pasta"))
        rule.onNodeWithTag("meal-menu-${original.id}").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("meal-duplicate-${original.id}")
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Log again today").assertExists()
        rule.onNodeWithTag("meal-duplicate-${original.id}").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.meals.value.size == 2 }

        val copy = repo.meals.value.single { it.id != original.id }
        assertEquals("Leftover pasta", copy.description)
        assertEquals(todayInTz(zone), copy.diaryDayKey(zone))
        assertEquals(original, repo.meals.value.single { it.id == original.id })
    }

    @Test
    fun `a today meal row menu offers Duplicate`() {
        val repo = repo()
        val logged = repo.logMeal(
            mealFields("Today lunch", calories = 420.0),
            todayNoonIso(),
            idempotencyKey = "today",
        ).meal
        setScreen(repo)
        rule.waitForIdle()

        rule.onNodeWithTag("diary-list").performScrollToNode(hasText("Today lunch"))
        rule.onNodeWithTag("meal-menu-${logged.id}").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("meal-duplicate-${logged.id}")
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Duplicate").assertExists()
    }

    @Test
    fun `deleting a meal moves the following row through an intermediate frame`() {
        val repo = repo()
        val first = repo.logMeal(mealFields("First meal", calories = 100.0), todayNoonIso(), "").meal
        val second = repo.logMeal(mealFields("Second meal", calories = 100.0), todayNoonIso(), "").meal
        setScreen(repo)
        rule.waitForIdle()
        rule.onNodeWithTag("diary-list").performScrollToNode(hasText("Second meal"))
        val secondTop = rule.onNodeWithTag("meal-row-${second.id}").fetchSemanticsNode().boundsInRoot.top

        rule.mainClock.autoAdvance = false
        val tops = try {
            rule.runOnIdle { repo.deleteMeal(first.id) }
            sampleTop("meal-row-${second.id}")
        } finally {
            rule.mainClock.autoAdvance = true
        }

        val settled = tops.last()
        assertTrue(
            "the surviving row must move up (start=$secondTop settled=$settled)",
            settled < secondTop - 1f,
        )
        assertTrue(
            "the row must move through an intermediate frame (samples=$tops)",
            tops.any { it > settled + 0.5f && it < secondTop - 0.5f },
        )
        rule.onNodeWithTag("meal-row-${first.id}").assertDoesNotExist()
    }
}
