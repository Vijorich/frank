package app.frank.household

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.nutrition.TestRepos
import app.frank.planning.PlanMealService
import app.frank.tools.ToolConfirmationGate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class HouseholdToolExecutorMenuPlanTest {

    private fun executor(): Pair<HouseholdToolExecutor, HouseholdRepository> {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val repo = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        return HouseholdToolExecutor(repo) to repo
    }

    private fun executorWith(
        planMeals: PlanMealLogger
    ): Pair<HouseholdToolExecutor, HouseholdRepository> {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val repo = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        return HouseholdToolExecutor(repo, planMeals = planMeals) to repo
    }

    private fun executorWithLogging(): Triple<
        HouseholdToolExecutor,
        HouseholdRepository,
        Pair<RecordingPlanMeals, app.frank.nutrition.NutritionRepository>,
        > {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val repo = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        val nutrition = TestRepos.nutrition()
        val service = PlanMealService(repo, nutrition)
        val recorder = RecordingPlanMeals { service.logSlot(it) }
        return Triple(HouseholdToolExecutor(repo, planMeals = recorder), repo, recorder to nutrition)
    }

    private fun call(name: String, args: String) =
        ToolCall(id = "t1", function = FunctionCall(name, args))

    private class RecordingPlanMeals(
        private val delegate: ((PlanMealLogRequest) -> PlanMealLogResult)? = null,
    ) : PlanMealLogger {
        val calls = mutableListOf<PlanMealLogRequest>()

        override fun log(request: PlanMealLogRequest): PlanMealLogResult {
            calls += request
            return delegate?.invoke(request)
                ?: error("RecordingPlanMeals has no delegate for ${request.slotId}")
        }
    }

    private fun seedOmelet(repo: HouseholdRepository): String =
        repo.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        ).recipe.id

    private fun seedNutritiousOmelet(repo: HouseholdRepository): String =
        repo.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0)),
                steps = listOf("Жарить."),
                servings = 2.0,
                caloriesKcal = 500.0,
                proteinG = 40.0,
                carbsG = 60.0,
                fatG = 20.0,
                fiberG = 6.0,
                sugarG = 8.0,
                sodiumMg = 800.0,
            ),
            atIso = "2026-09-02T10:00:00Z",
        ).recipe.id

    @Test
    fun `set_menu_slot plans the slot and get_menu_plan reads it`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val recipeId = seedOmelet(repo)
        val day = LocalDate.now().toString()

        val set = executor.execute(
            call(
                "set_menu_slot",
                buildJsonObject {
                    put("date", day)
                    put("slot", "breakfast")
                    put("recipe_id", recipeId)
                    put("reason", "user planned breakfast")
                }.toString(),
            ),
        )
        assertFalse(set.isError)
        assertTrue(set.contentText.contains("Омлет"))
        val entry = repo.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("user planned breakfast", entry.reason)

        val addSide = executor.execute(
            call(
                "set_menu_slot",
                buildJsonObject {
                    put("date", day)
                    put("slot", "breakfast")
                    put("product_name", "Кофе")
                    put("append", true)
                    put("reason", "add coffee alongside breakfast")
                }.toString(),
            ),
        )
        assertFalse(addSide.isError)
        assertEquals(2, repo.planFor(day).size)

        val get = executor.execute(call("get_menu_plan", "{}"))
        assertFalse(get.isError)
        assertTrue(get.contentText.contains(day))
        assertTrue(get.contentText.contains("breakfast"))
        assertTrue(get.contentText.contains("Омлет"))
    }

    @Test
    fun `get_menu_plan with no dates reads seven days today through today plus six`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val recipeId = seedOmelet(repo)
        val today = LocalDate.now()
        repo.setPlanSlot(today.toString(), MealSlot.BREAKFAST, recipeId = recipeId)
        repo.setPlanSlot(today.plusDays(6).toString(), MealSlot.DINNER, recipeId = recipeId)
        repo.setPlanSlot(today.plusDays(7).toString(), MealSlot.LUNCH, recipeId = recipeId)
        repo.setPlanSlot(today.minusDays(1).toString(), MealSlot.LUNCH, recipeId = recipeId)

        val res = executor.execute(call("get_menu_plan", "{}"))
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("Menu plan (2):"))
        assertTrue(res.contentText.contains(today.toString()))
        assertTrue(res.contentText.contains(today.plusDays(6).toString()))
        assertFalse(res.contentText.contains(today.plusDays(7).toString()))
        assertFalse(res.contentText.contains(today.minusDays(1).toString()))
    }

    @Test
    fun `get_menu_plan interpolates its single row bound in the limit error`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, _) = executor()
        val res = executor.execute(
            call("get_menu_plan", buildJsonObject { put("limit", MenuPlanOps.MAX_PLAN_ROWS + 1) }.toString()),
        )
        assertTrue(res.isError)
        assertTrue(
            res.contentText.endsWith(
                "limit out of range (1..${MenuPlanOps.MAX_PLAN_ROWS}): ${MenuPlanOps.MAX_PLAN_ROWS + 1}",
            ),
        )
    }

    @Test
    fun `set_menu_slot with both or neither content side errors plainly`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val recipeId = seedOmelet(repo)

        val both = executor.execute(
            call(
                "set_menu_slot",
                buildJsonObject {
                    put("slot", "lunch")
                    put("recipe_id", recipeId)
                    put("product_name", "Каша")
                    put("reason", "r")
                }.toString(),
            ),
        )
        assertTrue(both.isError)
        assertTrue(both.contentText.contains("exactly one"))

        val neither = executor.execute(
            call(
                "set_menu_slot",
                buildJsonObject {
                    put("slot", "lunch")
                    put("reason", "r")
                }.toString(),
            ),
        )
        assertTrue(neither.isError)
        assertTrue(repo.getPlan().isEmpty())
    }

    @Test
    fun `set_menu_slots plans a batch under one reason`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val recipeId = seedOmelet(repo)

        val res = executor.execute(
            call(
                "set_menu_slots",
                buildJsonObject {
                    putJsonArray("slots") {
                        addJsonObject {
                            put("date", "2026-09-03")
                            put("slot", "breakfast")
                            put("recipe_id", recipeId)
                        }
                        addJsonObject {
                            put("date", "2026-09-03")
                            put("slot", "lunch")
                            put("product_name", "Каша")
                            put("quantity", 2.0)
                        }
                        addJsonObject {
                            put("date", "2026-09-04")
                            put("slot", "dinner")
                            put("product_name", "Суп")
                        }
                    }
                    put("reason", "week plan")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertEquals(3, repo.menuPlan.value.size)
        assertEquals(4, repo.journal.value.size) // the seeded recipe + three plan sets
        assertEquals(3, repo.journal.value.count { it.op is ChangeOp.SetPlanSlot })
        assertTrue(repo.journal.value.filter { it.op is ChangeOp.SetPlanSlot }.all { it.reason == "week plan" })
        assertTrue(res.contentText.contains("Planned 3 of 3 slots"))
        assertTrue(res.contentText.contains("recipe «Омлет»"))
        assertTrue(res.contentText.contains("product Каша (2)"))
    }

    @Test
    fun `set_menu_slots is atomic and names the failing index`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val recipeId = seedOmelet(repo)

        val invalidSecond = executor.execute(
            call(
                "set_menu_slots",
                buildJsonObject {
                    putJsonArray("slots") {
                        addJsonObject {
                            put("date", "2026-09-03")
                            put("slot", "breakfast")
                            put("recipe_id", recipeId)
                        }
                        addJsonObject {
                            put("date", "2026-09-03")
                            put("slot", "lunch")
                            put("recipe_id", "no-such-id")
                        }
                    }
                    put("reason", "week plan")
                }.toString(),
            ),
        )
        assertTrue(invalidSecond.isError)
        assertTrue(invalidSecond.contentText, invalidSecond.contentText.contains("slots[1]"))
        assertTrue(invalidSecond.contentText.contains("no recipe found"))
        assertTrue(repo.menuPlan.value.isEmpty())
        assertTrue(repo.journal.value.none { it.op is ChangeOp.SetPlanSlot })

        val bothSides = executor.execute(
            call(
                "set_menu_slots",
                buildJsonObject {
                    putJsonArray("slots") {
                        addJsonObject {
                            put("slot", "lunch")
                            put("recipe_id", recipeId)
                            put("product_name", "Каша")
                        }
                    }
                    put("reason", "week plan")
                }.toString(),
            ),
        )
        assertTrue(bothSides.isError)
        assertTrue(bothSides.contentText.contains("slots[0]: pass exactly one"))
        assertTrue(repo.menuPlan.value.isEmpty())
    }

    @Test
    fun `set_menu_slots rejects an out-of-range batch`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, _) = executor()
        val res = executor.execute(
            call(
                "set_menu_slots",
                buildJsonObject {
                    putJsonArray("slots") { }
                    put("reason", "empty")
                }.toString(),
            ),
        )
        assertTrue(res.isError)
        assertTrue(res.contentText.contains("between 1 and 50"))
    }

    @Test
    fun `clear_menu_slot clears autonomously and journals the reason`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val recipeId = seedOmelet(repo)
        repo.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = recipeId)

        val res = executor.execute(
            call(
                "clear_menu_slot",
                buildJsonObject {
                    put("date", "2026-09-03")
                    put("slot", "lunch")
                    put("reason", "user changed their mind")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertTrue(repo.planFor("2026-09-03").isEmpty())
        val entry = repo.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("user changed their mind", entry.reason)
    }

    @Test
    fun `clear_menu_slot with a missing day errors without journaling`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()

        val stale = executor.execute(
            call(
                "clear_menu_slot",
                buildJsonObject {
                    put("date", "2026-09-09")
                    put("slot", "lunch")
                    put("reason", "changed mind")
                }.toString(),
            ),
        )
        assertTrue(stale.isError)
        assertTrue(stale.contentText.contains("nothing to clear"))
        assertTrue(repo.journal.value.isEmpty())
    }

    @Test
    fun `log_menu_slot scales the recipe nutrition, logs the meal and completes the slot`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo, logging) = executorWithLogging()
        val (planMeals, nutrition) = logging
        val recipeId = seedNutritiousOmelet(repo)
        repo.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = recipeId)

        val res = executor.execute(
            call(
                "log_menu_slot",
                buildJsonObject {
                    put("date", "2026-09-03")
                    put("slot", "lunch")
                    put("servings", 2)
                    put("reason", "ate two servings")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        val request = planMeals.calls.single()
        assertEquals(2, request.portions)
        val meal = nutrition.meals.value.single()
        assertEquals("Омлет (2 servings)", meal.description)
        assertEquals("lunch", meal.mealType)
        // Stored totals: 500 kcal / 2 servings * 2 portions.
        assertEquals(500.0, meal.calories!!, 0.0)
        assertEquals(40.0, meal.proteinG!!, 0.0)
        assertEquals(60.0, meal.carbsG!!, 0.0)
        assertEquals(20.0, meal.fatG!!, 0.0)
        // Micronutrients are scaled with the same math instead of being dropped.
        assertEquals(6.0, meal.fiberG!!, 0.0)
        assertEquals(8.0, meal.sugarG!!, 0.0)
        assertEquals(800.0, meal.sodiumMg!!, 0.0)
        assertEquals("menuplan:${repo.planFor("2026-09-03").single().id}:0", meal.sourceId)
        assertEquals(MenuPlanSlotStatus.COMPLETED, repo.planFor("2026-09-03").single().status)
        assertEquals("ate two servings", repo.journal.value.last().reason)
        assertTrue(res.contentText.contains("Logged «Омлет» to the diary."))
        assertTrue(res.contentText.contains("Closed 2026-09-03 lunch («Омлет») as completed."))
    }

    @Test
    fun `log_menu_slot logs a product slot with its description and nutrition`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo, logging) = executorWithLogging()
        val (planMeals, nutrition) = logging
        repo.setPlanSlot("2026-09-03", MealSlot.LUNCH, productName = "Каша")

        val res = executor.execute(
            call(
                "log_menu_slot",
                buildJsonObject {
                    put("date", "2026-09-03")
                    put("slot", "lunch")
                    put("description", "Овсяная каша")
                    put("calories_kcal", 320.0)
                    put("protein_g", 12.0)
                    put("carbs_g", 50.0)
                    put("fat_g", 8.0)
                    put("reason", "ate it")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertEquals("Овсяная каша", planMeals.calls.single().description)
        val meal = nutrition.meals.value.single()
        assertEquals("Овсяная каша", meal.description)
        assertEquals(320.0, meal.calories!!, 0.0)
        assertEquals(12.0, meal.proteinG!!, 0.0)
        assertEquals(50.0, meal.carbsG!!, 0.0)
        assertEquals(8.0, meal.fatG!!, 0.0)
        assertEquals("menuplan:${repo.planFor("2026-09-03").single().id}:0", meal.sourceId)
        assertEquals(MenuPlanSlotStatus.COMPLETED, repo.planFor("2026-09-03").single().status)
        assertTrue(res.contentText.contains("Logged «Овсяная каша» to the diary."))
    }

    @Test
    fun `log_menu_slot on a product slot without a description is refused`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val planMeals = RecordingPlanMeals()
        val (executor, repo) = executorWith(planMeals)
        repo.setPlanSlot("2026-09-03", MealSlot.LUNCH, productName = "Каша")

        val res = executor.execute(
            call(
                "log_menu_slot",
                buildJsonObject {
                    put("date", "2026-09-03")
                    put("slot", "lunch")
                    put("reason", "ate it")
                }.toString(),
            ),
        )
        assertTrue(res.isError)
        assertTrue(res.contentText.contains("needs a description"))
        assertTrue(planMeals.calls.isEmpty())
        assertEquals(MenuPlanSlotStatus.PLANNED, repo.planFor("2026-09-03").single().status)
    }

    @Test
    fun `log_menu_slot with log_to_diary false only closes the slot`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val planMeals = RecordingPlanMeals()
        val (executor, repo) = executorWith(planMeals)
        val recipeId = seedNutritiousOmelet(repo)
        repo.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = recipeId)

        val res = executor.execute(
            call(
                "log_menu_slot",
                buildJsonObject {
                    put("date", "2026-09-03")
                    put("slot", "lunch")
                    put("log_to_diary", false)
                    put("reason", "already logged by hand")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertTrue(planMeals.calls.isEmpty())
        assertEquals(MenuPlanSlotStatus.COMPLETED, repo.planFor("2026-09-03").single().status)
        assertTrue(res.contentText.contains("nothing logged to the diary"))
        assertFalse(res.contentText.contains("Logged"))
    }

    @Test
    fun `log_menu_slot without a planned meal logs nothing`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val planMeals = RecordingPlanMeals()
        val (executor, _) = executorWith(planMeals)

        val res = executor.execute(
            call(
                "log_menu_slot",
                buildJsonObject {
                    put("date", "2026-09-09")
                    put("slot", "dinner")
                    put("reason", "ate it")
                }.toString(),
            ),
        )
        assertTrue(res.isError)
        assertTrue(res.contentText.contains("No planned meal"))
        assertTrue(planMeals.calls.isEmpty())
    }

    @Test
    fun `log_menu_slot on an already-completed slot logs nothing`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val planMeals = RecordingPlanMeals()
        val (executor, repo) = executorWith(planMeals)
        val recipeId = seedNutritiousOmelet(repo)
        val planned = repo.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = recipeId)
        repo.completePlanSlotById(planned.slot.id, atIso = "2026-09-03T12:00:00Z")

        val res = executor.execute(
            call(
                "log_menu_slot",
                buildJsonObject {
                    put("date", "2026-09-03")
                    put("slot", "lunch")
                    put("reason", "ate it")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("nothing logged"))
        assertTrue(planMeals.calls.isEmpty())
    }

    @Test
    fun `add_needed_to_shopping_list stocks the plan range and reports the counts`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val recipeId = seedOmelet(repo)
        repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipeId)

        val res = executor.execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject {
                    put("start_date", "2026-09-03")
                    put("end_date", "2026-09-03")
                    put("reason", "stocking up for the plan")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("1 new"))
        assertTrue(res.contentText.contains("[items: "))
        assertTrue(repo.shoppingItems.value.any { it.reason?.contains("Омлет") == true })
    }

    @Test
    fun `add_needed_to_shopping_list on a covered plan reports so`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val recipeId = seedOmelet(repo)
        repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipeId)
        repo.addItem(
            "Яйца",
            quantity = 5.0,
            actor = HouseholdActor.COACH,
            reason = "stocked",
            atIso = "2026-09-02T09:00:00Z"
        )
        repo.addItem(
            "Молоко",
            quantity = 1.0,
            unit = "l",
            actor = HouseholdActor.COACH,
            reason = "stocked",
            atIso = "2026-09-02T09:00:00Z"
        )

        val res = executor.execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject {
                    put("start_date", "2026-09-03")
                    put("end_date", "2026-09-03")
                    put("reason", "stocking up")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("needs nothing beyond what is already on the Shopping list"))
    }
}
