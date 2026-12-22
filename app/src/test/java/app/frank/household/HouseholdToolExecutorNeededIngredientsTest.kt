package app.frank.household

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class HouseholdToolExecutorNeededIngredientsTest {

    private fun executor(): Pair<HouseholdToolExecutor, HouseholdRepository> {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val repo = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        return HouseholdToolExecutor(repo) to repo
    }

    private fun call(name: String, args: String) =
        ToolCall(id = "t1", function = FunctionCall(name, args))

    private fun seed(): Pair<HouseholdRepository, String> {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val repo = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        val added = repo.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0), IngredientInput("Молоко", 0.2, "l")),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        return repo to added.recipe.id
    }

    private fun executorFor(repo: HouseholdRepository) = HouseholdToolExecutor(repo)

    @Test
    fun `get_needed_ingredients renders amounts and on-list flags`() = runTest {
        val (repo, id) = seed()
        repo.addItem("Яйца", quantity = 2.0, atIso = "2026-09-02T09:30:00Z")
        val res = executorFor(repo).execute(
            call("get_needed_ingredients", buildJsonObject { put("recipe_id", id) }.toString()),
        )
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("Омлет"))
        assertTrue(res.contentText.contains("Яйца"))
        assertTrue(res.contentText.contains("need 3"))
        assertTrue(res.contentText.contains("on the Shopping list 2; short 1"))
        assertTrue(res.contentText.contains("Молоко"))
        assertTrue(res.contentText.contains("not on the Shopping list; short 0.2 l"))
    }

    @Test
    fun `add_needed_to_shopping_list stores the lines as the coach with the reason`() = runTest {
        val (repo, id) = seed()
        val executor = executorFor(repo)
        val res = executor.execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject {
                    put("recipe_id", id); put(
                    "reason",
                    "cooking tonight"
                )
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        val items = repo.shoppingItems.value.filter { !it.isPurchased }
        assertEquals(2, items.size)
        items.forEach {
            assertEquals(HouseholdActor.COACH, it.addedBy)
            assertTrue(it.reason!!.contains("Омлет"))
        }
        val entry = repo.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertTrue(res.contentText.contains("Омлет"))
    }

    @Test
    fun `add_needed_to_shopping_list skips ingredients already on the list`() = runTest {
        val (repo, id) = seed()
        repo.addItem("Яйца", quantity = 2.0, atIso = "2026-09-02T09:30:00Z")
        val res = executorFor(repo).execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject {
                    put("recipe_id", id); put(
                    "reason",
                    "cooking tonight"
                )
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        val names = repo.shoppingItems.value.filter { !it.isPurchased }
            .map { repo.productById(it.productId)!!.name }.toSet()
        assertEquals(setOf("Яйца", "Молоко"), names)
    }

    @Test
    fun `add_needed_to_shopping_list without a reason is an error`() = runTest {
        val (repo, id) = seed()
        val res = executorFor(repo).execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject { put("recipe_id", id) }.toString()
            ),
        )
        assertTrue(res.isError)
        assertTrue(repo.shoppingItems.value.isEmpty())
    }

    @Test
    fun `unknown recipe ids are errors and store nothing`() = runTest {
        val (executor, repo) = executor()
        val read = executor.execute(
            call("get_needed_ingredients", buildJsonObject { put("recipe_id", "nope") }.toString()),
        )
        assertTrue(read.isError)
        val add = executor.execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject { put("recipe_id", "nope"); put("reason", "x") }.toString(),
            ),
        )
        assertTrue(add.isError)
        assertTrue(repo.shoppingItems.value.isEmpty())
        assertTrue(repo.journal.value.isEmpty())
    }

    @Test
    fun `add_needed_to_shopping_list covers a plan range and reports the counts`() = runTest {
        val (repo, id) = seed()
        repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = id)
        val res = executorFor(repo).execute(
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
        assertTrue(res.contentText.contains("for the Menu plan"))
        assertTrue(res.contentText.contains("2 new"))
        val items = repo.shoppingItems.value.filter { !it.isPurchased }
        assertEquals(2, items.size)
        assertTrue(items.all { it.reason!!.contains("stocking up for the plan") })
        assertTrue(items.all { it.reason!!.contains("Омлет") })
    }

    @Test
    fun `add_needed_to_shopping_list tops up the shortfall when the plan grows`() = runTest {
        val (repo, id) = seed()
        repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = id)
        val executor = executorFor(repo)
        val first = executor.execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject {
                    put("start_date", "2026-09-03")
                    put("end_date", "2026-09-04")
                    put("reason", "stocking up for the plan")
                }.toString(),
            ),
        )
        assertFalse(first.isError)
        val initial = repo.shoppingItems.value.filter { !it.isPurchased }
        assertEquals(2, initial.size)
        assertEquals(3.0, initial.single { repo.productById(it.productId)!!.name == "Яйца" }.quantity, 0.0)

        repo.setPlanSlot("2026-09-04", MealSlot.BREAKFAST, recipeId = id)
        val second = executor.execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject {
                    put("start_date", "2026-09-03")
                    put("end_date", "2026-09-04")
                    put("reason", "plan grew")
                }.toString(),
            ),
        )
        assertFalse(second.isError)
        val eggs = repo.shoppingItems.value.single {
            !it.isPurchased && repo.productById(it.productId)!!.name == "Яйца"
        }
        assertEquals(6.0, eggs.quantity, 0.0)
        val milk = repo.shoppingItems.value.single {
            !it.isPurchased && repo.productById(it.productId)!!.name == "Молоко"
        }
        assertEquals(0.4, milk.quantity, 1e-9)
    }

    @Test
    fun `the merged add tool rejects mixed scopes and accepts a one-sided plan range`() = runTest {
        val (repo, id) = seed()
        repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = id)
        val executor = executorFor(repo)

        val mixed = executor.execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject {
                    put("recipe_id", id)
                    put("start_date", "2026-09-03")
                    put("reason", "x")
                }.toString(),
            ),
        )
        assertTrue(mixed.isError)
        assertTrue(mixed.contentText.contains("not both"))
        assertTrue(repo.shoppingItems.value.isEmpty())

        val startOnly = executor.execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject { put("start_date", "2026-09-03"); put("reason", "from today on") }
                    .toString(),
            ),
        )
        assertFalse(startOnly.isError)
        assertTrue(startOnly.contentText.contains("for the Menu plan"))
        assertEquals(2, repo.shoppingItems.value.size)
    }

    @Test
    fun `add_needed_to_shopping_list covers the whole plan when no scope is given`() = runTest {
        val (repo, id) = seed()
        repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = id)
        val res = executorFor(repo).execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject { put("reason", "stocking up for the plan") }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("for the Menu plan"))
        assertEquals(2, repo.shoppingItems.value.size)
    }

    @Test
    fun `get_needed_ingredients aggregates the plan and marks coverage`() = runTest {
        val (repo, id) = seed()
        repo.addItem("Яйца", quantity = 2.0, atIso = "2026-09-02T09:30:00Z")
        repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = id)
        repo.setPlanSlot("2026-09-04", MealSlot.BREAKFAST, recipeId = id)

        val res = executorFor(repo).execute(
            call(
                "get_needed_ingredients",
                buildJsonObject {
                    put("start_date", "2026-09-03"); put("end_date", "2026-09-04")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertTrue(res.contentText.startsWith("«Menu plan» needs (2):"))
        assertTrue(res.contentText.contains("- Яйца · need 6 · on the Shopping list 2; short 4"))
        assertTrue(res.contentText.contains("- Молоко · need 0.4 l · not on the Shopping list; short 0.4 l"))
    }

    @Test
    fun `get_needed_ingredients reads the whole plan with no scope arguments`() = runTest {
        val (repo, id) = seed()
        repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = id)
        repo.setPlanSlot("2026-09-04", MealSlot.BREAKFAST, recipeId = id)

        val res = executorFor(repo).execute(
            call("get_needed_ingredients", buildJsonObject { }.toString()),
        )
        assertFalse(res.isError)
        assertTrue(res.contentText.startsWith("«Menu plan» needs (2):"))
        assertTrue(res.contentText.contains("- Яйца · need 6 · not on the Shopping list; short 6"))
    }

    @Test
    fun `get_needed_ingredients rejects a mixed recipe and plan scope`() = runTest {
        val (repo, id) = seed()
        repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = id)
        val res = executorFor(repo).execute(
            call(
                "get_needed_ingredients",
                buildJsonObject { put("recipe_id", id); put("start_date", "2026-09-03") }.toString(),
            ),
        )
        assertTrue(res.isError)
        assertTrue(res.contentText.contains("not both"))
    }

    @Test
    fun `get_needed_ingredients reads a recipe scope`() = runTest {
        val (repo, id) = seed()
        val res = executorFor(repo).execute(
            call(
                "get_needed_ingredients",
                buildJsonObject { put("recipe_id", id) }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertTrue(res.contentText.startsWith("«Омлет» needs (2):"))
    }

    @Test
    fun `completed plan slots are not shopped for again`() = runTest {
        val (repo, id) = seed()
        val planned = repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = id)
        repo.completePlanSlotById(planned.slot.id)
        val executor = executorFor(repo)

        val read = executor.execute(
            call(
                "get_needed_ingredients",
                buildJsonObject {
                    put("start_date", "2026-09-03"); put("end_date", "2026-09-03")
                }.toString(),
            ),
        )
        assertFalse(read.isError)
        assertEquals("«Menu plan» needs nothing in that range.", read.contentText)

        val wholePlan = executor.execute(
            call("get_needed_ingredients", buildJsonObject { }.toString()),
        )
        assertFalse(wholePlan.isError)
        assertEquals("«Menu plan» needs nothing.", wholePlan.contentText)

        val add = executor.execute(
            call(
                "add_needed_to_shopping_list",
                buildJsonObject {
                    put("start_date", "2026-09-03")
                    put("end_date", "2026-09-03")
                    put("reason", "stocking up")
                }.toString(),
            ),
        )
        assertFalse(add.isError)
        assertTrue(add.contentText.contains("needs nothing beyond what is already on the Shopping list"))
        assertTrue(repo.shoppingItems.value.isEmpty())
    }
}
