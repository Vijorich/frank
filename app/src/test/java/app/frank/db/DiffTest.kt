package app.frank.db

import app.frank.nutrition.Meal
import org.junit.Assert.assertEquals
import org.junit.Test

class DiffTest {

    private fun meal(id: String, calories: Double? = 100.0) =
        Meal(
            id = id,
            description = "d",
            mealType = "lunch",
            calories = calories,
            loggedAtIso = "2026-06-20T08:00:00Z"
        )

    @Test
    fun `added keys are upserted, no deletes`() {
        val diff = diffByKey(emptyList(), listOf("a", "b"), { it })
        assertEquals(listOf("a", "b"), diff.upsert)
        assertEquals(emptyList<String>(), diff.deleteKeys)
    }

    @Test
    fun `changed and added are upserted, removed deleted, order of new preserved`() {
        val old = listOf(meal("a"), meal("b"), meal("c"))
        val new = listOf(meal("c"), meal("b", calories = 999.0), meal("d"))
        val diff = diffByKey(old, new, { it.id })
        assertEquals(listOf("b", "d"), diff.upsert.map { it.id })
        assertEquals(listOf("a"), diff.deleteKeys)
    }

    @Test
    fun `equal lists produce no-op diff`() {
        val list = listOf(meal("a"), meal("b"))
        val diff = diffByKey(list, list, { it.id })
        assertEquals(emptyList<Meal>(), diff.upsert)
        assertEquals(emptyList<String>(), diff.deleteKeys)
    }

    @Test
    fun `delete keys chunk at 500`() {
        val chunks = (1..1201).map { it.toString() }.chunkedForDelete()
        assertEquals(listOf(500, 500, 201), chunks.map { it.size })
    }
}
