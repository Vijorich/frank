package app.frank.householdui

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.HouseholdRepository
import app.frank.household.IngredientInput
import app.frank.household.MealSlot
import app.frank.household.RecipeDraft
import app.frank.ui.FrankTheme
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-mdpi")
class MenuPlanScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val zone = ZoneId.of("UTC")
    private val today: String get() = LocalDate.now(zone).toString()

    private fun deps(nutritionRepo: app.frank.nutrition.NutritionRepository? = null): MenuPlanScreenDeps {
        val dir = Files.createTempDirectory("menuplan").toFile()
        // Every test in this class takes `today` in UTC, while a repo-backed
        // screen derives today from the repo's diary zone (as production does).
        // Pin every repo passed through deps() to UTC so both clocks agree around
        // the UTC midnight edge.
        nutritionRepo?.updateSettings { it.copy(timezone = "UTC") }
        return MenuPlanScreenDeps(
            HouseholdRepository(TestStores.household(TestDb.forDir(dir))),
            nutritionRepo,
            zone = { zone },
        )
    }

    /** A day other than today inside the screen's current week. Only called for
     *  screens built with `deps()` without a nutrition repo, so the week starts on
     *  the locale's first day (MenuPlanViewModel.week's null-setting branch).
     *  The date picker opens on today's month and renders only that month's day
     *  cells, so keep the target in the same month; a week that straddles a month
     *  boundary can leave no other same-month day, and then today is the only
     *  on-screen cell to confirm. */
    private fun otherDayInCurrentWeek(): LocalDate {
        val todayDate = LocalDate.now(zone)
        val start = todayDate.with(
            TemporalAdjusters.previousOrSame(WeekFields.of(Locale.getDefault()).firstDayOfWeek)
        )
        return (0L..6L).map { start.plusDays(it) }
            .firstOrNull { it != todayDate && it.month == todayDate.month }
            ?: todayDate
    }

    private fun setScreen(deps: MenuPlanScreenDeps) {
        rule.setContent { FrankTheme { MenuPlanPane(deps = deps) } }
        rule.waitForIdle()
    }

    /** The plan is a lazy list; today's row can sit below the fold on a short window
     *  depending on its weekday, so reveal it before acting on it. */
    private fun revealPlanNode(tag: String) {
        rule.onNodeWithTag("menuPlanList").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    private fun pickPlanField(fieldTag: String, optionTag: String) {
        rule.onNodeWithTag(fieldTag).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(optionTag).performClick()
        rule.waitForIdle()
    }

    /** The picker labels a day cell with its long date, e.g. "Friday, September 18, 2026". */
    private fun dayLabel(date: LocalDate): String =
        java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL, Locale.US)
            .format(java.util.Date(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()))

    private fun pickPlanDay(date: LocalDate) {
        rule.onNodeWithTag("planSlotDayField").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNode(hasText(dayLabel(date), substring = true))
            .performScrollTo()
            .performClick()
        rule.onNodeWithTag("planSlotDatePickerConfirm").performClick()
        rule.waitForIdle()
    }

    @Test
    fun `the planning dialog uses one-line day and meal picker fields`() {
        setScreen(deps())
        rule.onNodeWithTag("planAddFab").performClick()
        rule.waitForIdle()
        listOf("planSlotDayField", "planSlotSlotField").forEach { tag ->
            val b = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag is not laid out: [$b]", b.width > 0f)
            assertTrue("$tag is taller than one field line: [$b]", b.height <= 72f)
        }
    }

    @Test
    fun `an empty plan shows the empty state without preset slots`() {
        setScreen(deps())
        rule.onNodeWithTag("planEmpty").assertExists()
        // One empty message, not seven per-day "Nothing planned" rows under it.
        assertTrue(
            rule.onAllNodesWithTag("plan-day-empty-$today").fetchSemanticsNodes().isEmpty()
        )
        MealSlot.entries.forEach { slot ->
            rule.onNodeWithTag("plan-slot-$today-${slot.name.lowercase()}").assertDoesNotExist()
        }
    }

    @Test
    fun `planning a product through the fab dialog stores the slot and shows it`() {
        val d = deps()
        setScreen(d)

        rule.onNodeWithTag("planAddFab").performClick()
        pickPlanField("planSlotSlotField", "planSlotSlot_breakfast")
        rule.onNodeWithTag("planSlotProductField").performTextInput("Йогурт")
        rule.onNodeWithTag("planSlotQtyField").performTextClearance()
        rule.onNodeWithTag("planSlotQtyField").performTextInput("2")
        rule.onNodeWithTag("planSlotSave").performClick()

        rule.onNodeWithTag("planSlotDialog").assertDoesNotExist()
        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.menuPlan.value.isNotEmpty() }
        val slot = d.householdRepo.menuPlan.value.single()
        assertEquals(MealSlot.BREAKFAST, slot.slot)
        assertEquals("Йогурт", d.householdRepo.planSlotTitle(slot))
        assertEquals(2.0, slot.quantity, 0.0)
        rule.onNodeWithText("Йогурт · 2").assertExists()
    }

    @Test
    fun `today's day header carries the today marker once something is planned`() {
        val d = deps()
        d.householdRepo.setPlanSlot(today, MealSlot.LUNCH, productName = "Суп")
        setScreen(d)
        rule.onNodeWithTag("plan-day-$today").assertTextContains("Today", substring = true)
    }

    @Test
    fun `planning a recipe through the picker stores the dish`() {
        val d = deps()
        d.householdRepo.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
        )
        setScreen(d)

        rule.onNodeWithTag("planAddFab").performClick()
        pickPlanField("planSlotSlotField", "planSlotSlot_dinner")
        rule.onNodeWithTag("planSlotKind_RECIPE").performClick()
        rule.onNodeWithTag("planSlotRecipePicker").performClick()
        rule.onNodeWithText("Каша").performClick()
        rule.onNodeWithTag("planSlotSave").performClick()

        rule.onNodeWithTag("planSlotDialog").assertDoesNotExist()
        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.menuPlan.value.isNotEmpty() }
        val slot = d.householdRepo.menuPlan.value.single()
        assertEquals(MealSlot.DINNER, slot.slot)
        assertEquals("Каша", d.householdRepo.planSlotTitle(slot))
        rule.onNodeWithTag("plan-slot-$today-dinner").assertTextContains("Каша")
    }

    @Test
    @Suppress("DEPRECATION")
    // Robolectric's default 320x480 window clips this dialog's confirm row once
    // the day/slot selectors wrap to stacked rows at that width; a realistic
    // phone window keeps the Save button on screen. The restoration contract
    // under test is unaffected by the window size.
    @Config(qualifiers = "w412dp-h892dp-mdpi")
    fun `save after recreation keeps the selected day slot kind and recipe`() {
        val d = deps()
        val recipe = d.householdRepo.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
        ).recipe
        val otherDay = otherDayInCurrentWeek()
        val tester = StateRestorationTester(rule)
        tester.setContent { FrankTheme { MenuPlanPane(deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("planAddFab").performClick()
        pickPlanDay(otherDay)
        pickPlanField("planSlotSlotField", "planSlotSlot_breakfast")
        rule.onNodeWithTag("planSlotKind_RECIPE").performClick()
        rule.onNodeWithTag("planSlotRecipePicker").performClick()
        rule.onNodeWithText("Каша").performClick()

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        rule.onNodeWithTag("planSlotDialog").assertExists()
        rule.onNodeWithTag("planSlotSave").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.planFor(otherDay.toString()).isNotEmpty()
        }
        val slot = d.householdRepo.menuPlan.value.single()
        assertEquals(otherDay.toString(), slot.date)
        assertEquals(MealSlot.BREAKFAST, slot.slot)
        assertEquals(recipe.id, slot.recipeId)
        rule.onNodeWithTag("planSlotDialog").assertDoesNotExist()
    }

    @Test
    fun `re-planning a slot replaces its content`() {
        val d = deps()
        d.householdRepo.setPlanSlot(today, MealSlot.LUNCH, productName = "Каша")
        setScreen(d)
        rule.onNodeWithText("Каша · 1").assertExists()

        revealPlanNode("plan-slot-$today-lunch")
        rule.onNodeWithTag("plan-slot-$today-lunch").assertIsDisplayed().performClick()
        rule.onNodeWithTag("planSlotProductField").performTextClearance()
        rule.onNodeWithTag("planSlotProductField").performTextInput("Суп")
        rule.onNodeWithTag("planSlotSave").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.planFor(today).singleOrNull()
                ?.let { d.householdRepo.planSlotTitle(it) } == "Суп"
        }
        assertEquals(1, d.householdRepo.planFor(today).size)
    }

    @Test
    fun `clearing a slot removes it and offers undo`() {
        val d = deps()
        d.householdRepo.setPlanSlot(today, MealSlot.SNACK, productName = "Йогурт")
        setScreen(d)

        revealPlanNode("plan-slot-$today-snack")
        rule.onNodeWithTag("plan-slot-$today-snack").assertIsDisplayed().performClick()
        rule.onNodeWithTag("planSlotClear").performScrollTo().performClick()

        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.planFor(today).isEmpty() }
        rule.onNodeWithText("Йогурт").assertDoesNotExist()
        rule.onNodeWithText("Slot cleared").assertExists()
        rule.onNodeWithText("Undo").assertExists()
    }

    @Test
    fun `a pending app-bar stock-up adds the plan needs, announces the result and offers undo`() {
        val d = deps()
        val recipe = d.householdRepo.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
        ).recipe
        d.householdRepo.setPlanSlot(today, MealSlot.BREAKFAST, recipeId = recipe.id)
        // The action itself lives in the Home tab's app bar; the pane receives the tap
        // as a pending flag and answers with one snackbar: result text carrying Undo.
        rule.setContent { FrankTheme { MenuPlanPane(deps = d, pendingStockUp = true) } }
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("planStockUpDialog").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("planStockUpConfirm").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.shoppingItems.value.any { !it.isPurchased }
        }
        val item = d.householdRepo.shoppingItems.value.single { !it.isPurchased }
        assertEquals(3.0, item.quantity, 0.0)
        assertTrue(item.reason!!.contains("Омлет"))
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Added 1, merged 0").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.shoppingItems.value.none { !it.isPurchased }
        }
    }

    @Test
    fun `completing a slot offers logging and writes a linked diary meal`() {
        val nutrition = TestRepos.nutrition()
        val d = deps(nutrition)
        d.householdRepo.setPlanSlot(today, MealSlot.LUNCH, productName = "Суп")
        setScreen(d)

        revealPlanNode("plan-slot-$today-lunch")
        rule.onNodeWithTag("plan-slot-$today-lunch").assertIsDisplayed().performClick()

        rule.onNodeWithTag("planSlotComplete").performScrollTo().performClick()
        rule.waitForIdle()


        rule.onNodeWithText("Log meal to diary too?").assertExists()
        rule.onNodeWithTag("completeLogToDiary").assertIsOn()
        rule.onNodeWithTag("completeMarkOnly").assertDoesNotExist()
        rule.onNodeWithTag("completeLogAndConfirm").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.planFor(today)
                .single().isCompleted && nutrition.meals.value.isNotEmpty()
        }
        val meal = nutrition.meals.value.single()
        val entry = d.householdRepo.planFor(today).single()
        assertEquals("Суп", meal.description)
        assertEquals("lunch", meal.mealType)
        assertEquals("menuplan:${entry.id}:0", meal.sourceId)
    }

    @Test
    fun `log and complete carries the recipe macros per serving`() {
        val nutrition = TestRepos.nutrition()
        val d = deps(nutrition)
        val recipe = d.householdRepo.createRecipe(
            RecipeDraft(
                title = "Плов",
                ingredients = listOf(IngredientInput("Рис", 200.0, "g")),
                steps = listOf("Готовить."),
                servings = 2.0,
                caloriesKcal = 600.0,
                proteinG = 20.0,
            ),
        ).recipe
        d.householdRepo.setPlanSlot(today, MealSlot.LUNCH, recipeId = recipe.id)
        setScreen(d)

        revealPlanNode("plan-slot-$today-lunch")
        rule.onNodeWithTag("plan-slot-$today-lunch").assertIsDisplayed().performClick()
        rule.onNodeWithTag("planSlotComplete").performScrollTo().performClick()
        rule.onNodeWithTag("completeLogAndConfirm").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { nutrition.meals.value.isNotEmpty() }
        val meal = nutrition.meals.value.single()
        val entry = d.householdRepo.planFor(today).single()
        assertEquals("Плов", meal.description)
        assertEquals(300.0, meal.calories!!, 0.001)
        assertEquals(10.0, meal.proteinG!!, 0.001)
        assertEquals("menuplan:${entry.id}:0", meal.sourceId)
    }

    @Test
    fun `completion without diary logging closes the slot without touching the diary`() {
        val nutrition = TestRepos.nutrition()
        val d = deps(nutrition)
        d.householdRepo.setPlanSlot(today, MealSlot.DINNER, productName = "Каша")
        setScreen(d)

        revealPlanNode("plan-slot-$today-dinner")
        rule.onNodeWithTag("plan-slot-$today-dinner").assertIsDisplayed().performClick()
        rule.onNodeWithTag("planSlotComplete").performScrollTo().performClick()
        rule.onNodeWithTag("completeLogToDiary").performClick()
        rule.onNodeWithTag("completeLogToDiary").assertIsOff()
        rule.onNodeWithTag("completeLogAndConfirm").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.planFor(today).single().isCompleted
        }
        assertTrue(nutrition.meals.value.isEmpty())
        rule.onNodeWithTag("completeSlotDialog").assertDoesNotExist()
    }

    @Test
    fun `the complete action is hidden once the slot is completed`() {
        val nutrition = TestRepos.nutrition()
        val d = deps(nutrition)
        val planned = d.householdRepo.setPlanSlot(today, MealSlot.SNACK, productName = "Йогурт")
        d.householdRepo.completePlanSlotById(planned.slot.id)
        setScreen(d)

        revealPlanNode("plan-slot-$today-snack")
        rule.onNodeWithTag("plan-slot-$today-snack").assertIsDisplayed().performClick()
        rule.onNodeWithTag("planSlotComplete").assertDoesNotExist()
        // The completion state rides the row's supporting line ("… · Completed"),
        // and the chevron stays: the row still opens its editor.
        rule.onNodeWithText("Completed", substring = true).assertExists()
    }

    @Test
    fun `a pending plan undo from a popped screen is hosted here and reverts the slot`() {
        val d = deps()
        val mark = d.householdRepo.journal.value.maxOfOrNull { it.seq } ?: 0L
        d.householdRepo.setPlanSlot(today, MealSlot.LUNCH, productName = "Суп")
        val marks = JournalMarks(mark, d.householdRepo.journal.value.maxOf { it.seq })
        var consumed = false
        rule.setContent {
            FrankTheme {
                MenuPlanPane(
                    deps = d,
                    pendingUndo = marks,
                    onPendingUndoShown = { consumed = true })
            }
        }
        rule.waitForIdle()

        rule.waitUntil(timeoutMillis = 5_000) { consumed }
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.planFor(today).isEmpty() }
    }

    @Test
    fun `several entries in one slot render separately and editing only moves the chosen entry`() {
        val d = deps()
        val recipe = d.householdRepo.createRecipe(
            RecipeDraft(
                title = "Omelette",
                ingredients = listOf(IngredientInput("Eggs", 3.0)),
                steps = listOf("Fry."),
            ),
        ).recipe
        val first = d.householdRepo.addPlanSlot(today, MealSlot.DINNER, recipeId = recipe.id).slot
        val second = d.householdRepo.addPlanSlot(
            today,
            MealSlot.DINNER,
            productName = "Salad",
            quantity = 1.0,
        ).slot
        setScreen(d)

        revealPlanNode("plan-entry-${first.id}")
        rule.onNodeWithTag("plan-entry-${first.id}").assertExists()
        revealPlanNode("plan-entry-${second.id}")
        rule.onNodeWithTag("plan-entry-${second.id}").assertExists()
        revealPlanNode("plan-entry-${first.id}")
        rule.onNodeWithTag("plan-entry-${first.id}").assertIsDisplayed().performClick()
        val otherDay = otherDayInCurrentWeek()
        pickPlanDay(otherDay)
        pickPlanField("planSlotSlotField", "planSlotSlot_breakfast")
        rule.onNodeWithTag("planSlotSave").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.planEntryById(first.id)?.let {
                it.date == otherDay.toString() && it.slot == MealSlot.BREAKFAST
            } == true
        }
        val sibling = d.householdRepo.planEntryById(second.id)!!
        assertEquals(today, sibling.date)
        assertEquals(MealSlot.DINNER, sibling.slot)
        assertEquals(2, d.householdRepo.menuPlan.value.size)
    }

    @Test
    fun `editing a completed entry's note keeps its stored unitless unit and status`() {
        val d = deps()
        d.householdRepo.addItem("Yogurt", quantity = 1.0, unit = "pcs")
        val created = d.householdRepo.setPlanSlot(
            today,
            MealSlot.SNACK,
            productName = "Yogurt",
            unit = null,
        ).slot
        d.householdRepo.completePlanSlotById(created.id)
        setScreen(d)

        revealPlanNode("plan-slot-$today-snack")
        rule.onNodeWithTag("plan-slot-$today-snack").assertIsDisplayed().performClick()
        rule.onNodeWithTag("planSlotNoteField").performScrollTo().performTextInput("after gym")
        rule.onNodeWithTag("planSlotSave").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.planEntryById(created.id)?.note == "after gym"
        }
        val updated = d.householdRepo.planEntryById(created.id)!!
        assertEquals("after gym", updated.note)
        assertEquals(null, updated.unit)
        assertEquals(app.frank.household.MenuPlanSlotStatus.COMPLETED, updated.status)
        assertEquals(created.logSequence, updated.logSequence)
    }

    @Test
    fun `week navigation shows empty next-week days and returns to the planned entry`() {
        val d = deps()
        d.householdRepo.setPlanSlot(today, MealSlot.LUNCH, productName = "Soup")
        setScreen(d)
        val nextWeekToday = LocalDate.now(zone).plusWeeks(1).toString()

        rule.onNodeWithTag("planNextWeek").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("plan-day-empty-$nextWeekToday")
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("plan-slot-$today-lunch").assertDoesNotExist()

        rule.onNodeWithTag("planPreviousWeek").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("plan-slot-$today-lunch")
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `skip action changes status without touching the diary`() {
        val nutrition = TestRepos.nutrition()
        val d = deps(nutrition)
        d.householdRepo.setPlanSlot(today, MealSlot.DINNER, productName = "Soup")
        setScreen(d)

        revealPlanNode("plan-slot-$today-dinner")
        rule.onNodeWithTag("plan-slot-$today-dinner").assertIsDisplayed().performClick()
        rule.onNodeWithTag("planSlotSkip").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.planFor(today).single().status ==
                app.frank.household.MenuPlanSlotStatus.SKIPPED
        }
        assertTrue(nutrition.meals.value.isEmpty())
    }

    @Test
    fun `reopen action returns a skipped entry to planned`() {
        val d = deps()
        d.householdRepo.setPlanSlot(today, MealSlot.DINNER, productName = "Soup")
        d.householdRepo.skipPlanSlotById(d.householdRepo.planFor(today).single().id)
        setScreen(d)

        revealPlanNode("plan-slot-$today-dinner")
        rule.onNodeWithTag("plan-slot-$today-dinner").assertIsDisplayed().performClick()
        rule.onNodeWithTag("planSlotReopen").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.planFor(today).single().status ==
                app.frank.household.MenuPlanSlotStatus.PLANNED
        }
    }

    @Test
    fun `copy week duplicates the selected week's planned meals into next week`() {
        val d = deps()
        d.householdRepo.setPlanSlot(today, MealSlot.DINNER, productName = "Soup")
        rule.setContent { FrankTheme { MenuPlanPane(deps = d, pendingCopyWeek = true) } }
        rule.waitForIdle()
        val nextWeek = LocalDate.now(zone).plusWeeks(1).toString()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.planFor(nextWeek).any { it.slot == MealSlot.DINNER }
        }
        assertEquals(2, d.householdRepo.menuPlan.value.size)
    }

    @Test
    fun `a dangling slot completes without the dialog`() {
        val nutrition = TestRepos.nutrition()
        val d = deps(nutrition)
        val recipeId = d.householdRepo.createRecipe(
            RecipeDraft(
                title = "Суп",
                ingredients = listOf(IngredientInput("Вода", 1.0, "l")),
                steps = listOf("Сварить."),
            ),
        ).recipe.id
        d.householdRepo.setPlanSlot(today, MealSlot.LUNCH, recipeId = recipeId)
        d.householdRepo.deleteRecipe(recipeId)
        setScreen(d)

        revealPlanNode("plan-slot-$today-lunch")
        rule.onNodeWithTag("plan-slot-$today-lunch").assertIsDisplayed().performClick()
        rule.onNodeWithTag("planSlotComplete").performScrollTo().performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.planFor(today).single().isCompleted
        }
        rule.onNodeWithText("Log meal to diary too?").assertDoesNotExist()
        assertTrue(nutrition.meals.value.isEmpty())
    }
}
