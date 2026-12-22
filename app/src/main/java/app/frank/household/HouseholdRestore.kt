package app.frank.household

/**
 * Everything a full-backup restore replaces in the kitchen, with every cross-reference
 * already made insertable: menu-plan slots keep their row and only a dangling reference is
 * nulled, shopping items whose product is absent are dropped.
 *
 * The type exists so the kitchen owns its own restore shape: the backup module normalizes
 * the archive into this value, and [HouseholdStore] is the only thing that knows which
 * tables it lands in.
 */
data class HouseholdRestoreSnapshot(
    val products: List<Product>,
    val shoppingItems: List<ShoppingItem>,
    val recipes: List<Recipe>,
    val menuPlan: List<MenuPlanSlot>,
)
