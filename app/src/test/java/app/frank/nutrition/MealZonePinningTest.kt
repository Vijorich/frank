package app.frank.nutrition

import app.frank.db.TestDb
import app.frank.db.TestStores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A meal's diary day is pinned to the profile zone it was logged in, so changing the
 * timezone setting afterwards never moves logged meals to another day. Legacy rows
 * written before the `zoneId` column keep following the current profile zone. Meals
 * only: water and weight day keys deliberately stay on the current profile zone.
 */
@RunWith(RobolectricTestRunner::class)
class MealZonePinningTest {

    private fun repo(store: NutritionStore = TestStores.nutrition(TestDb.inMemory())) =
        NutritionRepository(store)

    private fun fields(description: String = "Oat porridge") = NutritionRepository.MealFields(
        description = description,
        mealType = "breakfast",
        calories = 320.0,
        proteinG = 12.0,
        carbsG = 50.0,
        fatG = 8.0,
        fiberG = 6.0,
        sugarG = 4.0,
        caffeineMg = null,
        notes = null,
    )

    /** 12:00Z is 02:00 the NEXT day at UTC+14 and 01:00 the SAME day at UTC-11. */
    private val iso = "2026-07-01T12:00:00Z"

    @Test
    fun `a meal keeps its diary day after the profile zone moves`() {
        val r = repo()
        r.updateSettings { it.copy(timezone = "Pacific/Kiritimati") } // UTC+14
        r.logMeal(fields(), iso, "")
        assertEquals("Pacific/Kiritimati", r.meals.value.single().zoneId)
        assertEquals(1, r.mealsOn("2026-07-02").size)
        assertEquals(0, r.mealsOn("2026-07-01").size)

        r.updateSettings { it.copy(timezone = "Pacific/Midway") } // UTC-11

        assertEquals(
            "the pinned meal must not slide to the previous day",
            1,
            r.mealsOn("2026-07-02").size,
        )
        assertEquals(0, r.mealsOn("2026-07-01").size)
    }

    @Test
    fun `a legacy meal without a stamped zone follows the current profile zone`() {
        val store = TestStores.nutrition(TestDb.inMemory())
        val r = repo(store)
        r.updateSettings { it.copy(timezone = "UTC") }
        store.updateMeals { list ->
            list + Meal(
                id = "legacy",
                description = "Legacy dinner",
                mealType = "dinner",
                calories = 600.0,
                loggedAtIso = "2026-07-01T23:30:00Z",
                idempotencyKey = "legacy-key",
            )
        }
        assertNull(r.meals.value.single().zoneId)
        assertEquals(1, r.mealsOn("2026-07-01").size)

        r.updateSettings { it.copy(timezone = "Pacific/Kiritimati") } // UTC+14

        assertEquals(
            "an unstamped row keeps the old current-zone behavior",
            0,
            r.mealsOn("2026-07-01").size,
        )
        assertEquals(1, r.mealsOn("2026-07-02").size)
    }

    @Test
    fun `delete undo restores the meal on its pinned day`() {
        val r = repo()
        r.updateSettings { it.copy(timezone = "Pacific/Kiritimati") }
        val logged = r.logMeal(
            NutritionRepository.MealFields(
                description = "",
                mealType = "lunch",
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                items = listOf(MealItemInput("Chicken", grams = 150.0, calories = 247.0)),
            ),
            iso,
            "",
        )
        val items = r.mealItemsFor(logged.meal.id)
        assertTrue(r.deleteMeal(logged.meal.id))
        assertTrue(r.restoreMeal(logged.meal, items))

        val restored = r.meals.value.single()
        assertEquals("Pacific/Kiritimati", restored.zoneId)
        assertEquals(1, r.mealsOn("2026-07-02").size)
        assertEquals(1, r.mealItemsFor(restored.id).size)

        // ...and it stays there after a profile-zone change.
        r.updateSettings { it.copy(timezone = "Pacific/Midway") }
        assertEquals(1, r.mealsOn("2026-07-02").size)
    }

    @Test
    fun `water day keys keep following the current profile zone`() {
        val r = repo()
        r.updateSettings { it.copy(timezone = "UTC") }
        r.logWater(500, iso)
        assertEquals(1, r.waterOn("2026-07-01").size)

        r.updateSettings { it.copy(timezone = "Pacific/Kiritimati") }

        assertEquals(0, r.waterOn("2026-07-01").size)
        assertEquals(1, r.waterOn("2026-07-02").size)
    }

    @Test
    fun `the diary index still rebuilds when the profile zone changes`() {
        // Legacy rows are the reason the current zone is part of the index cache key:
        // a warm index must re-bucket them when the zone moves.
        val store = TestStores.nutrition(TestDb.inMemory())
        val r = repo(store)
        r.updateSettings { it.copy(timezone = "UTC") }
        store.updateMeals { list ->
            list + Meal(
                id = "legacy-warm",
                description = "Warm index meal",
                mealType = "snack",
                loggedAtIso = "2026-07-01T23:30:00Z",
                idempotencyKey = "warm",
            )
        }
        assertEquals(1, r.mealsOn("2026-07-01").size) // warms the index

        r.updateSettings { it.copy(timezone = "Pacific/Kiritimati") }

        assertEquals(0, r.mealsOn("2026-07-01").size)
        assertEquals(1, r.mealsOn("2026-07-02").size)
    }

    @Test
    fun `an edit after a zone change keeps the logged instant and its pinned clock`() {
        // The meal editor prefills the day (Meal.diaryDayKey) and the clock in the
        // meal's own zone (MealDialog's editZone) and parses them back the same way.
        // Reading the clock in the profile zone instead would prefill zone B's time
        // and re-saving an untouched edit would rewrite the instant — and, for an
        // instant near midnight, move the meal a day.
        val r = repo()
        r.updateSettings { it.copy(timezone = "Pacific/Kiritimati") } // UTC+14
        val meal = r.logMeal(fields(), iso, "").meal // 02:00 on 2026-07-02 there

        r.updateSettings { it.copy(timezone = "Pacific/Midway") } // UTC-11
        val zone = r.zone()
        val existing = r.meals.value.single()
        val editZone = existing.logZone(zone)
        val instant = parseInstantOrNull(existing.loggedAtIso)!!

        assertEquals("02:00", NutritionFormats.formatTime(instant, editZone))
        assertEquals(
            "the profile zone would show the previous day's 01:00",
            "01:00",
            NutritionFormats.formatTime(instant, zone),
        )

        val roundTrip = parseLocalToIso(
            existing.diaryDayKey(zone)!!,
            NutritionFormats.formatTime(instant, editZone),
            editZone,
        )
        assertEquals("day + clock in one zone round-trip the instant", iso, roundTrip)

        val edited = r.updateMeal(meal.id) {
            it.copy(loggedAtIso = roundTrip, description = "Edited porridge")
        }!!
        assertEquals(iso, edited.loggedAtIso)
        assertEquals(1, r.mealsOn("2026-07-02").size)
        assertEquals("Edited porridge", r.mealsOn("2026-07-02").single().description)
    }

    @Test
    fun `an earlier pinned meal day sets the analytics window start after a zone change`() {
        // AnalyticsViewModel's earliest-data-date (AnalyticsViewModel.kt:131-138) takes
        // its MEAL component from the pinned day and its water/weight/measurement
        // components from the current profile zone. The pinned day here is LATER than
        // the day zone B gives the same instant (02 vs 01), so a current-zone
        // recomputation would have started the analytics window a day too early.
        val r = repo()
        r.updateSettings { it.copy(timezone = "Pacific/Kiritimati") } // UTC+14
        r.logMeal(fields(), iso, "") // pinned diary day: 2026-07-02
        r.logWeight(75_000.0, "2026-07-05T12:00:00Z")

        r.updateSettings { it.copy(timezone = "Pacific/Midway") } // UTC-11
        val zone = r.zone()
        val meal = r.meals.value.single()

        assertEquals("2026-07-02", meal.diaryDayKey(zone))
        assertEquals(
            "the current zone would read the same instant as the previous day",
            "2026-07-01",
            dayKeyOrNull(meal.loggedAtIso, zone),
        )

        val mealDays = r.meals.value.mapNotNull { it.diaryDayKey(zone) }
        val otherDays = (r.water.value.map { it.loggedAtIso } +
            r.weight.value.map { it.loggedAtIso } +
            r.measurements.value.map { it.loggedAtIso })
            .mapNotNull { dayKeyOrNull(it, zone) }
        assertEquals(
            "the window starts on the meal's pinned day, not on zone B's day for it",
            "2026-07-02",
            (mealDays + otherDays).minOrNull(),
        )
    }
}
