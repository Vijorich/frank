package app.frank.household

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.tools.ToolConfirmationGate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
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

@RunWith(RobolectricTestRunner::class)
class HouseholdToolExecutorRecipeTest {

    private fun executor(): Pair<HouseholdToolExecutor, HouseholdRepository> {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val repo = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        return HouseholdToolExecutor(repo) to repo
    }

    private fun call(name: String, args: String) =
        ToolCall(id = "t1", function = FunctionCall(name, args))

    private fun createArgs() = buildJsonObject {
        put("title", "Каша")
        putJsonArray("ingredients") {
            addJsonObject {
                put("name", "Молоко")
                put("quantity", 0.5)
                put("unit", "l")
            }
        }
        putJsonArray("steps") { add("Сварить.") }
        put("reason", "user asked to save it")
    }.toString()

    @Test
    fun `create_recipe stores the dish as the coach with the reason`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val res = executor.execute(call("create_recipe", createArgs()))
        assertFalse(res.isError)
        val recipe = repo.recipes.value.single()
        assertEquals("Каша", recipe.title)
        val entry = repo.journal.value.single()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("user asked to save it", entry.reason)
        assertTrue(res.contentText.contains("Каша"))
    }

    @Test
    fun `create_recipe without a reason is an error`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val args = buildJsonObject {
            put("title", "Каша")
            putJsonArray("ingredients") {
                addJsonObject { put("name", "Молоко") }
            }
        }.toString()
        val res = executor.execute(call("create_recipe", args))
        assertTrue(res.isError)
        assertTrue(repo.recipes.value.isEmpty())
    }

    @Test
    fun `get_recipes and get_recipe render the dish`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        executor.execute(call("create_recipe", createArgs()))
        val recipe = repo.recipes.value.single()
        val list = executor.execute(call("get_recipes", "{}"))
        assertFalse(list.isError)
        assertTrue(list.contentText.contains("Каша"))
        assertTrue(list.contentText.contains("1 ingredient"))
        val card = executor.execute(
            call("get_recipe", buildJsonObject { put("recipe_id", recipe.id) }.toString()),
        )
        assertFalse(card.isError)
        assertTrue(card.contentText.contains("Молоко"))
        assertTrue(card.contentText.contains("Сварить."))
        val missing = executor.execute(
            call("get_recipe", buildJsonObject { put("recipe_id", "no-such-id") }.toString()),
        )
        assertTrue(missing.isError)
    }

    @Test
    fun `get_recipes filters by title or ingredient name and summarizes each row`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        repo.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0)),
                steps = listOf("Жарить."),
                servings = 2.0,
                caloriesKcal = 400.0,
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        executor.execute(call("create_recipe", createArgs()))

        val byTitle = executor.execute(
            call("get_recipes", buildJsonObject { put("query", "омл") }.toString()),
        )
        assertFalse(byTitle.isError)
        assertTrue(byTitle.contentText.contains("Recipes matching «омл» (1):"))
        assertTrue(byTitle.contentText.contains("Омлет · 1 ingredient · 2 servings · 200 kcal/serving"))
        assertFalse(byTitle.contentText.contains("Каша"))

        val byIngredient = executor.execute(
            call("get_recipes", buildJsonObject { put("query", "молоко") }.toString()),
        )
        assertTrue(byIngredient.contentText.contains("Каша"))
        assertFalse(byIngredient.contentText.contains("Омлет"))

        val none = executor.execute(
            call("get_recipes", buildJsonObject { put("query", "филе") }.toString()),
        )
        assertEquals("No recipes match «филе».", none.contentText)
    }

    @Test
    fun `delete_recipe removes the dish autonomously with its reason`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        executor.execute(call("create_recipe", createArgs()))
        val recipe = repo.recipes.value.single()
        val res = executor.execute(
            call(
                "delete_recipe",
                buildJsonObject {
                    put("recipe_id", recipe.id)
                    put("reason", "user said so")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertTrue(repo.recipes.value.isEmpty())
        assertEquals("user said so", repo.journal.value.last().reason)
    }

    @Test
    fun `delete_recipe reports the menu-plan slots it cleared`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        executor.execute(call("create_recipe", createArgs()))
        val recipe = repo.recipes.value.single()
        repo.setPlanSlot("2026-11-26", MealSlot.DINNER, recipeId = recipe.id)
        repo.setPlanSlot("2026-11-24", MealSlot.LUNCH, recipeId = recipe.id)
        val res = executor.execute(
            call(
                "delete_recipe",
                buildJsonObject {
                    put("recipe_id", recipe.id)
                    put("reason", "user said so")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertEquals(
            "Deleted recipe: Каша. Its products stay. " +
                "Cleared 2 menu-plan slots: 2026-11-24 lunch, 2026-11-26 dinner.",
            res.contentText,
        )
    }

    @Test
    fun `delete_recipe without planned meals keeps the plain result text`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        executor.execute(call("create_recipe", createArgs()))
        val recipe = repo.recipes.value.single()
        val res = executor.execute(
            call(
                "delete_recipe",
                buildJsonObject {
                    put("recipe_id", recipe.id)
                    put("reason", "user said so")
                }.toString(),
            ),
        )
        assertFalse(res.isError)
        assertEquals("Deleted recipe: Каша. Its products stay.", res.contentText)
    }

    @Test
    fun `delete_recipe with a stale id errors without journaling`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()

        val res = executor.execute(
            call(
                "delete_recipe",
                buildJsonObject { put("recipe_id", "stale"); put("reason", "x") }.toString(),
            ),
        )
        assertTrue(res.isError)
        assertTrue(res.contentText.endsWith("No recipe found: stale."))
        assertTrue(repo.journal.value.isEmpty())
    }

    @Test
    fun `an identical create_recipe without a key is a replay, not a duplicate`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()

        val first = executor.execute(call("create_recipe", createArgs()))
        val replay = executor.execute(call("create_recipe", createArgs()))

        assertFalse(first.isError)
        assertFalse(replay.isError)
        assertEquals(1, repo.recipes.value.size)
        assertEquals(1, repo.journal.value.size)
        assertTrue(replay.contentText.contains("idempotent replay"))
    }

    @Test
    fun `a reworded reason and rounded quantity still replay the same recipe`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val first = buildJsonObject {
            put("title", "Каша")
            putJsonArray("ingredients") {
                addJsonObject { put("name", "Молоко"); put("quantity", 0.3) }
            }
            put("reason", "user asked to save it")
        }.toString()
        val replay = buildJsonObject {
            put("title", "Каша")
            putJsonArray("ingredients") {
                addJsonObject { put("name", "Молоко"); put("quantity", 0.30000000000000004) }
            }
            put("reason", "save the porridge recipe")
        }.toString()

        assertFalse(executor.execute(call("create_recipe", first)).isError)
        val second = executor.execute(call("create_recipe", replay))
        assertFalse(second.isError)
        assertEquals(1, repo.recipes.value.size)
        assertTrue(second.contentText.contains("idempotent replay"))
    }

    @Test
    fun `update_recipe rejects explicit null ingredients and steps with guidance`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        executor.execute(call("create_recipe", createArgs()))
        val recipe = repo.recipes.value.single()

        val nullIngredients = executor.execute(
            call(
                "update_recipe",
                buildJsonObject {
                    put("recipe_id", recipe.id)
                    put("ingredients", JsonNull)
                    put("reason", "clear them")
                }.toString(),
            ),
        )
        assertTrue(nullIngredients.isError)
        assertTrue(nullIngredients.contentText.contains("ingredients must be an array of objects"))
        assertTrue(nullIngredients.contentText.contains("delete the recipe instead"))

        val nullSteps = executor.execute(
            call(
                "update_recipe",
                buildJsonObject {
                    put("recipe_id", recipe.id)
                    put("steps", JsonNull)
                    put("reason", "clear them")
                }.toString(),
            ),
        )
        assertTrue(nullSteps.isError)
        assertTrue(nullSteps.contentText.contains("steps must be an array of strings"))
        assertTrue(nullSteps.contentText.contains("Send [] to remove all steps."))
        assertEquals("Каша", repo.recipes.value.single().title)
    }

    @Test
    fun `recipe nutrition round-trips and get_recipe reports it per serving`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val args = buildJsonObject {
            put("title", "Каша")
            putJsonArray("ingredients") { addJsonObject { put("name", "Молоко") } }
            put("servings", 2.0)
            put("calories_kcal", 400.0)
            put("protein_g", 20.0)
            put("carbs_g", 60.0)
            put("fat_g", 10.0)
            put("fiber_g", 6.0)
            put("sugar_g", 8.0)
            put("sodium_mg", 300.0)
            put("reason", "user gave the numbers")
        }.toString()

        val res = executor.execute(call("create_recipe", args))
        assertFalse(res.isError)
        val recipe = repo.recipes.value.single()
        assertEquals(400.0, recipe.caloriesKcal!!, 0.0)
        assertEquals(20.0, recipe.proteinG!!, 0.0)
        assertEquals(60.0, recipe.carbsG!!, 0.0)
        assertEquals(10.0, recipe.fatG!!, 0.0)
        assertEquals(6.0, recipe.fiberG!!, 0.0)
        assertEquals(8.0, recipe.sugarG!!, 0.0)
        assertEquals(300.0, recipe.sodiumMg!!, 0.0)

        val card = executor.execute(
            call("get_recipe", buildJsonObject { put("recipe_id", recipe.id) }.toString()),
        )
        assertFalse(card.isError)
        assertTrue(
            card.contentText.contains(
                "Per serving: 200 kcal · 10 g protein · 30 g carbs · 5 g fat · 3 g fiber · 4 g sugar · " +
                    "150 mg sodium.",
            ),
        )
    }

    @Test
    fun `update_recipe keeps omitted nutrition and clears it with an explicit null`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val recipe = repo.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput("Молоко")),
                steps = emptyList(),
                servings = 2.0,
                caloriesKcal = 400.0,
                proteinG = 20.0,
                carbsG = 60.0,
                fatG = 10.0,
                fiberG = 6.0,
                sugarG = 8.0,
                sodiumMg = 300.0,
            ),
        ).recipe

        val retitled = executor.execute(
            call(
                "update_recipe",
                buildJsonObject {
                    put("recipe_id", recipe.id)
                    put("title", "Овсянка")
                    put("reason", "user renamed it")
                }.toString(),
            ),
        )
        assertFalse(retitled.isError)
        assertEquals(400.0, repo.recipes.value.single().caloriesKcal!!, 0.0)
        assertEquals(6.0, repo.recipes.value.single().fiberG!!, 0.0)

        val cleared = executor.execute(
            call(
                "update_recipe",
                buildJsonObject {
                    put("recipe_id", recipe.id)
                    put("calories_kcal", JsonNull)
                    put("fat_g", 8.0)
                    put("sodium_mg", JsonNull)
                    put("reason", "user corrected the numbers")
                }.toString(),
            ),
        )
        assertFalse(cleared.isError)
        val updated = repo.recipes.value.single()
        assertEquals(null, updated.caloriesKcal)
        assertEquals(20.0, updated.proteinG!!, 0.0)
        assertEquals(8.0, updated.fatG!!, 0.0)
        assertEquals(8.0, updated.sugarG!!, 0.0)
        assertEquals(null, updated.sodiumMg)
    }
}
