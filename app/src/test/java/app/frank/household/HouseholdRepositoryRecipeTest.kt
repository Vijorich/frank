package app.frank.household

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.tools.Arg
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
class HouseholdRepositoryRecipeTest {

    private fun repo(): HouseholdRepository {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        return HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
    }

    private fun input(
        name: String,
        quantity: Double = 1.0,
        unit: String? = null,
    ) = IngredientInput(name = name, quantity = quantity, unit = unit)

    @Test
    fun `createRecipe stores the dish and journals it`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(input("Яйца", 3.0, "pcs"), input("Молоко", 0.2, "l")),
                steps = listOf("Взбить яйца с молоком.", "Жарить 5 минут."),
                servings = 2.0,
                timeMinutes = 15,
                notes = "На сливочном масле",
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        assertEquals("Омлет", added.recipe.title)
        assertEquals(2, added.recipe.ingredients.size)
        assertEquals(listOf("Взбить яйца с молоком.", "Жарить 5 минут."), added.recipe.steps)
        assertEquals(2.0, added.recipe.servings!!, 0.0)
        assertEquals(15, added.recipe.timeMinutes)
        assertEquals("На сливочном масле", added.recipe.notes)
        assertEquals(2, r.products.value.size)
        assertEquals(1, r.recipes.value.size)
        val entry = r.journal.value.single()
        assertEquals(HouseholdActor.USER, entry.actor)
        assertNull(entry.reason)
        val op = entry.op as ChangeOp.AddRecipe
        assertEquals(added.recipe.id, op.recipe.id)
        assertEquals(2, op.newProducts.size)
    }

    @Test
    fun `ingredients reuse existing products by normalized identity`() {
        val r = repo()
        r.addItem("Молоко", quantity = 1.0, unit = "l", atIso = "2026-09-02T09:00:00Z")
        val milk = r.products.value.single()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input(" молоко ", 0.5, "L")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        assertEquals(1, r.products.value.size)
        assertEquals(milk.id, added.recipe.ingredients.single().productId)
        assertTrue(added.newProducts.isEmpty())
        assertTrue(added.mergeHints.isEmpty())
    }

    @Test
    fun `a look-alike ingredient name returns a merge hint without auto-merging`() {
        val r = repo()
        r.addItem("Молоко", atIso = "2026-09-02T09:00:00Z")
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("молоко 2.5%", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        assertEquals(2, r.products.value.size)
        assertEquals(1, added.mergeHints.size)
        assertEquals("молоко 2.5%", added.mergeHints.single().ingredientName)
        assertEquals("Молоко", added.mergeHints.single().hint.name)
        assertEquals(added.newProducts.single().id, added.mergeHints.single().productId)
    }

    @Test
    fun `recipe validation rejects blank titles and bad ingredients`() {
        val r = repo()
        assertThrows<IllegalArgumentException> {
            r.createRecipe(
                RecipeDraft(
                    title = "   ",
                    ingredients = listOf(input("Молоко")),
                    steps = listOf("Шаг."),
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            r.createRecipe(RecipeDraft(title = "Каша", ingredients = emptyList(), steps = listOf("Шаг.")))
        }
        assertThrows<IllegalArgumentException> {
            r.createRecipe(
                RecipeDraft(
                    title = "Каша",
                    ingredients = listOf(input("   ")),
                    steps = listOf("Шаг."),
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            r.createRecipe(
                RecipeDraft(
                    title = "Каша",
                    ingredients = listOf(input("Молоко", 0.0)),
                    steps = listOf("Шаг."),
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            r.createRecipe(
                RecipeDraft(
                    title = "Каша",
                    ingredients = listOf(input("Молоко")),
                    steps = listOf("   "),
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            r.createRecipe(
                RecipeDraft(
                    title = "Каша",
                    ingredients = listOf(input("Молоко")),
                    steps = listOf("Шаг."),
                    servings = 0.0,
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            r.createRecipe(
                RecipeDraft(
                    title = "Каша",
                    ingredients = listOf(input("Молоко")),
                    steps = listOf("Шаг."),
                    timeMinutes = 0,
                ),
            )
        }
        assertTrue(r.recipes.value.isEmpty())
        assertTrue(r.journal.value.isEmpty())
    }

    @Test
    fun `fractional servings are rejected on create and update`() {
        val r = repo()
        assertThrows<IllegalArgumentException> {
            r.createRecipe(
                RecipeDraft(
                    title = "Каша",
                    ingredients = listOf(input("Молоко")),
                    steps = listOf("Шаг."),
                    servings = 0.5,
                ),
            )
        }
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко")),
                steps = listOf("Шаг."),
                servings = 2.0,
            ),
        )
        assertThrows<IllegalArgumentException> {
            r.updateRecipe(added.recipe.id, RecipePatch(servings = Arg.Value(0.5)))
        }
        assertEquals(2.0, r.recipes.value.single().servings!!, 0.0)
    }

    @Test
    fun `updateRecipe edits fields and journals before and after`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val updated = r.updateRecipe(
            added.recipe.id,
            RecipePatch(
                title = "Овсяная каша",
                steps = listOf("Сварить.", "Добавить масло."),
                servings = Arg.Value(2.0),
            ),
            atIso = "2026-09-02T11:00:00Z",
        )!!
        assertEquals("Овсяная каша", updated.recipe.title)
        assertEquals(2, updated.recipe.steps.size)
        assertEquals(2.0, updated.recipe.servings!!, 0.0)
        val op = r.journal.value.last().op as ChangeOp.UpdateRecipe
        assertEquals("Каша", op.before.title)
        assertEquals("Овсяная каша", op.after.title)
    }

    @Test
    fun `updateRecipe with new ingredient names creates products and reports hints`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val updated = r.updateRecipe(
            added.recipe.id,
            RecipePatch(
                ingredients = listOf(input("Молоко", 0.5, "l"), input("молоко 2.5%", 0.2, "l")),
            ),
            atIso = "2026-09-02T11:00:00Z",
        )!!
        assertEquals(2, updated.recipe.ingredients.size)
        assertEquals(2, r.products.value.size)
        val op = r.journal.value.last().op as ChangeOp.UpdateRecipe
        assertEquals(1, op.newProducts.size)
    }

    @Test
    fun `replaceRecipe writes every field and an identical draft journals nothing`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
                servings = 2.0,
                caloriesKcal = 300.0,
                images = listOf("data:image/png;base64,AAA"),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val draft = RecipeDraft(
            title = "Овсянка",
            ingredients = listOf(input("Молоко", 0.5, "l")),
            steps = listOf("Сварить.", "Подать."),
            servings = 1.0,
            caloriesKcal = 250.0,
        )
        val replaced = r.replaceRecipe(added.recipe.id, draft, atIso = "2026-09-02T11:00:00Z")!!
        assertEquals("Овсянка", replaced.recipe.title)
        assertEquals(listOf("Сварить.", "Подать."), replaced.recipe.steps)
        assertEquals(1.0, replaced.recipe.servings!!, 0.0)
        assertEquals(250.0, replaced.recipe.caloriesKcal!!, 0.0)
        // Full replacement: fields the draft leaves empty are cleared, images too.
        assertNull(replaced.recipe.notes)
        assertTrue(replaced.recipe.images.isEmpty())
        val op = r.journal.value.last().op as ChangeOp.UpdateRecipe
        assertEquals(300.0, op.before.caloriesKcal!!, 0.0)

        val unchanged = r.replaceRecipe(added.recipe.id, draft, atIso = "2026-09-02T12:00:00Z")!!
        assertTrue(unchanged.unchanged)
        assertEquals(2, r.journal.value.size)
    }

    @Test
    fun `updateRecipe on an unknown id returns null without journaling`() {
        val r = repo()
        assertNull(
            r.updateRecipe(
                "no-such-id",
                RecipePatch(title = "X"),
                atIso = "2026-09-02T11:00:00Z",
            ),
        )
        assertTrue(r.journal.value.isEmpty())
    }

    @Test
    fun `deleteRecipe removes the dish but keeps its products`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val removed = r.deleteRecipe(added.recipe.id, atIso = "2026-09-02T11:00:00Z")!!
        assertEquals(added.recipe.id, removed.recipe.id)
        assertTrue(removed.clearedSlots.isEmpty())
        assertTrue(r.recipes.value.isEmpty())
        assertEquals(1, r.products.value.size)
        val op = r.journal.value.last().op as ChangeOp.RemoveRecipe
        assertEquals(added.recipe.id, op.recipe.id)
    }

    @Test
    fun `deleteRecipe returns the menu-plan slots it cleared`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        r.setPlanSlot(
            "2026-09-05", MealSlot.LUNCH,
            recipeId = added.recipe.id, atIso = "2026-09-02T10:00:00Z",
        )
        r.setPlanSlot(
            "2026-09-06", MealSlot.DINNER,
            recipeId = added.recipe.id, atIso = "2026-09-02T10:00:00Z",
        )
        r.setPlanSlot(
            "2026-09-06", MealSlot.BREAKFAST,
            productName = "Яйца", atIso = "2026-09-02T10:00:00Z",
        )

        val removed = r.deleteRecipe(added.recipe.id, atIso = "2026-09-02T11:00:00Z")!!

        assertEquals(
            listOf("2026-09-05" to MealSlot.LUNCH, "2026-09-06" to MealSlot.DINNER),
            removed.clearedSlots.map { it.date to it.slot },
        )
        // The slots survive with a dangling recipe reference (SET NULL), not as deleted rows.
        assertEquals(3, r.menuPlan.value.size)
        assertTrue(r.menuPlan.value.none { it.recipeId == added.recipe.id })
        val op = r.journal.value.last().op as ChangeOp.RemoveRecipe
        assertEquals(removed.clearedSlots, op.clearedPlanSlots)
    }

    @Test
    fun `deleteRecipe on an unknown id returns null without journaling`() {
        val r = repo()
        assertNull(r.deleteRecipe("no-such-id", atIso = "2026-09-02T11:00:00Z"))
        assertTrue(r.journal.value.isEmpty())
    }

    @Test
    fun `rollback of a recipe add removes the dish and the products it created`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val addEntry = r.journal.value.single()
        kotlinx.coroutines.runBlocking { r.rollbackTo(addEntry.id) }
        assertTrue(r.recipes.value.isEmpty())
        assertTrue(r.products.value.isEmpty())
        assertEquals(added.recipe.id, (addEntry.op as ChangeOp.AddRecipe).recipe.id)
    }

    @Test
    fun `rollback of a recipe removal restores the exact dish`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить.", "Подать."),
                servings = 2.0,
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        r.deleteRecipe(added.recipe.id, atIso = "2026-09-02T11:00:00Z")
        val removeEntry = r.journal.value.last()
        kotlinx.coroutines.runBlocking { r.rollbackTo(removeEntry.id) }
        assertEquals(listOf(added.recipe), r.recipes.value)
    }

    @Test
    fun `rollback of a recipe update restores the previous dish`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        r.updateRecipe(
            added.recipe.id,
            RecipePatch(title = "Овсянка"),
            atIso = "2026-09-02T11:00:00Z",
        )
        val updateEntry = r.journal.value.last()
        kotlinx.coroutines.runBlocking { r.rollbackTo(updateEntry.id) }
        assertEquals("Каша", r.recipes.value.single().title)
    }

    @Test
    fun `mergeProducts repoints recipe ingredients and rollback repoints them back`() {
        val r = repo()
        val target = r.addItem("Молоко", atIso = "2026-09-02T09:00:00Z")
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("молоко 2.5%", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val sourceId = added.recipe.ingredients.single().productId
        assertTrue(r.mergeProducts(sourceId, target.product.id, atIso = "2026-09-02T11:00:00Z"))
        assertEquals(target.product.id, r.recipes.value.single().ingredients.single().productId)
        val op = r.journal.value.last().op as ChangeOp.MergeProducts
        assertEquals(1, op.repointedRecipeIngredients.size)
        assertEquals(added.recipe.id, op.repointedRecipeIngredients.single().recipeId)

        kotlinx.coroutines.runBlocking { r.rollbackTo(r.journal.value.last().id) }
        assertEquals(sourceId, r.recipes.value.single().ingredients.single().productId)
    }

    @Test
    fun `coach recipe mutations require a reason and journal the actor`() {
        val r = repo()
        assertThrows<IllegalArgumentException> {
            r.createRecipe(
                RecipeDraft(
                    title = "Каша",
                    ingredients = listOf(input("Молоко")),
                    steps = listOf("Сварить."),
                ),
                actor = HouseholdActor.COACH,
                atIso = "2026-09-02T10:00:00Z",
            )
        }
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко")),
                steps = listOf("Сварить."),
            ),
            actor = HouseholdActor.COACH,
            reason = "user asked to save it",
            atIso = "2026-09-02T10:00:00Z",
        )
        assertNotNull(added.recipe.id)
        val entry = r.journal.value.single()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("user asked to save it", entry.reason)
        assertThrows<IllegalArgumentException> {
            r.deleteRecipe(
                added.recipe.id,
                actor = HouseholdActor.COACH,
                atIso = "2026-09-02T11:00:00Z"
            )
        }
    }

    @Test
    fun `idempotent replays dedupe without new journal entries`() {
        val r = repo()
        val first = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко")),
                steps = listOf("Сварить."),
            ),
            actor = HouseholdActor.COACH,
            reason = "user asked",
            idempotencyKey = "r1",
            atIso = "2026-09-02T10:00:00Z",
        )
        val replay = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко")),
                steps = listOf("Сварить."),
            ),
            actor = HouseholdActor.COACH,
            reason = "user asked",
            idempotencyKey = "r1",
            atIso = "2026-09-02T10:01:00Z",
        )
        assertFalse(first.deduplicated)
        assertTrue(replay.deduplicated)
        assertEquals(first.recipe.id, replay.recipe.id)
        assertEquals(1, r.recipes.value.size)
        assertEquals(1, r.journal.value.size)
    }

    @Test
    fun `the favorite mark persists through a store reload`() {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val store = TestStores.household(TestDb.forDir(dir))
        val first = HouseholdRepository(store)
        val added = first.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
                servings = 2.0,
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        first.setRecipeFavorite(added.recipe.id, true)
        kotlinx.coroutines.runBlocking { store.flush() }

        val second = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        val recipe = second.recipes.value.single()
        assertEquals("Каша", recipe.title)
        assertTrue(recipe.isFavorite)
        assertEquals("Молоко", second.productById(recipe.ingredients.single().productId)!!.name)
    }

    @Test
    fun `setRecipeFavorite is a one-tap mark with no journal entry`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        val journalSize = r.journal.value.size

        val marked = r.setRecipeFavorite(added.recipe.id, true)
        assertTrue(marked!!.isFavorite)
        assertTrue(r.recipes.value.single().isFavorite)
        // No Undo snackbar for a star: it must not displace the last real edit's undo.
        assertEquals(journalSize, r.journal.value.size)

        // Repeating the same value is a no-op, and an unknown id is not an error.
        r.setRecipeFavorite(added.recipe.id, true)
        assertTrue(r.recipes.value.single().isFavorite)
        assertNull(r.setRecipeFavorite("missing", true))

        assertFalse(r.setRecipeFavorite(added.recipe.id, false)!!.isFavorite)
        assertFalse(r.recipes.value.single().isFavorite)
    }

    @Test
    fun `editing a favorite keeps the mark`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        r.setRecipeFavorite(added.recipe.id, true)
        val updated = r.replaceRecipe(
            added.recipe.id,
            RecipeDraft(
                title = "Овсянка",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить.", "Подать."),
            ),
            atIso = "2026-09-02T11:00:00Z",
        )
        assertTrue(updated!!.recipe.isFavorite)
        assertTrue(r.recipes.value.single().isFavorite)
    }

    @Test
    fun `undoing an edit does not clear a mark applied after it`() {
        val r = repo()
        val added = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(input("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        )
        r.updateRecipe(
            added.recipe.id,
            RecipePatch(title = "Овсянка"),
            atIso = "2026-09-02T11:00:00Z",
        )
        val editEntry = r.journal.value.last()
        // The star is not journaled, so it must not be swallowed by the edit's inverse.
        r.setRecipeFavorite(added.recipe.id, true)

        kotlinx.coroutines.runBlocking { r.rollbackTo(editEntry.id) }

        assertEquals("Каша", r.recipes.value.single().title)
        assertTrue(r.recipes.value.single().isFavorite)
    }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return
            throw AssertionError("Expected ${T::class.simpleName}, got ${e::class.simpleName}", e)
        }
        throw AssertionError("Expected ${T::class.simpleName}, nothing was thrown")
    }
}
