package app.frank.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import app.frank.household.MenuPlanSlot
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.household.ShoppingItem

@Dao
interface HouseholdDao {
    @Query("SELECT * FROM products")
    suspend fun allProducts(): List<Product>

    @Upsert
    suspend fun upsertProducts(items: List<Product>)

    @Query("DELETE FROM products WHERE id IN (:ids)")
    suspend fun deleteProductsByIds(ids: List<String>)

    @Query("DELETE FROM products")
    suspend fun deleteAllProducts()

    @Query("SELECT * FROM shopping_items")
    suspend fun allShoppingItems(): List<ShoppingItem>

    @Upsert
    suspend fun upsertShoppingItems(items: List<ShoppingItem>)

    @Query("DELETE FROM shopping_items WHERE id IN (:ids)")
    suspend fun deleteShoppingItemsByIds(ids: List<String>)

    @Query("DELETE FROM shopping_items")
    suspend fun deleteAllShoppingItems()

    @Query("SELECT * FROM recipes")
    suspend fun allRecipes(): List<Recipe>

    @Upsert
    suspend fun upsertRecipes(items: List<Recipe>)

    @Query("DELETE FROM recipes WHERE id IN (:ids)")
    suspend fun deleteRecipesByIds(ids: List<String>)

    @Query("DELETE FROM recipes")
    suspend fun deleteAllRecipes()

    @Query("SELECT * FROM menu_plan_slots")
    suspend fun allMenuPlanSlots(): List<MenuPlanSlot>

    @Upsert
    suspend fun upsertMenuPlanSlots(items: List<MenuPlanSlot>)

    /** Per-key delete over the (date, slot) primary key: a concatenated
     *  `date || '|' || slot IN (…)` expression cannot use the index. */
    @Query("DELETE FROM menu_plan_slots WHERE date = :date AND slot = :slot")
    suspend fun deleteMenuPlanSlot(date: String, slot: String)

    @Query("DELETE FROM menu_plan_slots WHERE id = :id")
    suspend fun deleteMenuPlanSlotById(id: String)

    @Query("DELETE FROM menu_plan_slots")
    suspend fun deleteAllMenuPlanSlots()

}
