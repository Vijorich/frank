package app.frank.household

import app.frank.tools.ToolConfirmationGate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Product identity: merging a look-alike into a product, and searching for its uses. */
@RunWith(RobolectricTestRunner::class)
class ShoppingMergeAndSearchToolTest : HouseholdShoppingHarness() {

    @Test
    fun `merge without confirmation is refused`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val target = r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        val source = r.addItem("молоко 2.5%", atIso = "2026-09-02T10:05:00Z")
        val exec = HouseholdToolExecutor(r)
        val refused = run(
            exec,
            "merge_shopping_products",
            buildJsonObject {
                put("source_product_id", source.product.id); put(
                "target_product_id",
                target.product.id
            ); put("reason", "same thing")
            },
        )
        assertTrue(refused.isError)
        assertTrue(refused.contentText.contains("Refused:"))
        assertEquals(2, r.products.value.size)
        assertEquals(2, r.journal.value.size)
    }

    @Test
    fun `merge with confirmation repoints rows and journals`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val target = r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        val source = r.addItem("молоко 2.5%", atIso = "2026-09-02T10:05:00Z")
        val exec = HouseholdToolExecutor(r)
        val mergeArgs = { confirmed: Boolean ->
            buildJsonObject {
                put("source_product_id", source.product.id)
                put("target_product_id", target.product.id)
                put("reason", "user confirmed they are the same")
                if (confirmed) put("confirm", true)
            }
        }
        assertTrue(run(exec, "merge_shopping_products", mergeArgs(false)).isError)
        assertEquals(2, r.products.value.size)
        ToolConfirmationGate.onUserTurnStart()
        val res = run(exec, "merge_shopping_products", mergeArgs(true))
        assertFalse(res.isError)
        assertEquals(
            "Merged «молоко 2.5%» into «Молоко»: 1 item row, 0 recipe ingredient rows, 0 plan slots repointed.",
            res.contentText,
        )
        assertEquals(1, r.products.value.size)
        val entry = r.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("user confirmed they are the same", entry.reason)
        assertTrue(entry.op is ChangeOp.MergeProducts)
    }

    @Test
    fun `merge unknown and self ids error out`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val product = r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z").product
        val exec = HouseholdToolExecutor(r)
        val unknownArgs = { confirmed: Boolean ->
            buildJsonObject {
                put("source_product_id", "nope")
                put("target_product_id", product.id)
                put("reason", "x")
                if (confirmed) put("confirm", true)
            }
        }
        assertTrue(run(exec, "merge_shopping_products", unknownArgs(false)).isError)
        ToolConfirmationGate.onUserTurnStart()
        val unknown = run(exec, "merge_shopping_products", unknownArgs(true))
        assertTrue(unknown.isError)
        assertTrue(unknown.contentText.endsWith("Product not found: nope."))

        val selfArgs = { confirmed: Boolean ->
            buildJsonObject {
                put("source_product_id", product.id)
                put("target_product_id", product.id)
                put("reason", "x")
                if (confirmed) put("confirm", true)
            }
        }
        assertTrue(run(exec, "merge_shopping_products", selfArgs(false)).isError)
        ToolConfirmationGate.onUserTurnStart()
        val self = run(exec, "merge_shopping_products", selfArgs(true))
        assertTrue(self.isError)
        assertTrue(self.contentText.endsWith("Cannot merge a product into itself."))
    }

    @Test
    fun `merge reports the full blast radius of item rows, ingredients and plan slots`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val target = r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        val source = r.addItem("молоко 2.5%", quantity = 2.0, atIso = "2026-09-02T10:05:00Z")
        r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(
                    IngredientInput("молоко 2.5%", 0.5, "l"),
                    IngredientInput("молоко 2.5%", 0.1, "l"),
                ),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:10:00Z",
        )
        r.setPlanSlot("2026-09-03", MealSlot.SNACK, productName = "молоко 2.5%", quantity = 2.0)
        val exec = HouseholdToolExecutor(r)

        val mergeArgs = { confirmed: Boolean ->
            buildJsonObject {
                put("source_product_id", source.product.id)
                put("target_product_id", target.product.id)
                put("reason", "user confirmed they are the same")
                if (confirmed) put("confirm", true)
            }
        }
        assertTrue(run(exec, "merge_shopping_products", mergeArgs(false)).isError)
        ToolConfirmationGate.onUserTurnStart()
        val res = run(exec, "merge_shopping_products", mergeArgs(true))
        assertFalse(res.isError)
        assertEquals(
            "Merged «молоко 2.5%» into «Молоко»: 1 item row, 2 recipe ingredient rows, 1 plan slot repointed.",
            res.contentText,
        )
        assertTrue(r.recipes.value.single().ingredients.all { it.productId == target.product.id })
        assertEquals(target.product.id, r.menuPlan.value.single().productId)
    }

    @Test
    fun `search_products resolves a name and reports where it is used`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val milk = r.addItem("Молоко", quantity = 1.0, unit = "l", atIso = "2026-09-02T10:00:00Z")
        r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(IngredientInput("Молоко", 0.5, "l")),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:05:00Z",
        )
        r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, productName = "молоко 2.5%")
        val exec = HouseholdToolExecutor(r)

        val exact = run(exec, "search_products", buildJsonObject { put("query", "молоко") })
        assertFalse(exact.isError)
        assertTrue(exact.contentText.contains("Молоко [product: ${milk.product.id}]"))
        assertTrue(exact.contentText.contains("Shopping list row"))
        assertTrue(exact.contentText.contains("Recipe ingredient"))
        // The look-alike product is offered too, so a merge can be proposed.
        assertTrue(exact.contentText.contains("молоко 2.5%"))
        assertTrue(exact.contentText.contains("Menu-plan slot"))

        val none = run(exec, "search_products", buildJsonObject { put("query", "филе") })
        assertFalse(none.isError)
        assertTrue(none.contentText.contains("No product matches"))
    }

    @Test
    fun `merge with a stale id is refused before resolution and marks the gate`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val exec = HouseholdToolExecutor(r)

        val stale = run(
            exec,
            "merge_shopping_products",
            buildJsonObject {
                put("source_product_id", "stale")
                put("target_product_id", "stale")
                put("reason", "x")
            },
        )
        assertTrue(stale.isError)
        assertTrue(stale.contentText.contains("Refused:"))
        assertTrue(r.journal.value.isEmpty())
    }
}
