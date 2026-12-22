package app.frank.household

import app.frank.db.TestDb
import app.frank.db.TestStores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class NeededIngredientsTest {

    private fun repo(): HouseholdRepository {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        return HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
    }

    private fun input(
        name: String,
        quantity: Double = 1.0,
        unit: String? = null,
    ) = IngredientInput(name = name, quantity = quantity, unit = unit)

    private fun HouseholdRepository.activeItems() = shoppingItems.value.filter { !it.isPurchased }

    @Test
    fun `an empty shopping list leaves every ingredient needed in full`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(input("Яйца", 3.0), input("Молоко", 0.2, "l")),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val needed = r.computeNeededIngredients(added.recipe.id)!!
        assertEquals(2, needed.size)
        val eggs = needed.first { it.productName == "Яйца" }
        assertEquals(3.0, eggs.quantity, 0.0)
        assertFalse(eggs.onList)
        val milk = needed.first { it.productName == "Молоко" }
        assertEquals(0.2, milk.quantity, 0.0)
        assertEquals("l", milk.unit)
        assertFalse(milk.onList)
    }

    @Test
    fun `an active list row covers only its quantity and the add tops up the shortfall`() {
        val r = repo()
        r.addItem("Яйца", quantity = 2.0, atIso = "2026-09-02T09:00:00Z")
        val added = r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(input("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val needed = r.computeNeededIngredients(added.recipe.id)!!
        assertEquals(1, needed.size)
        assertFalse(needed.single().onList)
        assertEquals(2.0, needed.single().coveredQuantity, 0.0)
        assertEquals(1.0, needed.single().shortfallQuantity, 0.0)

        val result =
            r.addRecipeIngredientsToShoppingList(added.recipe.id, atIso = "2026-09-02T11:00:00Z")!!
        assertFalse(result.allOnList)
        assertEquals(0, result.newCount)
        assertEquals(1, result.mergedCount)
        assertEquals(1, r.activeItems().size)
        assertEquals(3.0, r.activeItems().single().quantity, 0.0)
    }

    @Test
    fun `purchased rows do not cover the need`() {
        val r = repo()
        val bought = r.addItem("Яйца", quantity = 2.0, atIso = "2026-09-02T09:00:00Z")
        r.purchaseItem(bought.item.id, atIso = "2026-09-02T09:30:00Z")
        val added = r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(input("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val needed = r.computeNeededIngredients(added.recipe.id)!!
        assertFalse(needed.single().onList)
        val result =
            r.addRecipeIngredientsToShoppingList(added.recipe.id, atIso = "2026-09-02T11:00:00Z")!!
        assertEquals(1, result.newCount)
    }

    @Test
    fun `every generated item carries a reason naming the recipe`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(input("Яйца", 3.0), input("Молоко", 0.2, "l")),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        r.addRecipeIngredientsToShoppingList(added.recipe.id, atIso = "2026-09-02T11:00:00Z")
        val items = r.activeItems()
        assertEquals(2, items.size)
        items.forEach {
            assertTrue(
                "reason must name the recipe: ${it.reason}",
                it.reason!!.contains("Омлет")
            )
        }

        val r2 = repo()
        val second = r2.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Овсянка", 80.0, "g")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        r2.addRecipeIngredientsToShoppingList(
            second.recipe.id,
            actor = HouseholdActor.COACH,
            reason = "stocking up for the week",
            atIso = "2026-09-02T11:00:00Z",
        )
        val item = r2.activeItems().single()
        assertTrue(item.reason!!.contains("stocking up for the week"))
        assertTrue("reason must name the recipe: ${item.reason}", item.reason.contains("Каша"))
        val entry = r2.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals(item.reason, entry.reason)
    }

    @Test
    fun `one add journals one entry per needed line and rollback inverts them`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(input("Яйца", 3.0), input("Молоко", 0.2, "l")),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val journalBefore = r.journal.value.size
        r.addRecipeIngredientsToShoppingList(added.recipe.id, atIso = "2026-09-02T11:00:00Z")
        assertEquals(journalBefore + 2, r.journal.value.size)
        assertTrue(r.journal.value.takeLast(2).all { it.op is ChangeOp.AddItem })
        assertEquals(2, r.activeItems().size)

        kotlinx.coroutines.runBlocking { r.rollbackTo(r.journal.value[journalBefore].id) }
        assertTrue(r.activeItems().isEmpty())
    }

    @Test
    fun `an unknown recipe returns null without journaling`() {
        val r = repo()
        assertNull(r.computeNeededIngredients("no-such-id"))
        assertNull(
            r.addRecipeIngredientsToShoppingList(
                "no-such-id",
                atIso = "2026-09-02T11:00:00Z"
            )
        )
        assertTrue(r.journal.value.isEmpty())
    }

    @Test
    fun `a coach add without a reason is refused`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(input("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        try {
            r.addRecipeIngredientsToShoppingList(added.recipe.id, actor = HouseholdActor.COACH)
            throw AssertionError("Expected IllegalArgumentException, nothing was thrown")
        } catch (e: IllegalArgumentException) {
        }
        assertTrue(r.activeItems().isEmpty())
        assertEquals(1, r.journal.value.size)
    }

    @Test
    fun `plan needs scales recipe servings and converts compatible g and kg quantities`() {
        val r = repo()
        val recipe = r.createRecipe(
            RecipeDraft(
                title = "Блины",
                ingredients = listOf(IngredientInput("Мука", 500.0, "g")),
                steps = listOf("Жарить."),
                servings = 2.0,
            ),
        ).recipe
        r.addItem("Мука", quantity = 0.4, unit = "kg")
        r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipe.id, quantity = 1.0)

        val needed = r.computePlanNeeds("2026-09-03", "2026-09-03").single()
        assertEquals(250.0, needed.quantity, 1e-9)
        assertEquals(400.0, needed.coveredQuantity, 1e-9)
        assertTrue(needed.onList)
        assertEquals(0.0, needed.shortfallQuantity, 1e-9)

        r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipe.id, quantity = 2.0)
        r.updateItemQuantity(r.activeItems().single().id, 0.4, "kg")
        val whole = r.computePlanNeeds("2026-09-03", "2026-09-03").single()
        assertEquals(500.0, whole.quantity, 1e-9)
        assertEquals(100.0, whole.shortfallQuantity, 1e-9)
        r.addPlanNeedsToShoppingList("2026-09-03", "2026-09-03")
        val row = r.activeItems().single()
        assertEquals("kg", row.unit)
        assertEquals(0.5, row.quantity, 1e-9)
    }

    @Test
    fun `unitless rows resolve to the product default unit for coverage and merge`() {
        val r = repo()
        // Create the catalog product with defaultUnit "pcs", then replace its list row
        // with a unit-less row (as a coach/ingredient addition without a unit does).
        val created = r.addItem("Яйца", quantity = 10.0, unit = "pcs")
        r.purchaseItem(created.item.id)
        r.addItem("Яйца", quantity = 2.0)
        val recipe = r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(input("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
        ).recipe

        val need = r.computeNeededIngredients(recipe.id)!!.single()
        assertEquals(2.0, need.coveredQuantity, 0.0)
        assertEquals(1.0, need.shortfallQuantity, 0.0)
        assertFalse(need.onList)

        val added = r.addRecipeIngredientsToShoppingList(recipe.id)!!
        assertEquals(1, added.mergedCount)
        val active = r.activeItems().single()
        assertEquals(3.0, active.quantity, 0.0)
        assertNull(active.unit)
        assertTrue(r.computeNeededIngredients(recipe.id)!!.single().onList)
    }

    @Test
    fun `needed lines survive a store reload`() {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val store = TestStores.household(TestDb.forDir(dir))
        val first = HouseholdRepository(store)
        first.addItem("Яйца", quantity = 2.0, atIso = "2026-09-02T09:00:00Z")
        val added = first.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(input("Яйца", 3.0), input("Молоко", 0.2, "l")),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        kotlinx.coroutines.runBlocking { store.flush() }

        val second = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        val needed = second.computeNeededIngredients(added.recipe.id)!!
        val eggs = needed.first { it.productName == "Яйца" }
        assertFalse(eggs.onList)
        assertEquals(2.0, eggs.coveredQuantity, 0.0)
        assertEquals(1.0, eggs.shortfallQuantity, 0.0)
        assertFalse(needed.first { it.productName == "Молоко" }.onList)
        assertNotNull(second.recipeById(added.recipe.id))
    }
}
