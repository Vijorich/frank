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

@RunWith(RobolectricTestRunner::class)
class ShoppingAddToolTest : HouseholdShoppingHarness() {

    @Test
    fun `add records the reason and journals actor with reason`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val exec = HouseholdToolExecutor(r)
        val res = run(
            exec,
            "add_shopping_item",
            buildJsonObject {
                put("items", items(item("Молоко", 2.0, "l")))
                put("reason", "out of milk")
            },
        )
        assertFalse(res.isError)
        val item = r.shoppingItems.value.single()
        assertEquals(
            "Added to the Shopping list: Молоко · 2 l (reason: out of milk). [item: ${item.id}] New product created.",
            res.contentText,
        )
        assertEquals(HouseholdActor.COACH, item.addedBy)
        assertEquals("out of milk", item.reason)
        val entry = r.journal.value.single()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("out of milk", entry.reason)
    }

    @Test
    fun `add without a reason is refused and stores nothing`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val exec = HouseholdToolExecutor(r)
        val res = run(
            exec,
            "add_shopping_item",
            buildJsonObject { put("items", items(item("Молоко"))) },
        )
        assertTrue(res.isError)
        assertTrue(res.contentText.contains("reason"))
        assertTrue(r.shoppingItems.value.isEmpty())
        assertTrue(r.journal.value.isEmpty())
    }

    @Test
    fun `add of a known product sums into the active row`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        r.addItem("Молоко", quantity = 3.0, unit = "l", atIso = "2026-09-02T10:00:00Z")
        val exec = HouseholdToolExecutor(r)
        val res = run(
            exec,
            "add_shopping_item",
            buildJsonObject {
                put("items", items(item(" молоко ", 2.0)))
                put("reason", "more milk")
            },
        )
        assertFalse(res.isError)
        val row = r.shoppingItems.value.single()
        assertEquals(5.0, row.quantity, 0.0)
        assertEquals(
            "Молоко was already on the Shopping list; summed into the active row (now 5 l). [item: ${row.id}]",
            res.contentText,
        )
        assertTrue(r.journal.value.last().op is ChangeOp.UpdateItemQuantity)
    }

    @Test
    fun `add reports the merge hint for a look-alike name`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val existing = r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        val exec = HouseholdToolExecutor(r)
        val res = run(
            exec,
            "add_shopping_item",
            buildJsonObject {
                put("items", items(item("молоко 2.5%")))
                put("reason", "different fat content")
            },
        )
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("looks similar to the existing product «Молоко» [product: ${existing.product.id}]"))
        assertTrue(res.contentText.contains("merge_shopping_products"))
    }

    @Test
    fun `add replays are idempotent with an idempotency key`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val exec = HouseholdToolExecutor(r)
        val args = buildJsonObject {
            put("items", items(item("Молоко", 2.0)))
            put("reason", "out of milk")
            put("idempotency_key", "k1")
        }
        val first = run(exec, "add_shopping_item", args)
        assertFalse(first.isError)
        val replay = run(exec, "add_shopping_item", args)
        assertFalse(replay.isError)
        assertEquals(1, r.shoppingItems.value.size)
        assertEquals(1, r.journal.value.size)
        val row = r.shoppingItems.value.single()
        assertEquals(
            "Already on the Shopping list (idempotent replay): Молоко; nothing changed. [item: ${row.id}]",
            replay.contentText,
        )
    }

    @Test
    fun `add batch stores every item under one reason`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val exec = HouseholdToolExecutor(r)
        val res = run(
            exec,
            "add_shopping_item",
            buildJsonObject {
                put(
                    "items",
                    items(item("Молоко", 2.0, "l"), item("Хлеб"), item("Яйца", 10.0)),
                )
                put("reason", "weekly shop")
            },
        )
        assertFalse(res.isError)
        assertEquals(3, r.shoppingItems.value.size)
        assertTrue(r.shoppingItems.value.all { it.reason == "weekly shop" })
        assertTrue(r.shoppingItems.value.all { it.addedBy == HouseholdActor.COACH })
        assertEquals(3, r.journal.value.size)
        assertTrue(res.contentText.contains("Молоко"))
        assertTrue(res.contentText.contains("Хлеб"))
        assertTrue(res.contentText.contains("Яйца"))
    }

    @Test
    fun `add batch failures name the failing index and write nothing`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val exec = HouseholdToolExecutor(r)
        val res = run(
            exec,
            "add_shopping_item",
            buildJsonObject {
                put("items", items(item("Молоко"), item("")))
                put("reason", "weekly shop")
            },
        )
        assertTrue(res.isError)
        assertTrue(res.contentText, res.contentText.contains("items[1]"))
        assertTrue(r.shoppingItems.value.isEmpty())
    }

    @Test
    fun `a repeated identical add without a key is a replay, not a double add`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val exec = HouseholdToolExecutor(r)
        val args = buildJsonObject {
            put("items", items(item("Молоко", 2.0)))
            put("reason", "out of milk")
        }

        val first = run(exec, "add_shopping_item", args)
        val replay = run(exec, "add_shopping_item", args)

        assertFalse(first.isError)
        assertFalse(replay.isError)
        assertEquals(1, r.shoppingItems.value.size)
        assertEquals(2.0, r.shoppingItems.value.single().quantity, 0.0)
        assertTrue(replay.contentText.contains("idempotent replay"))
    }

    @Test
    fun `a reworded reason does not double-add the same item`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val exec = HouseholdToolExecutor(r)
        val first = run(
            exec,
            "add_shopping_item",
            buildJsonObject {
                put("items", items(item("Молоко", 0.3, "l")))
                put("reason", "out of milk")
            },
        )
        assertFalse(first.isError)
        val replay = run(
            exec,
            "add_shopping_item",
            buildJsonObject {
                put("items", items(item("Молоко", 0.30000000000000004, "l")))
                put("reason", "we need milk for breakfast")
            },
        )
        assertFalse(replay.isError)
        assertEquals(1, r.shoppingItems.value.size)
        assertEquals(0.3, r.shoppingItems.value.single().quantity, 1e-9)
    }
}
