package app.frank.household

import app.frank.chatvm.DispatchingToolExecutor
import app.frank.nutrition.WidgetsDisplayPort
import kotlinx.serialization.json.JsonObject

class HouseholdToolExecutor(
    private val repo: HouseholdRepository,
    private val widgets: WidgetsDisplayPort = WidgetsAlwaysEnabled,
    planMeals: PlanMealLogger = PlanMealLogger.Unwired,
) : DispatchingToolExecutor({ repo.awaitReady() }) {

    override val registry: HouseholdToolRegistry by lazy {
        val byName = (
            ShoppingListTools(repo).tools +
                RecipeTools(repo).tools +
                NeededIngredientsTools(repo).tools +
                MenuPlanTools(repo, planMeals).tools +
                JournalTools(repo).tools
            ).associateBy { it.name }
        // The advertised surface IS this order: the model reads the tool list in
        // it, and a missing or duplicated name fails loudly here instead of
        // silently shrinking the surface.
        val tools = TOOL_ORDER.map { name ->
            requireNotNull(byName[name]) { "Household tool surface is missing: $name" }
        }
        require(byName.size == TOOL_ORDER.size) {
            "Household tool surface has unlisted tools: " +
                (byName.keys - TOOL_ORDER.toSet()).joinToString(", ")
        }
        HouseholdToolRegistry(tools.map { WidgetGated(it, widgets) })
    }

    /** The household group honours the same widgets toggle as the nutrition group.
     *  The shopping tools only declare their URI, so the gate wraps them here rather
     *  than in each tool: a result keeps its panel only while widgets are enabled. */
    private class WidgetGated(
        private val delegate: HouseholdTool,
        private val widgets: WidgetsDisplayPort,
    ) : HouseholdTool {
        override val name: String get() = delegate.name
        override val def = delegate.def

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val result = delegate.execute(args)
            return if (result.widgetUri == null || widgets.isEnabled()) result
            else result.copy(widgetUri = null)
        }
    }

    companion object {
        /** The published household tool surface, in advertised order. */
        val TOOL_ORDER: List<String> = listOf(
            "get_shopping_list",
            "add_shopping_item",
            "update_shopping_item",
            "set_shopping_item_purchased",
            "remove_shopping_item",
            "clear_purchased_items",
            "merge_shopping_products",
            "search_products",
            "get_recipes",
            "get_recipe",
            "create_recipe",
            "update_recipe",
            "delete_recipe",
            "get_needed_ingredients",
            "add_needed_to_shopping_list",
            "get_menu_plan",
            "set_menu_slot",
            "set_menu_slots",
            "log_menu_slot",
            "clear_menu_slot",
            "get_recent_changes",
            "undo_recent_change",
        )
    }
}

/** Test default: production passes the UiPrefs-backed port in AppGraph. */
private object WidgetsAlwaysEnabled : WidgetsDisplayPort {
    override fun isEnabled(): Boolean = true

    override fun setEnabled(on: Boolean) = Unit
}
