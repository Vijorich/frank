package app.frank.nutritionui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.semantics.SemanticsProperties
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class MealDialogRecallTest {

    @get:Rule
    val rule = createComposeRule()

    private fun openDialog(repo: NutritionRepository, date: String = "2026-09-10") {
        rule.setContent {
            MealDialog(
                repo = repo,
                zone = ZoneOffset.UTC,
                date = date,
                existing = null,
                onDismiss = {},
            )
        }
        rule.waitForIdle()
    }

    private fun repoWithHistory(): NutritionRepository {
        val repo = TestRepos.nutrition()
        fun at(daysAgo: Long) = java.time.LocalDateTime.of(2026, 9, 10, 12, 0)
            .minusDays(daysAgo).atZone(ZoneOffset.UTC).toInstant().toString()
        repeat(4) { i ->
            repo.logMeal(
                NutritionRepository.MealFields(
                    description = "Oatmeal",
                    mealType = "breakfast",
                    calories = (300 + i).toDouble(), // median of 300..303 = 301.5 -> 302
                    proteinG = 10.0,
                    carbsG = 40.0,
                    fatG = 8.0,
                    fiberG = 6.0 + i, // median 7.5
                    sugarG = 4.0,
                    caffeineMg = 40.0,
                    sodiumMg = 120.0,
                ),
                loggedAtIso = at(i.toLong()),
                idempotencyKey = "oat-$i",
            )
        }
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Chicken soup",
                mealType = "lunch",
                calories = 450.0,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
            ),
            loggedAtIso = at(0),
            idempotencyKey = "soup-0",
        )
        return repo
    }

    /** Six single-log variations: the shelf takes the five newest, so the oldest
     *  one ("Chicken soup") is reachable only through the query under the
     *  description field. */
    private fun repoWithHistoryOffShelf(): NutritionRepository {
        val repo = TestRepos.nutrition()
        fun at(daysAgo: Long) = java.time.LocalDateTime.of(2026, 9, 10, 12, 0)
            .minusDays(daysAgo).atZone(ZoneOffset.UTC).toInstant().toString()
        fun fields(name: String) = NutritionRepository.MealFields(
            description = name,
            mealType = "lunch",
            calories = 400.0,
            proteinG = 20.0,
            carbsG = 40.0,
            fatG = 10.0,
            fiberG = null,
            sugarG = null,
            caffeineMg = null,
        )
        repo.logMeal(fields("Chicken soup"), at(10), "soup-10")
        listOf("Oatmeal", "Banana", "Toast", "Yogurt", "Salad").forEachIndexed { i, name ->
            repo.logMeal(fields(name), at(i.toLong()), "new-$i")
        }
        return repo
    }

    @Test
    fun `frequent meals list is ordered by count and shows the log counter`() {
        openDialog(repoWithHistory())

        rule.onNodeWithText("Frequent meals").assertExists()
        // Oatmeal (x4) outranks the single-entry soup logged more recently.
        rule.onNodeWithTag("mealRecallItem-0").assertTextContains("Oatmeal", substring = true)
        rule.onNodeWithTag("mealRecallItem-0").assertTextContains("×4", substring = true)
        rule.onNodeWithTag("mealRecallItem-1").assertTextContains("Chicken soup", substring = true)
    }

    @Test
    fun `typing shows off-shelf past meals under the field and keeps the shelf intact`() {
        openDialog(repoWithHistoryOffShelf())

        // The recall shelf leads the form, so the description field sits below it:
        // scroll to it before typing.
        val field = rule.onNodeWithTag("mealDescription")
        field.performScrollTo()
        field.performTextInput("chi")
        rule.waitForIdle()

        // A past meal the shelf does not show appears under the field that holds
        // the query. The shelf itself is untouched: a list above the focused field
        // must not change height while typing (it used to drag the field with it).
        rule.onNodeWithTag("mealRecallMatch-0")
            .assertTextContains("Chicken soup", substring = true)
        rule.onNodeWithTag("mealRecallItem-0")
            .assertTextContains("Oatmeal", substring = true)
        rule.onNodeWithTag("mealRecallItem-4").assertExists()
    }

    @Test
    fun `a match already on the shelf is not repeated under the field`() {
        openDialog(repoWithHistory())

        val field = rule.onNodeWithTag("mealDescription")
        field.performScrollTo()
        field.performTextInput("chi")
        rule.waitForIdle()

        // Chicken soup is shelf row 2; a second copy under the field read as a
        // duplicated list.
        rule.onNodeWithTag("mealRecallItem-1")
            .assertTextContains("Chicken soup", substring = true)
        rule.onNodeWithTag("mealRecallMatch-0").assertDoesNotExist()
    }

    @Test
    fun `typing never moves the description field`() {
        openDialog(repoWithHistoryOffShelf())

        val field = rule.onNodeWithTag("mealDescription")
        field.performScrollTo()
        rule.waitForIdle()
        val before = field.fetchSemanticsNode().boundsInWindow.top
        field.performTextInput("chi")
        rule.waitForIdle()
        val after = field.fetchSemanticsNode().boundsInWindow.top

        // The shelf above the field is fixed; only the suggestion list below it
        // appears. A live filter here jumped the field 232dp at the second
        // keystroke.
        assertEquals(before, after, 0.5f)
    }

    @Test
    fun `tapping a variation fills the median macros and nutrients`() {
        val repo = repoWithHistory()
        openDialog(repo)

        rule.onNodeWithText("Oatmeal").performClick()
        rule.waitForIdle()

        // The median of 300, 301, 302, 303 rounds to 302, not the latest 303.
        rule.onNodeWithText("302").assertExists()
        rule.onNodeWithTag("mealDescription").performScrollTo().performTextInput(" and berries")
        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitForIdle()

        val saved = repo.meals.value.single { it.description.contains("berries") }
        assertEquals(302.0, saved.calories)
        // The four secondary nutrients travel with the variation: re-logging a
        // recurring meal must not zero the day's fiber, sugar, caffeine or sodium.
        assertEquals(7.5, saved.fiberG)
        assertEquals(4.0, saved.sugarG)
        assertEquals(40.0, saved.caffeineMg)
        assertEquals(120.0, saved.sodiumMg)
    }

    /** Three meal types with different counts: count order is Salad > Oatmeal > Pasta. */
    private fun repoWithMealTypeHistory(): NutritionRepository {
        val repo = TestRepos.nutrition()
        fun at(daysAgo: Long) = java.time.LocalDateTime.of(2026, 9, 10, 12, 0)
            .minusDays(daysAgo).atZone(ZoneOffset.UTC).toInstant().toString()
        fun fields(name: String, type: String) = NutritionRepository.MealFields(
            description = name,
            mealType = type,
            calories = 400.0,
            proteinG = 20.0,
            carbsG = 40.0,
            fatG = 10.0,
            fiberG = null,
            sugarG = null,
            caffeineMg = null,
        )
        repeat(5) { i -> repo.logMeal(fields("Salad", "lunch"), at(i.toLong()), "salad-$i") }
        repeat(3) { i -> repo.logMeal(fields("Oatmeal", "breakfast"), at(i.toLong()), "oat-$i") }
        repeat(2) { i -> repo.logMeal(fields("Pasta", "dinner"), at(i.toLong()), "pasta-$i") }
        return repo
    }

    /** Five recent lunch meals and an older breakfast: selecting breakfast pulls the
     *  breakfast variation onto the shelf ahead of the lunch rows. */
    private fun repoWithShelfForTyping(): NutritionRepository {
        val repo = TestRepos.nutrition()
        fun at(daysAgo: Long) = java.time.LocalDateTime.of(2026, 9, 10, 12, 0)
            .minusDays(daysAgo).atZone(ZoneOffset.UTC).toInstant().toString()
        fun fields(name: String, type: String) = NutritionRepository.MealFields(
            description = name,
            mealType = type,
            calories = 400.0,
            proteinG = 20.0,
            carbsG = 40.0,
            fatG = 10.0,
            fiberG = null,
            sugarG = null,
            caffeineMg = null,
        )
        repo.logMeal(fields("Chicken soup", "lunch"), at(10), "soup-10")
        repo.logMeal(fields("Oatmeal", "breakfast"), at(4), "oat-4")
        listOf("Salad", "Yogurt", "Toast", "Banana").forEachIndexed { i, name ->
            repo.logMeal(fields(name, "lunch"), at(i.toLong()), "new-$i")
        }
        return repo
    }

    private fun selectMealType(type: String) {
        rule.onNodeWithTag("mealTypeField").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("mealType-$type").performClick()
        rule.waitForIdle()
    }

    private fun assertShelf(prefix: String, expected: List<String>) {
        expected.forEachIndexed { index, text ->
            rule.onNodeWithTag("$prefix-$index").assertTextContains(text, substring = true)
        }
    }

    @Test
    fun `meal type puts matching variations first on the shelf`() {
        // A past diary day defaults the draft to snack, so the shelf starts on count order.
        openDialog(repoWithMealTypeHistory(), date = "2020-01-01")

        // Default (date is not today, so snack) keeps count order.
        assertShelf("mealRecallItem", listOf("Salad", "Oatmeal", "Pasta"))

        selectMealType("breakfast")
        assertShelf("mealRecallItem", listOf("Oatmeal", "Salad", "Pasta"))

        selectMealType("dinner")
        assertShelf("mealRecallItem", listOf("Pasta", "Salad", "Oatmeal"))
    }

    @Test
    fun `recall tap keeps the shelf order while a field change re-ranks it`() {
        openDialog(repoWithMealTypeHistory(), date = "2020-01-01")
        assertShelf("mealRecallItem", listOf("Salad", "Oatmeal", "Pasta"))

        // Oatmeal is a breakfast variation: recalling it changes draft.mealType to
        // breakfast, but the shelf the user saw must stay put under the finger.
        rule.onNodeWithTag("mealRecallItem-1").performClick()
        rule.waitForIdle()
        assertShelf("mealRecallItem", listOf("Salad", "Oatmeal", "Pasta"))

        // An explicit meal-type field pick still re-ranks the shelf.
        selectMealType("breakfast")
        assertShelf("mealRecallItem", listOf("Oatmeal", "Salad", "Pasta"))
    }

    @Test
    fun `meal type ranked shelf stays fixed while typing`() {
        openDialog(repoWithShelfForTyping(), date = "2020-01-01")

        selectMealType("breakfast")
        // Shelf order is ranked and capped at five: Oatmeal leads the recent lunches.
        assertShelf("mealRecallItem", listOf("Oatmeal", "Salad", "Yogurt", "Toast", "Banana"))

        val field = rule.onNodeWithTag("mealDescription")
        field.performScrollTo()
        field.performTextInput("chi")
        rule.waitForIdle()

        // The off-shelf match appears under the field; the shelf above stays the
        // same five rows in the same order, so typing never moves the field.
        rule.onNodeWithTag("mealRecallMatch-0")
            .assertTextContains("Chicken soup", substring = true)
        assertShelf("mealRecallItem", listOf("Oatmeal", "Salad", "Yogurt", "Toast", "Banana"))
        rule.onNodeWithTag("mealRecallItem-5").assertDoesNotExist()
    }

    @Test
    fun `empty history hides the recall block`() {
        openDialog(TestRepos.nutrition())

        rule.onNodeWithText("Frequent meals").assertDoesNotExist()
    }

    @Test
    fun `section titles are heading nodes`() {
        openDialog(repoWithHistory())

        val frequent = rule.onNodeWithText("Frequent meals").fetchSemanticsNode()
        assertTrue(frequent.config.contains(SemanticsProperties.Heading))
        val items = rule.onNodeWithText("Foods in this meal").fetchSemanticsNode()
        assertTrue(items.config.contains(SemanticsProperties.Heading))
    }
}
