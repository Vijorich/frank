package app.frank.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import app.frank.nutrition.Meal
import app.frank.nutrition.MealItem
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MemoryEntry
import app.frank.nutrition.WaterEntry

@Dao
interface NutritionDao {
    @Query("SELECT * FROM meals")
    suspend fun allMeals(): List<Meal>

    @Upsert
    suspend fun upsertMeals(meals: List<Meal>)

    @Query("DELETE FROM meals WHERE id IN (:ids)")
    suspend fun deleteMealsByIds(ids: List<String>)

    @Query("DELETE FROM meals")
    suspend fun deleteAllMeals()

    @Query("SELECT * FROM meal_items ORDER BY mealId, sortIndex")
    suspend fun allMealItems(): List<MealItem>

    @Upsert
    suspend fun upsertMealItems(items: List<MealItem>)

    @Query("DELETE FROM meal_items WHERE id IN (:ids)")
    suspend fun deleteMealItemsByIds(ids: List<String>)

    @Query("DELETE FROM meal_items")
    suspend fun deleteAllMealItems()

    @Query("SELECT * FROM water_entries")
    suspend fun allWater(): List<WaterEntry>

    @Upsert
    suspend fun upsertWater(entries: List<WaterEntry>)

    @Query("DELETE FROM water_entries WHERE id IN (:ids)")
    suspend fun deleteWaterByIds(ids: List<String>)

    @Query("DELETE FROM water_entries")
    suspend fun deleteAllWater()

    @Query("SELECT * FROM measurements ORDER BY loggedAtIso")
    suspend fun allMeasurements(): List<MeasurementEntry>

    @Upsert
    suspend fun upsertMeasurements(entries: List<MeasurementEntry>)

    @Query("DELETE FROM measurements WHERE id IN (:ids)")
    suspend fun deleteMeasurementsByIds(ids: List<String>)

    @Query("DELETE FROM measurements")
    suspend fun deleteAllMeasurements()

    @Query("SELECT * FROM nutrition_goals WHERE id = 0")
    suspend fun goalsRow(): GoalsRow?

    @Upsert
    suspend fun upsertGoalsRow(row: GoalsRow)

    @Query("DELETE FROM nutrition_goals")
    suspend fun deleteGoalsRow()

    @Query("SELECT * FROM nutrition_settings WHERE id = 0")
    suspend fun settingsRow(): SettingsRow?

    @Upsert
    suspend fun upsertSettingsRow(row: SettingsRow)

    @Query("DELETE FROM nutrition_settings")
    suspend fun deleteSettingsRow()

    @Query("SELECT * FROM memory_entries")
    suspend fun allMemory(): List<MemoryEntry>

    @Upsert
    suspend fun upsertMemory(entries: List<MemoryEntry>)

    @Query("DELETE FROM memory_entries WHERE id IN (:ids)")
    suspend fun deleteMemoryByIds(ids: List<String>)

    @Query("DELETE FROM memory_entries")
    suspend fun deleteAllMemory()
}
