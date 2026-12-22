package app.frank.chatwidgets

import app.frank.household.HouseholdActor
import app.frank.household.Product
import app.frank.household.ShoppingItem
import app.frank.nutrition.Meal
import app.frank.nutrition.WaterEntry
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.gramsToDisplay
import app.frank.widgetpayload.TrendsDay
import app.frank.widgetpayload.TrendsPayload
import app.frank.widgetpayload.WeightTrendsPayload
import app.frank.widgetpayload.WidgetGoals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Liveness contracts behind the in-chat cards: current store state wins over the
 *  coach-turn payload, and the stored payload stays the fallback. */
class LiveWidgetStateTest {

    private val zone = ZoneOffset.UTC

    private fun iso(daysAgo: Long, hour: Int = 12): String =
        LocalDate.now(zone).minusDays(daysAgo).atTime(hour, 0).toInstant(zone).toString()

    private fun day(daysAgo: Long): String = LocalDate.now(zone).minusDays(daysAgo).toString()

    private fun state(
        meals: List<Meal> = emptyList(),
        water: List<WaterEntry> = emptyList(),
        weights: List<WeightEntry> = emptyList(),
        targetG: Double? = null,
        unit: String? = null,
        precision: Double? = null,
    ) = LiveNutrition(
        meals = meals,
        water = water,
        goals = WidgetGoals(),
        zone = zone,
        weights = weights,
        weightTargetG = targetG,
        weightUnit = unit,
        weightPrecision = precision,
    )

    private fun meal(id: String, daysAgo: Long, calories: Double) = Meal(
        id = id,
        description = id,
        mealType = "lunch",
        calories = calories,
        loggedAtIso = iso(daysAgo),
    )

    @Test
    fun `trends anchor a past payload window at its end date`() {
        val data = state(meals = listOf(meal("old", 40, 800.0), meal("now", 1, 600.0)))

        val past = data.trends(range = 7, endDate = day(38))
        // Every calendar day of the anchored window, like the payload.
        assertEquals((44L downTo 38L).map(::day), past.map { it.date })
        assertEquals(800.0, past.single { it.date == day(40) }.calories!!, 0.0)
        assertEquals(1, past.count(::trendsDayHasData))

        // Absent end date keeps today's anchoring.
        val live = data.trends(range = 7)
        assertEquals((6L downTo 0L).map(::day), live.map { it.date })
        assertEquals(1, live.count(::trendsDayHasData))
    }

    @Test
    fun `trends keep today anchoring for a current end date`() {
        val data = state(meals = listOf(meal("now", 0, 600.0)))
        val live = data.trends(range = 7, endDate = day(0))
        assertEquals((6L downTo 0L).map(::day), live.map { it.date })
        assertEquals(1, live.count(::trendsDayHasData))
    }

    @Test
    fun `trends emit one entry per calendar day and zero-fill unlogged days`() {
        val data = state(
            // First log mid-window; a water-only day later in the same window.
            meals = listOf(meal("mid", 3, 700.0)),
            water = listOf(
                WaterEntry(id = "w1", amountMl = 500, loggedAtIso = iso(1)),
            ),
        )

        val days = data.trends(range = 7)

        // The window length (and so the "N of M days logged" denominator) is the
        // calendar range, exactly like the tool payload's day list.
        assertEquals(7, days.size)
        assertEquals((6L downTo 0L).map(::day), days.map { it.date })

        // Days before the first log and after the last one are present, empty and
        // not counted as logged days.
        listOf(day(6), day(5), day(4), day(2), day(0)).forEach { date ->
            val unlogged = days.single { it.date == date }
            assertNull(unlogged.calories)
            assertNull(unlogged.proteinG)
            assertEquals(0, unlogged.waterMl)
            assertFalse(trendsDayHasData(unlogged))
        }

        val logged = days.single { it.date == day(3) }
        assertEquals(700.0, logged.calories!!, 0.0)
        assertTrue(trendsDayHasData(logged))

        val waterOnly = days.single { it.date == day(1) }
        assertNull(waterOnly.calories)
        assertEquals(500, waterOnly.waterMl)
        assertTrue(trendsDayHasData(waterOnly))

        assertEquals(2, days.count(::trendsDayHasData))
    }

    @Test
    fun `trends anchor falls back to the payload's last enumerated day`() {
        val payload = TrendsPayload(
            defaultRange = 7,
            days = listOf(
                TrendsDay(date = "2026-07-09", calories = 2000.0),
                TrendsDay(date = "2026-07-10", calories = 2100.0),
            ),
        )

        assertEquals("2026-07-10", trendsAnchor(payload))
        assertEquals("2026-07-09", trendsAnchor(payload.copy(endDate = "2026-07-09")))
        assertNull(trendsAnchor(null))
    }

    @Test
    fun `weight days average entries per day in the requested unit`() {
        val data = state(
            weights = listOf(
                WeightEntry(id = "a", weightG = 80_000.0, loggedAtIso = iso(1, hour = 8)),
                WeightEntry(id = "b", weightG = 78_000.0, loggedAtIso = iso(1, hour = 20)),
                WeightEntry(id = "c", weightG = 79_000.0, loggedAtIso = iso(0, hour = 8)),
            ),
            targetG = 75_000.0,
            unit = "lb",
        )

        val days = data.weightDays(endDate = null, unit = "lb")
        assertEquals(listOf(day(1), day(0)), days.map { it.date })
        // The display unit's full value, not a 0.1-rounded one: the renderer
        // rounds to the user's precision.
        assertEquals(gramsToDisplay(79_000.0, "lb"), days.first().weight, 1e-9)
        assertEquals(gramsToDisplay(79_000.0, "lb"), days.last().weight, 1e-9)
        assertEquals(gramsToDisplay(75_000.0, "lb"), data.weightTarget("lb")!!, 1e-9)
    }

    @Test
    fun `weight payloads carry the precision setting`() {
        val base = WeightTrendsPayload(
            endDate = day(0),
            unit = "kg",
            defaultRange = 30,
        )
        val data = state(
            weights = listOf(WeightEntry(id = "a", weightG = 75_050.0, loggedAtIso = iso(0))),
            unit = "kg",
            precision = 0.05,
        )

        val trends = data.weightTrendsPayload(base)!!
        assertEquals(0.05, trends.precision!!, 0.0)
        // A 0.05 kg grid reading survives to the payload unrounded.
        assertEquals(75.05, trends.days.single().weight, 1e-9)

        val row = data.liveWeight("kg")
        assertEquals(0.05, row.precision!!, 0.0)
        assertEquals(75.05, row.current!!, 1e-9)

        // The 0.1 default carries no precision: one decimal, as the setting reads.
        assertNull(
            state(
                weights = listOf(
                    WeightEntry(id = "b", weightG = 75_000.0, loggedAtIso = iso(0)),
                ),
            ).liveWeight("kg").precision,
        )
    }

    @Test
    fun `weight payload keeps a past window and needs live weigh-ins`() {
        val base = WeightTrendsPayload(
            endDate = day(40),
            unit = "kg",
            target = 75.0,
            defaultRange = 30,
        )
        val data = state(
            weights = listOf(
                WeightEntry(id = "old", weightG = 80_000.0, loggedAtIso = iso(45)),
                WeightEntry(id = "recent", weightG = 74_000.0, loggedAtIso = iso(2)),
            ),
            targetG = 72_000.0,
            unit = "kg",
        )

        val live = data.weightTrendsPayload(base)!!
        assertEquals(base.endDate, live.endDate)
        // The requested 30-day window ends at the payload's end date, so the
        // weigh-in from two days ago stays out of it.
        assertEquals(listOf(day(45)), live.days.map { it.date })
        assertEquals(72.0, live.target!!, 0.0)

        assertNull(state().weightTrendsPayload(base))
    }

    @Test
    fun `goal progress weight row recomputes the latest weigh-in and target`() {
        val data = state(
            weights = listOf(WeightEntry(id = "a", weightG = 74_000.0, loggedAtIso = iso(1))),
            targetG = 75_000.0,
            unit = "kg",
        )

        val row = data.liveWeight(fallbackUnit = "lb")
        assertEquals(74.0, row.current!!, 0.0)
        assertEquals(75.0, row.target!!, 0.0)
        assertEquals("kg", row.unit)
        assertEquals(day(1), row.loggedOn)
    }

    @Test
    fun `shopping payload counts active items and names the first three`() {
        val products = (1..4).map {
            Product(
                id = "p$it",
                name = "Item $it",
                normalizedName = "item $it",
                createdAtIso = iso(10),
            )
        }
        val items = products.mapIndexed { index, product ->
            ShoppingItem(
                id = "i$index",
                productId = product.id,
                quantity = 1.0,
                addedBy = HouseholdActor.USER,
                createdAtIso = iso(4L - index),
            )
        } + ShoppingItem(
            id = "bought",
            productId = "p1",
            quantity = 1.0,
            addedBy = HouseholdActor.USER,
            createdAtIso = iso(0),
            purchasedAtIso = iso(0),
        )

        val payload = LiveShopping(items, products).payload()
        assertEquals(4, payload.activeCount)
        assertEquals(listOf("Item 1", "Item 2", "Item 3"), payload.names)
    }
}
