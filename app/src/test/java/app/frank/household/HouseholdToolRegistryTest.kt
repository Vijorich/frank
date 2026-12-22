package app.frank.household

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HouseholdToolRegistryTest : HouseholdShoppingHarness() {

    @Test
    fun `registry exposes exactly the ordered household surface`() {
        val exec = HouseholdToolExecutor(repo())
        assertEquals(
            listOf(
                "get_shopping_list", "add_shopping_item", "update_shopping_item",
                "set_shopping_item_purchased", "remove_shopping_item", "clear_purchased_items",
                "merge_shopping_products", "search_products", "get_recipes", "get_recipe",
                "create_recipe", "update_recipe", "delete_recipe", "get_needed_ingredients",
                "add_needed_to_shopping_list", "get_menu_plan", "set_menu_slot", "set_menu_slots",
                "log_menu_slot", "clear_menu_slot", "get_recent_changes", "undo_recent_change",
            ),
            exec.registry.defs().map { it.function.name },
        )
        assertFalse(exec.registry.handles("complete_menu_slot"))
        assertFalse(exec.registry.handles("purchase_shopping_item"))
        assertFalse(exec.registry.handles("open_shopping_list"))
        assertFalse(exec.registry.handles("log_meal"))
        assertFalse(exec.registry.handles("nonexistent_tool"))
    }
}
