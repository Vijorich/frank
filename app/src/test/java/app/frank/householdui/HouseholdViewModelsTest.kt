package app.frank.householdui

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.frank.awaitUntil
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.HouseholdActor
import app.frank.household.HouseholdRepository
import app.frank.household.IngredientInput
import app.frank.household.IngredientMergeHint
import app.frank.household.MealSlot
import app.frank.household.RecipeDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * Backfilled Turbine coverage for the householdui ViewModels. Every test
 * subscribes to [state] first: `stateIn(WhileSubscribed)` otherwise never
 * starts the upstream combine. VM actions that write to a store first produce
 * an intermediate emission with the dialogs unchanged, so assertions wait
 * with [awaitUntil] instead of a single awaitItem.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdViewModelsTest {

    private val main = UnconfinedTestDispatcher()
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.now(zone).toString()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun householdRepo() = HouseholdRepository(TestStores.household(TestDb.inMemory()))

    private fun recipe(household: HouseholdRepository, title: String = "Омлет") =
        household.createRecipe(
            RecipeDraft(
                title = title,
                ingredients = listOf(IngredientInput("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
        ).recipe


    @Test
    fun `recipe detail initial state includes products before collection`() {
        val repo = householdRepo()
        val saved = recipe(repo)
        val vm = RecipeDetailViewModel(RecipeDetailScreenDeps(repo), saved.id)

        assertEquals(repo.products.value, vm.state.value.products)
    }

    @Test
    fun `recipe detail addIngredients emits journal undo effect`() = runTest {
        val repo = householdRepo()
        val r = recipe(repo)
        val vm = RecipeDetailViewModel(RecipeDetailScreenDeps(repo), r.id)

        vm.state.test {
            awaitItem()
            vm.effects.test {
                vm.addIngredientsToShoppingList()
                assertTrue(awaitItem() is RecipeDetailEffect.JournalUndo)
                cancelAndIgnoreRemainingEvents()
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `recipe detail planTo plans the slot and emits the planned effect`() = runTest {
        val repo = householdRepo()
        val r = recipe(repo)
        val vm = RecipeDetailViewModel(RecipeDetailScreenDeps(repo), r.id)

        vm.state.test {
            awaitItem()
            vm.openPlanning()
            awaitUntil { it.planning }

            vm.effects.test {
                vm.planTo(LocalDate.now(zone), MealSlot.DINNER)
                val effect = awaitItem()
                assertTrue(effect is RecipeDetailEffect.Planned)
                val marks = (effect as RecipeDetailEffect.Planned).marks
                assertTrue(marks.after > marks.before)
                cancelAndIgnoreRemainingEvents()
            }
            awaitUntil { !it.planning }
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(r.id, repo.planFor(LocalDate.now(zone).toString()).single().recipeId)
    }

    @Test
    fun `recipe detail delete removes the recipe and emits the undo payload`() = runTest {
        val repo = householdRepo()
        val r = recipe(repo)
        val vm = RecipeDetailViewModel(RecipeDetailScreenDeps(repo), r.id)

        vm.effects.test {
            vm.delete()
            val effect = awaitItem()
            assertTrue(effect is RecipeDetailEffect.Deleted)
            assertEquals("Омлет", (effect as RecipeDetailEffect.Deleted).deleted.title)
            assertTrue(repo.recipes.value.none { it.id == r.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `shopping list initial state includes current items before collection`() {
        val repo = householdRepo()
        val active = repo.addItem("Хлеб", 1.0, "pc", actor = HouseholdActor.USER).item
        val purchased = repo.addItem("Молоко", 1.0, "l", actor = HouseholdActor.USER).item
        repo.purchaseItem(purchased.id)

        val state = ShoppingListViewModel(ShoppingListScreenDeps(repo)).state.value

        assertEquals(listOf(active.id), state.active.map { it.id })
        assertEquals(listOf(purchased.id), state.purchased.map { it.id })
        assertEquals(repo.products.value, state.products)
    }

    @Test
    fun `shopping list toggle and dialogs`() = runTest {
        val repo = householdRepo()
        val bread = repo.addItem("Хлеб", 1.0, "pc", actor = HouseholdActor.USER)
        val item = bread.item
        val vm = ShoppingListViewModel(ShoppingListScreenDeps(repo))

        vm.state.test {
            awaitItem()
            vm.togglePurchased(item, checked = true)
            awaitUntil { s -> s.purchased.any { it.id == item.id } }

            vm.setAdding(true)
            awaitUntil { it.adding }

            vm.addItem("Молоко", 2.0, "l")
            val afterAdd = awaitUntil { !it.adding }
            val milkProductId = afterAdd.active.single { it.id != item.id }.productId
            assertEquals("Молоко", afterAdd.products.first { it.id == milkProductId }.name)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `shopping list reorder delegates to repo`() = runTest {
        val repo = householdRepo()
        val first = repo.addItem("Хлеб", 1.0, "pc", actor = HouseholdActor.USER).item
        val second = repo.addItem("Молоко", 1.0, "l", actor = HouseholdActor.USER).item
        val vm = ShoppingListViewModel(ShoppingListScreenDeps(repo))

        vm.state.test {
            awaitItem()
            assertTrue(vm.reorder(listOf(second.id, first.id)))
            awaitUntil { it.active.map { item -> item.id } == listOf(second.id, first.id) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `shopping list reorder absorbs an item that landed mid-drag`() = runTest {
        val repo = householdRepo()
        val first = repo.addItem("Хлеб", 1.0, "pc", actor = HouseholdActor.USER).item
        val second = repo.addItem("Молоко", 1.0, "l", actor = HouseholdActor.USER).item
        val vm = ShoppingListViewModel(ShoppingListScreenDeps(repo))

        vm.state.test {
            awaitItem()
            // The drag captured [second, first]; a concurrent write landed before release.
            val third = repo.addItem("Яйца", 6.0, "pc", actor = HouseholdActor.USER).item
            assertTrue(vm.reorder(listOf(second.id, first.id)))
            awaitUntil {
                it.active.map { item -> item.id } == listOf(
                    second.id,
                    first.id,
                    third.id
                )
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `menu plan edit slot round trip and stock-up outcome with undo window`() = runTest {
        val repo = householdRepo()
        val r = recipe(repo)
        repo.setPlanSlot(today, MealSlot.BREAKFAST, recipeId = r.id)
        val vm = MenuPlanViewModel(MenuPlanScreenDeps(repo, null, zone = { zone }))

        vm.state.test {
            awaitItem()
            val entry = repo.planFor(today).single()
            vm.editSlot(entry.id)
            awaitUntil { it.editingId == entry.id }

            vm.dismissEditing()
            awaitUntil { it.editingId == null }

            vm.stockUps.test {
                val mark = journalMark(repo)
                vm.addMissing("menu plan")
                val outcome = awaitItem()
                assertEquals(mark, outcome.marks!!.before)
                assertTrue(outcome.marks.after > outcome.marks.before)
                assertFalse(outcome.result.allOnList)
                assertEquals(1, outcome.result.newCount)
                cancelAndIgnoreRemainingEvents()
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `recipe detail stock-up result clears on the next detail action`() = runTest {
        val repo = householdRepo()
        val r = recipe(repo)
        val vm = RecipeDetailViewModel(RecipeDetailScreenDeps(repo), r.id)

        vm.state.test {
            awaitItem()
            vm.addIngredientsToShoppingList()
            awaitUntil { it.ingredientsAdded != null }

            vm.openPlanning()
            awaitUntil { it.ingredientsAdded == null && it.planning }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `single merge hint keeps the dialog when the merge no longer resolves`() {
        val repo = householdRepo()
        val looksLike = repo.addItem("Йогурт", 1.0, "pc", actor = HouseholdActor.USER).product
        // Containment is what raises the hint ("Йогурт" inside "Йогурт питьевой").
        val created = repo.addItem("Йогурт питьевой", 1.0, "l", actor = HouseholdActor.USER)
        val holder = SingleMergeHint(repo)
        holder.show(created)
        assertEquals(created.product.id, holder.state.value?.created?.id)

        // A concurrent merge removed the just-created product before the user tapped Merge.
        assertTrue(repo.mergeProducts(created.product.id, looksLike.id, HouseholdActor.USER))
        assertFalse(holder.merge(created.product, looksLike))
        assertEquals(created.product.id, holder.state.value?.created?.id)
    }

    @Test
    fun `merge hint queue keeps the top hint when the merge no longer resolves`() {
        val repo = householdRepo()
        val looksLike = repo.addItem("Творог", 1.0, "pc", actor = HouseholdActor.USER).product
        val created = repo.addItem("Творожок", 1.0, "pc", actor = HouseholdActor.USER).product
        val queue = MergeHintQueue(repo)
        queue.show(listOf(created), listOf(IngredientMergeHint("Творожок", looksLike, created.id)))

        assertTrue(repo.mergeProducts(created.id, looksLike.id, HouseholdActor.USER))
        assertFalse(queue.mergeTop())
        assertEquals(1, queue.state.value.size)
    }

    @Test
    fun `recipe editor identity survives a VM recreation through the saved state`() = runTest {
        val repo = householdRepo()
        val saved = recipe(repo, "Сырники")
        val handle = SavedStateHandle()
        val first = RecipesViewModel(RecipesScreenDeps(repo), handle)
        first.setAdding(true)
        first.editRecipe(saved)

        val second = RecipesViewModel(RecipesScreenDeps(repo), handle)
        second.state.test {
            val restored = awaitUntil { it.editing != null }
            assertEquals(saved.id, restored.editing?.id)
            assertTrue(restored.adding)
            cancelAndIgnoreRemainingEvents()
        }

        second.setAdding(false)
        second.editRecipe(null)
        val third = RecipesViewModel(RecipesScreenDeps(repo), handle)
        third.state.test {
            val clean = awaitUntil { !it.adding && it.editing == null }
            assertNull(clean.editing)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `recipes create via draft closes the add dialog and a delete is undo-first`() = runTest {
        val repo = householdRepo()
        val vm = RecipesViewModel(RecipesScreenDeps(repo), SavedStateHandle())

        vm.state.test {
            awaitItem()
            vm.setAdding(true)
            awaitUntil { it.adding }

            vm.create(
                RecipeDraft(
                    title = "Сырники",
                    ingredients = listOf(IngredientInput("Творог", 200.0)),
                    steps = listOf("Жарить."),
                    servings = 2.0,
                    timeMinutes = 20,
                    notes = null,
                    images = emptyList(),
                    caloriesKcal = null,
                    proteinG = null,
                    carbsG = null,
                    fatG = null,
                    fiberG = null,
                    sugarG = null,
                    sodiumMg = null,
                ),
            )
            val afterCreate = awaitUntil { !it.adding }
            val created = afterCreate.recipes.single { it.title == "Сырники" }
            assertEquals(listOf("Жарить."), created.steps)

            // §5.7: the delete happens immediately and the effect carries the
            // journal window that restores it.
            vm.delete(created)
            awaitUntil { s -> s.recipes.none { it.id == created.id } }
            cancelAndIgnoreRemainingEvents()
        }

        vm.effects.test {
            val effect = awaitItem()
            assertEquals("Сырники", effect.title)
            repo.rollbackRange(effect.marks.before, effect.marks.after)
        }
        assertEquals("Сырники", repo.recipes.value.single().title)
    }

    @Test
    fun `merge hint queue mergeTop merges products and drains from the top`() {
        val repo = householdRepo()
        val looksLike = repo.addItem("Творог", 1.0, "pc", actor = HouseholdActor.USER).product
        val created = repo.addItem("Творожок", 1.0, "pc", actor = HouseholdActor.USER).product
        val queue = MergeHintQueue(repo)
        queue.show(
            newProducts = listOf(created),
            hints = listOf(IngredientMergeHint("Творожок", looksLike, created.id)),
        )
        assertEquals("Творожок", queue.state.value.single().created.name)
        assertEquals(looksLike.id, queue.state.value.single().looksLike.id)

        queue.mergeTop()
        assertEquals(0, queue.state.value.size)
        assertNull(repo.products.value.firstOrNull { it.id == created.id })

        val looksLike2 = repo.addItem("Кефир", 1.0, "l", actor = HouseholdActor.USER).product
        val second = repo.addItem("Кефирчик", 1.0, "l", actor = HouseholdActor.USER).product
        queue.show(listOf(second), listOf(IngredientMergeHint("Кефирчик", looksLike2, second.id)))
        assertEquals(1, queue.state.value.size)
        queue.keepTop()
        assertEquals(0, queue.state.value.size)
        assertNotNull(repo.products.value.firstOrNull { it.id == second.id })
    }

    @Test
    fun `single merge hint show dismiss and merge`() {
        val repo = householdRepo()
        val holder = SingleMergeHint(repo)
        val noHint = repo.addItem("Хлеб", 1.0, "pc", actor = HouseholdActor.USER)
        holder.show(noHint)
        assertNull(holder.state.value)

        val looksLike = repo.addItem("Йогурт", 1.0, "pc", actor = HouseholdActor.USER).product
        val withHint = repo.addItem("Йогурт питьевой", 1.0, "l", actor = HouseholdActor.USER)
        holder.show(withHint)
        assertEquals(withHint.product.id, holder.state.value?.created?.id)
        assertEquals(looksLike.id, holder.state.value?.looksLike?.id)

        holder.dismiss()
        assertNull(holder.state.value)

        holder.show(withHint)
        holder.merge(withHint.product, looksLike)
        assertNull(repo.products.value.firstOrNull { it.id == withHint.product.id })
        assertNull(holder.state.value)
    }
}
