package app.frank.chatwidgets

import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.household.HouseholdActor
import app.frank.household.Product
import app.frank.household.ShoppingItem
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The shopping-list card with live household state. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ShoppingListWidgetTest : BundledWidgetHarness() {

    @Test
    fun `live shopping card counts the current active items`() {
        val products = listOf(Product("p1", "Milk", "milk", null, "2026-07-01T08:00:00Z"))
        val items = listOf(
            ShoppingItem(
                id = "i1",
                productId = "p1",
                quantity = 1.0,
                addedBy = HouseholdActor.USER,
                createdAtIso = "2026-07-11T08:00:00Z",
            ),
            ShoppingItem(
                id = "i2",
                productId = "p1",
                quantity = 1.0,
                addedBy = HouseholdActor.USER,
                createdAtIso = "2026-07-11T09:00:00Z",
                purchasedAtIso = "2026-07-11T10:00:00Z",
            ),
        )

        setLiveShoppingWidget(
            BundledWidgetUris.SHOPPING_LIST_WIDGET_URI,
            """{"active_count": 7, "names": ["Stale item"]}""",
            LiveShopping(items = items, products = products),
        )

        rule.onNodeWithText("1 to buy").assertExists()
        rule.onNodeWithText("Milk").assertExists()
        rule.onNodeWithText("7 to buy").assertDoesNotExist()
        rule.onNodeWithText("Stale item").assertDoesNotExist()
    }

    @Test
    fun `live shopping card goes empty after the last item is bought`() {
        val products = listOf(Product("p1", "Milk", "milk", null, "2026-07-01T08:00:00Z"))
        val items = listOf(
            ShoppingItem(
                id = "i1",
                productId = "p1",
                quantity = 1.0,
                addedBy = HouseholdActor.USER,
                createdAtIso = "2026-07-11T08:00:00Z",
                purchasedAtIso = "2026-07-11T10:00:00Z",
            ),
        )

        setLiveShoppingWidget(
            BundledWidgetUris.SHOPPING_LIST_WIDGET_URI,
            """{"active_count": 1, "names": ["Milk"]}""",
            LiveShopping(items = items, products = products),
        )

        rule.onNodeWithText("0 to buy").assertExists()
        rule.onNodeWithText("Nothing to buy yet").assertExists()
        rule.onNodeWithText("Milk").assertDoesNotExist()
    }
}
