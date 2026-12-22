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

/** set_shopping_item_purchased: the purchased/active round trip and its batch form. */
@RunWith(RobolectricTestRunner::class)
class ShoppingPurchasedToolTest : HouseholdShoppingHarness() {

    @Test
    fun `set_shopping_item_purchased round-trips an item and requires the reason`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val item = r.addItem("Bread", quantity = 1.0, atIso = "2026-09-02T10:00:00Z").item
        val exec = HouseholdToolExecutor(r)

        val noReason = run(
            exec,
            "set_shopping_item_purchased",
            buildJsonObject {
                put("item_ids", ids(item.id))
                put("purchased", true)
            },
        )
        assertTrue(noReason.isError)
        assertTrue(noReason.contentText.contains("reason"))
        assertFalse(r.shoppingItems.value.single().isPurchased)

        val bought = run(
            exec,
            "set_shopping_item_purchased",
            buildJsonObject {
                put("item_ids", ids(item.id))
                put("purchased", true)
                put("reason", "bought it")
            },
        )
        assertFalse(bought.isError)
        assertEquals("Purchased: Bread. [item: ${item.id}]", bought.contentText)
        assertTrue(r.shoppingItems.value.single().isPurchased)
        assertEquals("bought it", r.journal.value.last().reason)

        val returned = run(
            exec,
            "set_shopping_item_purchased",
            buildJsonObject {
                put("item_ids", ids(item.id))
                put("purchased", false)
                put("reason", "user changed their mind")
            },
        )
        assertFalse(returned.isError)
        assertEquals("Returned to the Shopping list: Bread. [item: ${item.id}]", returned.contentText)
        assertFalse(r.shoppingItems.value.single().isPurchased)
        val returnEntry = r.journal.value.last()
        assertEquals(HouseholdActor.COACH, returnEntry.actor)
        assertEquals("user changed their mind", returnEntry.reason)
        val op = returnEntry.op as ChangeOp.ReturnItem
        assertEquals(item.id, op.itemId)
        assertEquals("Bread", op.productName)
        assertTrue(op.purchasedAtIso != null)
    }

    @Test
    fun `set_shopping_item_purchased handles a batch of ids`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val bread = r.addItem("Bread", atIso = "2026-09-02T10:00:00Z").item
        val milk = r.addItem("Молоко", atIso = "2026-09-02T10:05:00Z").item
        val exec = HouseholdToolExecutor(r)
        val res = run(
            exec,
            "set_shopping_item_purchased",
            buildJsonObject {
                put("item_ids", ids(bread.id, milk.id))
                put("purchased", true)
                put("reason", "bought the shop")
            },
        )
        assertFalse(res.isError)
        assertTrue(r.shoppingItems.value.all { it.isPurchased })
        assertTrue(res.contentText.contains("Purchased 2 items:"))
        assertEquals(2, r.journal.value.count { it.op is ChangeOp.PurchaseItem })
    }

    @Test
    fun `set_shopping_item_purchased errors on a stale id with its index`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val exec = HouseholdToolExecutor(repo())

        val buyMissing = run(
            exec,
            "set_shopping_item_purchased",
            buildJsonObject {
                put("item_ids", ids("nope"))
                put("purchased", true)
                put("reason", "x")
            },
        )
        assertTrue(buyMissing.isError)
        assertTrue(buyMissing.contentText.endsWith("item_ids[0]: no active Shopping-list item found: nope"))

        val returnMissing = run(
            exec,
            "set_shopping_item_purchased",
            buildJsonObject {
                put("item_ids", ids("nope"))
                put("purchased", false)
                put("reason", "x")
            },
        )
        assertTrue(returnMissing.isError)
        assertTrue(returnMissing.contentText.endsWith("item_ids[0]: no purchased Shopping-list item found: nope"))
    }
}
