package app.frank.household

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Ignore
import androidx.room3.Index
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "products", primaryKeys = ["id"])
data class Product(
    val id: String,
    val name: String,
    val normalizedName: String,
    val defaultUnit: String? = null,
    val createdAtIso: String,
)

@Serializable
enum class HouseholdActor { USER, COACH }

@Serializable
@Entity(
    tableName = "shopping_items",
    primaryKeys = ["id"],
    indices = [Index("productId")],
    foreignKeys = [
        ForeignKey(
            entity = Product::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ShoppingItem(
    val id: String,
    val productId: String,
    val quantity: Double,
    val unit: String? = null,
    val reason: String? = null,
    val addedBy: HouseholdActor,
    val createdAtIso: String,
    val purchasedAtIso: String? = null,
    val idempotencyKey: String = "",
    val sortIndex: Int = 0,
) {
    // Computed helper, not a column: Room 3.1 maps non-constructor properties by
    // default, so explicitly ignore it.
    @Ignore
    val isPurchased: Boolean get() = purchasedAtIso != null
}

internal val ActiveShoppingOrder: Comparator<ShoppingItem> =
    compareBy({ it.sortIndex }, { it.createdAtIso })

@Serializable
data class RecipeIngredient(
    val productId: String,
    val quantity: Double,
    val unit: String? = null,
)

@Serializable
@Entity(tableName = "recipes", primaryKeys = ["id"])
data class Recipe(
    val id: String,
    val title: String,
    val ingredients: List<RecipeIngredient>,
    val steps: List<String>,
    val servings: Double? = null,
    val timeMinutes: Int? = null,
    val notes: String? = null,
    val images: List<String> = emptyList(),
    val caloriesKcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    val sodiumMg: Double? = null,
    /** A one-tap mark, not recipe content: the list sorts alphabetically
     *  regardless, so a star never moves a dish under the reader. */
    val isFavorite: Boolean = false,
    val createdAtIso: String,
    val idempotencyKey: String = "",
)

data class IngredientInput(
    val name: String,
    val quantity: Double = 1.0,
    val unit: String? = null,
)

data class IngredientMergeHint(
    val ingredientName: String,
    val hint: Product,
    val productId: String,
)

data class RecipeIngredientRef(
    val recipeId: String,
    val ingredientIndex: Int,
)

/**
 * One in-memory undo step: what changed, who changed it and why. The journal is
 * deliberately never persisted — it exists only to power the undo snackbars of
 * the session that made the change.
 */
sealed class ChangeOp {
    data class AddItem(
        val item: ShoppingItem,
        val productName: String,
        val newProduct: Product? = null,
    ) : ChangeOp()

    data class UpdateItemQuantity(
        val itemId: String,
        val productName: String,
        val oldQuantity: Double,
        val newQuantity: Double,
        val oldUnit: String? = null,
        val newUnit: String? = null,
    ) : ChangeOp()

    data class PurchaseItem(
        val itemId: String,
        val productName: String,
        val purchasedAtIso: String,
    ) : ChangeOp()

    data class ReturnItem(
        val itemId: String,
        val productName: String,
        /** The purchase stamp this return cleared; undo re-applies it. */
        val purchasedAtIso: String?,
        val returnedAtIso: String,
    ) : ChangeOp()

    data class RemoveItem(
        val item: ShoppingItem,
        val productName: String,
    ) : ChangeOp()

    data class MergeProducts(
        val source: Product,
        val targetId: String,
        val targetName: String,
        val repointedItemIds: List<String>,
        val repointedRecipeIngredients: List<RecipeIngredientRef> = emptyList(),
        val repointedPlanSlotIds: List<String> = emptyList(),
    ) : ChangeOp()

    data class AddRecipe(
        val recipe: Recipe,
        val newProducts: List<Product> = emptyList(),
    ) : ChangeOp()

    data class UpdateRecipe(
        val before: Recipe,
        val after: Recipe,
        val newProducts: List<Product> = emptyList(),
    ) : ChangeOp()

    data class RemoveRecipe(
        val recipe: Recipe,
        /** Slots whose recipeId the delete nulled (SET NULL semantics); undo
         *  restores these exact pre-delete values alongside the recipe. */
        val clearedPlanSlots: List<MenuPlanSlot> = emptyList(),
    ) : ChangeOp()

    data class SetPlanSlot(
        val before: MenuPlanSlot?,
        val after: MenuPlanSlot,
        val title: String,
        val newProduct: Product? = null,
        /** Extra entries a slot-replacing write removed; undo restores them. */
        val removed: List<MenuPlanSlot> = emptyList(),
    ) : ChangeOp()

    data class ClearPlanSlot(
        val slot: MenuPlanSlot,
        val title: String,
    ) : ChangeOp()
}

data class ChangeJournalEntry(
    val id: String,
    val seq: Long,
    val actor: HouseholdActor,
    val reason: String?,
    val op: ChangeOp,
    val createdAtIso: String,
)

const val JOURNAL_WINDOW = 1000
