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

/** update / remove / clear_purchased on rows already on the list. */
@RunWith(RobolectricTestRunner::class)
class ShoppingItemStateToolTest : HouseholdShoppingHarness() {

    @Test
    fun `update changes quantity and unit autonomously`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val added = r.addItem("Молоко", quantity = 3.0, unit = "l", atIso = "2026-09-02T10:00:00Z")
        val exec = HouseholdToolExecutor(r)
        val res = run(
            exec,
            "update_shopping_item",
            buildJsonObject {
                put("item_id", added.item.id); put("quantity", 5.0); put(
                "unit",
                "kg"
            ); put("reason", "user asked")
            },
        )
        assertFalse(res.isError)
        assertEquals(
            "Updated Молоко: 3 l → 5 kg. [item: ${added.item.id}]",
            res.contentText,
        )
        val entry = r.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("user asked", entry.reason)
    }

    @Test
    fun `update refuses purchased and unknown ids`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val added = r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        r.purchaseItem(added.item.id, atIso = "2026-09-02T10:05:00Z")
        val exec = HouseholdToolExecutor(r)
        val purchased = run(
            exec,
            "update_shopping_item",
            buildJsonObject {
                put("item_id", added.item.id); put("quantity", 4.0); put(
                "reason",
                "x"
            )
            },
        )
        assertTrue(purchased.isError)
        assertTrue(
            purchased.contentText.endsWith("Item ${added.item.id} was already Purchased and left the active list."),
        )
        val unknown = run(
            exec,
            "update_shopping_item",
            buildJsonObject { put("item_id", "nope"); put("quantity", 4.0); put("reason", "x") },
        )
        assertTrue(unknown.isError)
        assertTrue(unknown.contentText.endsWith("No Shopping-list item found: nope."))
    }

    @Test
    fun `remove of an active row is autonomous and journals actor with reason`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val added = r.addItem("Молоко", quantity = 2.0, atIso = "2026-09-02T10:00:00Z")
        val exec = HouseholdToolExecutor(r)
        val res = run(
            exec,
            "remove_shopping_item",
            buildJsonObject {
                put("item_id", added.item.id); put(
                "reason",
                "user agreed"
            )
            },
        )
        assertFalse(res.isError)
        assertEquals(
            "Removed from the Shopping list: Молоко.",
            res.contentText,
        )
        assertTrue(r.shoppingItems.value.isEmpty())
        val entry = r.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("user agreed", entry.reason)
        assertTrue(entry.op is ChangeOp.RemoveItem)
    }

    @Test
    fun `remove also deletes a purchased row`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val added = r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        r.purchaseItem(added.item.id, atIso = "2026-09-02T10:05:00Z")
        val exec = HouseholdToolExecutor(r)
        val res = run(
            exec,
            "remove_shopping_item",
            buildJsonObject { put("item_id", added.item.id); put("reason", "bought by mistake") },
        )
        assertFalse(res.isError)
        assertEquals("Removed from the Shopping list: Молоко (it was Purchased).", res.contentText)
        assertTrue(r.shoppingItems.value.isEmpty())
        val op = r.journal.value.last().op as ChangeOp.RemoveItem
        assertTrue(op.item.isPurchased)
    }

    @Test
    fun `remove of an unknown id errors`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val exec = HouseholdToolExecutor(repo())
        val res = run(
            exec,
            "remove_shopping_item",
            buildJsonObject { put("item_id", "nope"); put("reason", "x") },
        )
        assertTrue(res.isError)
        assertTrue(res.contentText.endsWith("No Shopping-list item found: nope"))
    }

    @Test
    fun `clear_purchased_items refuses without confirmation and clears the batch with it`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val active = r.addItem("Молоко", quantity = 2.0, atIso = "2026-09-02T10:00:00Z")
        val bought = r.addItem("Хлеб", quantity = 1.0, atIso = "2026-09-02T10:05:00Z")
        r.purchaseItem(bought.item.id, atIso = "2026-09-02T11:00:00Z")
        val exec = HouseholdToolExecutor(r)

        val refused = run(
            exec,
            "clear_purchased_items",
            buildJsonObject { put("reason", "done shopping") },
        )
        assertTrue(refused.isError)
        assertTrue(refused.contentText.contains("Refused:"))
        assertEquals(2, r.shoppingItems.value.size)

        // The refusal marks the turn, so the confirm needs the user's next message.
        ToolConfirmationGate.onUserTurnStart()
        val done = run(
            exec,
            "clear_purchased_items",
            buildJsonObject { put("reason", "done shopping"); put("confirm", true) },
        )
        assertFalse(done.isError)
        assertEquals("Cleared 1 purchased item from the Shopping list.", done.contentText)
        assertEquals(listOf(active.item.id), r.shoppingItems.value.map { it.id })
        val entry = r.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("done shopping", entry.reason)
        assertTrue(entry.op is ChangeOp.RemoveItem)
    }

    @Test
    fun `clear_purchased_items with nothing bought clears zero`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        val exec = HouseholdToolExecutor(r)
        val args = buildJsonObject { put("reason", "tidy up") }
        assertTrue(run(exec, "clear_purchased_items", args).isError)
        ToolConfirmationGate.onUserTurnStart()
        val res = run(
            exec,
            "clear_purchased_items",
            buildJsonObject { put("reason", "tidy up"); put("confirm", true) },
        )
        assertFalse(res.isError)
        assertEquals("Cleared 0 purchased items from the Shopping list.", res.contentText)
        assertEquals(1, r.shoppingItems.value.size)
    }
}
