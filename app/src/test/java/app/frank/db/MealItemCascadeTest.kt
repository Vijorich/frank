package app.frank.db

import app.frank.nutrition.Meal
import app.frank.nutrition.MealItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MealItemCascadeTest {

    @Test
    fun `deleting a meal cascades its items`() {
        val db = TestDb.inMemory()
        runBlocking {
            val dao = db.nutritionDao()
            dao.upsertMeals(listOf(Meal(id = "m1", description = "Oats", mealType = "breakfast", loggedAtIso = "2026-06-20T08:00:00Z")))
            dao.upsertMealItems(
                listOf(
                    MealItem(id = "i1", mealId = "m1", name = "Rolled oats"),
                    MealItem(id = "i2", mealId = "m1", name = "Milk"),
                ),
            )
            dao.deleteMealsByIds(listOf("m1"))
            assertTrue(dao.allMealItems().isEmpty())
        }
    }

    @Test
    fun `an item whose meal is missing violates the foreign key`() {
        val db = TestDb.inMemory()
        runBlocking {
            val dao = db.nutritionDao()
            // The FK turns a dangling mealId into an immediate constraint failure —
            // orphan items can no longer accumulate (restore normalizes before insert).
            assertThrows(Exception::class.java) {
                runBlocking {
                    dao.upsertMealItems(listOf(MealItem(id = "orphan", mealId = "no-such-meal", name = "Ghost")))
                }
            }
            assertTrue(dao.allMealItems().isEmpty())
        }
    }

    @Test
    fun `upserting a meal keeps its items`() {
        val db = TestDb.inMemory()
        runBlocking {
            val dao = db.nutritionDao()
            dao.upsertMeals(listOf(Meal(id = "m1", description = "Oats", mealType = "breakfast", loggedAtIso = "2026-06-20T08:00:00Z")))
            dao.upsertMealItems(listOf(MealItem(id = "i1", mealId = "m1", name = "Rolled oats")))
            // A re-upsert (description edit) must not delete-and-recreate the parent
            // row, or the ON DELETE CASCADE would wipe the items.
            dao.upsertMeals(listOf(Meal(id = "m1", description = "Oats with milk", mealType = "breakfast", loggedAtIso = "2026-06-20T08:00:00Z")))
            assertEquals(listOf("Rolled oats"), dao.allMealItems().map { it.name })
        }
    }
}
