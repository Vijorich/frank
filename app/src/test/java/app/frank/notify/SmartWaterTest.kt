package app.frank.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartWaterTest {

    @Test
    fun `null goal defaults to two thousand millilitres`() {
        assertEquals(smartWaterHours(2000, 8, 22), smartWaterHours(null, 8, 22))
    }

    @Test
    fun `slots scale with goal and stay inside waking window`() {
        val hours = smartWaterHours(2000, 8, 22)
        assertEquals(8, hours.size)
        assertTrue(hours.all { it > 8 && it < 22 })
        assertEquals(hours.sorted(), hours)
        assertEquals(hours.distinct(), hours)
    }

    @Test
    fun `small goal gives two spread slots`() {
        assertEquals(listOf(9, 21), smartWaterHours(500, 8, 22))
    }

    @Test
    fun `cap at eight slots`() {
        assertEquals(8, smartWaterHours(100000, 8, 22).size)
    }

    @Test
    fun `narrow window returns every hour inside it`() {
        assertEquals(listOf(10, 11), smartWaterHours(2000, 9, 12))
    }

    @Test
    fun `degenerate window gives no slots`() {
        assertEquals(emptyList<Int>(), smartWaterHours(2000, 10, 10))
    }

    @Test
    fun `zero goal gives no slots`() {
        assertEquals(emptyList<Int>(), smartWaterHours(0, 8, 22))
    }
}
