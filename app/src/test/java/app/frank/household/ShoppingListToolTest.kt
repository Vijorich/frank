package app.frank.household

import app.frank.tools.ToolConfirmationGate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShoppingListToolTest : HouseholdShoppingHarness() {

    @Test
    fun `get_shopping_list lists active rows with ids and reasons`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val user = r.addItem("Молоко", quantity = 2.0, unit = "l", atIso = "2026-09-02T10:00:00Z")
        val coach = r.addItem(
            "Хлеб",
            actor = HouseholdActor.COACH,
            reason = "out of bread",
            atIso = "2026-09-02T10:05:00Z"
        )
        val exec = HouseholdToolExecutor(r)
        val res = run(exec, "get_shopping_list", buildJsonObject { })
        assertEquals(
            "Shopping list (2):\n" +
                "- Молоко · 2 l · added by you [item: ${user.item.id} | product: ${user.product.id}]\n" +
                "- Хлеб · 1 · added by the coach, reason: out of bread [item: ${coach.item.id} | product: ${coach.product.id}]",
            res.contentText,
        )
        assertEquals("ui://widget/shopping-list", res.widgetUri)
        val structured = res.structuredContent!!
        assertEquals(2, structured["active_count"]!!.jsonPrimitive.int)
        assertEquals(
            listOf("Молоко", "Хлеб"),
            structured["names"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun `get_shopping_list drops the widget panel when the widgets toggle is off`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val exec = HouseholdToolExecutor(repo(), widgets = widgetsOff)
        val res = run(exec, "get_shopping_list", buildJsonObject { })
        assertFalse(res.isError)
        assertEquals(null, res.widgetUri)
    }

    @Test
    fun `get_shopping_list empty state`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val exec = HouseholdToolExecutor(repo())
        assertEquals(
            "The Shopping list is empty.",
            run(exec, "get_shopping_list", buildJsonObject { }).contentText
        )
    }

    @Test
    fun `get_shopping_list scope selects active, all or purchased rows`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val r = repo()
        val active = r.addItem("Молоко", quantity = 2.0, unit = "l", atIso = "2026-09-02T10:00:00Z")
        val bought = r.addItem("Хлеб", quantity = 1.0, atIso = "2026-09-02T10:05:00Z")
        r.purchaseItem(bought.item.id, atIso = "2026-09-02T11:00:00Z")
        val exec = HouseholdToolExecutor(r)

        val activeOnly = run(exec, "get_shopping_list", buildJsonObject { })
        assertEquals(
            "Shopping list (1):\n" +
                "- Молоко · 2 l · added by you [item: ${active.item.id} | product: ${active.product.id}]",
            activeOnly.contentText,
        )
        assertFalse(activeOnly.contentText.contains("(purchased)"))

        val all = run(exec, "get_shopping_list", buildJsonObject { put("scope", "all") })
        assertEquals(
            "Shopping list (2):\n" +
                "- Молоко · 2 l · added by you [item: ${active.item.id} | product: ${active.product.id}]\n" +
                "- Хлеб (purchased) · 1 · added by you [item: ${bought.item.id} | product: ${bought.product.id}]",
            all.contentText,
        )
        assertEquals(1, all.structuredContent!!["active_count"]!!.jsonPrimitive.int)
        assertEquals("ui://widget/shopping-list", all.widgetUri)

        val purchasedOnly = run(exec, "get_shopping_list", buildJsonObject { put("scope", "purchased") })
        assertEquals(
            "Shopping list (1):\n" +
                "- Хлеб (purchased) · 1 · added by you [item: ${bought.item.id} | product: ${bought.product.id}]",
            purchasedOnly.contentText,
        )
    }

    @Test
    fun `get_shopping_list rejects an unknown scope`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val exec = HouseholdToolExecutor(repo())
        val res = run(exec, "get_shopping_list", buildJsonObject { put("scope", "recent") })
        assertTrue(res.isError)
        assertTrue(res.contentText.contains("Unknown scope"))
    }
}
