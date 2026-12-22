package app.frank.nutrition

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.db.closeAndReopen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Repo-level write validation. The coach tools and the manual editors already bound
 * every nutrient; these tests pin the same bounds at the ops layer (the import and
 * plan seams went through unvalidated) and the single-transaction meal+items write.
 */
@RunWith(RobolectricTestRunner::class)
class MealWriteValidationTest {

    private val context: android.content.Context =
        androidx.test.core.app.ApplicationProvider.getApplicationContext()

    private fun repo(store: NutritionStore = TestStores.nutrition(TestDb.inMemory())) =
        NutritionRepository(store)

    private fun fields(
        description: String = "Oat porridge",
        mealType: String = "breakfast",
        calories: Double? = 320.0,
        proteinG: Double? = 12.0,
        carbsG: Double? = 50.0,
        fatG: Double? = 8.0,
        fiberG: Double? = 6.0,
        sugarG: Double? = 4.0,
        caffeineMg: Double? = null,
        sodiumMg: Double? = null,
        items: List<MealItemInput> = emptyList(),
    ) = NutritionRepository.MealFields(
        description = description,
        mealType = mealType,
        calories = calories,
        proteinG = proteinG,
        carbsG = carbsG,
        fatG = fatG,
        fiberG = fiberG,
        sugarG = sugarG,
        caffeineMg = caffeineMg,
        sodiumMg = sodiumMg,
        items = items,
    )

    private val iso = "2026-07-01T08:00:00Z"

    @Test
    fun `logMeal rejects an out-of-range calories value and writes nothing`() {
        val r = repo()
        val failure = assertThrows(IllegalArgumentException::class.java) {
            r.logMeal(fields(calories = NutritionLimits.MAX_CALORIES + 1.0), iso, "")
        }
        assertEquals("calories out of range (0..10000): 10001", failure.message)
        assertTrue(r.meals.value.isEmpty())
    }

    @Test
    fun `logMeal rejects negative, NaN and infinite nutrients`() {
        val r = repo()
        assertThrows(IllegalArgumentException::class.java) {
            r.logMeal(fields(proteinG = -0.1), iso, "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            r.logMeal(fields(sugarG = Double.NaN), iso, "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            r.logMeal(fields(caffeineMg = Double.POSITIVE_INFINITY), iso, "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            r.logMeal(fields(sodiumMg = NutritionLimits.MAX_SODIUM_MG + 1.0), iso, "")
        }
        assertTrue(r.meals.value.isEmpty())
    }

    @Test
    fun `logMeal bounds item nutrients and portion grams`() {
        val r = repo()
        assertThrows(IllegalArgumentException::class.java) {
            r.logMeal(
                fields(
                    calories = null,
                    proteinG = null,
                    carbsG = null,
                    fatG = null,
                    fiberG = null,
                    sugarG = null,
                    items = listOf(MealItemInput("Cake", calories = NutritionLimits.MAX_CALORIES + 5.0)),
                ),
                iso,
                "",
            )
        }
        val gramsFailure = assertThrows(IllegalArgumentException::class.java) {
            r.logMeal(
                fields(
                    calories = null,
                    proteinG = null,
                    carbsG = null,
                    fatG = null,
                    fiberG = null,
                    sugarG = null,
                    items = listOf(
                        MealItemInput(
                            "Soup",
                            grams = NutritionLimits.MAX_GRAMS_G + 1.0,
                            calories = 100.0,
                        )
                    ),
                ),
                iso,
                "",
            )
        }
        assertEquals("grams out of range (0..100000): 100001", gramsFailure.message)
        assertTrue(r.meals.value.isEmpty())
    }

    @Test
    fun `logMeal rejects an unparseable logged-at and writes nothing`() {
        val r = repo()
        val failure = assertThrows(IllegalArgumentException::class.java) {
            r.logMeal(fields(), "yesterday", "")
        }
        assertTrue(failure.message.orEmpty(), failure.message!!.startsWith("logged_at is invalid"))
        assertTrue(r.meals.value.isEmpty())
    }

    @Test
    fun `logMeal does not restrict the meal type`() {
        // Imports carry types the editors never offer; the schema intentionally keeps the
        // column free-form.
        val r = repo()
        val logged = r.logMeal(fields(mealType = "second-breakfast"), iso, "")
        assertEquals("second-breakfast", logged.meal.mealType)
    }

    @Test
    fun `updateMeal rejects an out-of-range result and keeps the stored row`() {
        val r = repo()
        val meal = r.logMeal(fields(), iso, "").meal

        assertThrows(IllegalArgumentException::class.java) {
            r.updateMeal(meal.id) { it.copy(calories = NutritionLimits.MAX_CALORIES * 2) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            r.updateMeal(meal.id) { it.copy(fatG = -1.0) }
        }
        assertEquals(320.0, r.meals.value.single().calories!!, 0.0)

        // A valid edit still lands.
        assertEquals(330.0, r.updateMeal(meal.id) { it.copy(calories = 330.0) }!!.calories!!, 0.0)
    }

    @Test
    fun `replacing a meal's items persists the meal and its items in one write`() = runBlocking {
        val dir = File(context.cacheDir, "mealreplace-" + System.nanoTime()).apply { mkdirs() }
        val persists = AtomicInteger(0)
        val db = TestDb.file(dir)
        val store = TestStores.nutrition(db, faultInjector = { persists.incrementAndGet() })
        val r = NutritionRepository(store)

        val meal = r.logMeal(
            fields(
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                items = listOf(MealItemInput("Chicken", grams = 150.0, calories = 247.0)),
            ),
            iso,
            "",
        ).meal
        store.flush()
        assertEquals(1, persists.get())

        // The totals are rewritten from the new items, so they must land with them:
        // two persists would let a crash store 260 kcal against the old row.
        r.replaceMealItems(
            meal.id,
            listOf(MealItemInput("Rice", grams = 200.0, calories = 260.0)),
        )
        store.flush()
        assertEquals("replace must be one persist, not one per table", 2, persists.get())

        val reloaded = TestStores.nutrition(db.closeAndReopen(File(dir, "frank.db")))
        assertEquals(260.0, reloaded.meals.value.single().calories!!, 0.0)
        assertEquals(listOf("Rice"), reloaded.mealItems.value.map { it.name })
    }

    @Test
    fun `duplicateMeal preserves the stored parent macros and copies items in one write`() = runBlocking {
        val dir = File(context.cacheDir, "mealdup-" + System.nanoTime()).apply { mkdirs() }
        val persists = AtomicInteger(0)
        val db = TestDb.file(dir)
        val store = TestStores.nutrition(db, faultInjector = { persists.incrementAndGet() })
        val r = NutritionRepository(store)

        val logged = r.logMeal(
            fields(
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                items = listOf(
                    MealItemInput("Chicken", grams = 150.0, calories = 247.0),
                    MealItemInput("Rice", grams = 200.0, calories = 260.0),
                ),
            ),
            iso,
            "",
        ).meal
        // Parent macros edited away from the item sums.
        val original = r.updateMeal(logged.id) {
            it.copy(calories = 600.0, proteinG = 40.0, fiberG = 7.0, sodiumMg = 700.0)
        }!!
        val originalItems = r.mealItemsFor(original.id)
        store.flush()
        val writesBefore = persists.get()

        val copy = r.duplicateMeal(original, "2026-07-02T09:00:00Z")
        store.flush()
        assertEquals("duplicate must be one persist", writesBefore + 1, persists.get())
        assertEquals(600.0, copy.calories!!, 0.0)
        assertEquals(40.0, copy.proteinG!!, 0.0)
        assertEquals(7.0, copy.fiberG!!, 0.0)
        assertEquals(700.0, copy.sodiumMg!!, 0.0)

        val reloaded = TestStores.nutrition(db.closeAndReopen(File(dir, "frank.db")))
        val reloadedCopy = reloaded.meals.value.single { it.id == copy.id }
        assertEquals("2026-07-02T09:00:00Z", reloadedCopy.loggedAtIso)
        assertEquals(r.zone().id, reloadedCopy.zoneId)
        assertEquals(600.0, reloadedCopy.calories!!, 0.0)
        assertEquals(
            originalItems.map { it.copy(id = "", mealId = "") },
            reloaded.mealItems.value.filter { it.mealId == copy.id }
                .sortedBy { it.sortIndex }
                .map { it.copy(id = "", mealId = "") },
        )
        // Source meal and rows are untouched.
        assertEquals(original, reloaded.meals.value.single { it.id == original.id })
        assertEquals(originalItems, r.mealItemsFor(original.id))
    }

    @Test
    fun `duplicateMeal rejects an invalid logged-at or missing source and writes nothing`() {
        val r = repo()
        val original = r.logMeal(fields(), iso, "").meal
        val itemsBefore = r.mealItemsFor(original.id)

        assertThrows(IllegalArgumentException::class.java) {
            r.duplicateMeal(original, "yesterday")
        }
        assertEquals(listOf(original), r.meals.value)
        assertEquals(itemsBefore, r.mealItemsFor(original.id))

        assertTrue(r.deleteMeal(original.id))
        assertThrows(IllegalStateException::class.java) {
            r.duplicateMeal(original, iso)
        }
        assertTrue(r.meals.value.isEmpty())
    }

    @Test
    fun `duplicateMeal never inherits the source external id`() {
        val r = repo()
        val original = r.logMeal(fields(), iso, "", sourceId = "plan-xyz").meal
        val copy = r.duplicateMeal(original, "2026-07-02T09:00:00Z")
        assertEquals(null, copy.sourceId)

        // Once the original is gone, a later import/plan retry with the same external
        // id must create a new row rather than dedup onto the duplicate.
        assertTrue(r.deleteMeal(original.id))
        val retry = r.logMeal(fields(description = "Retry"), iso, "", sourceId = "plan-xyz").meal
        assertEquals(2, r.meals.value.size)
        assertEquals(copy.id, r.meals.value.single { it.sourceId == null && it.description == original.description }.id)
        assertEquals("Retry", retry.description)
    }

    @Test
    fun `logMeal and its items are persisted in one transaction`() = runBlocking {
        val dir = File(context.cacheDir, "mealatomic-" + System.nanoTime()).apply { mkdirs() }
        val persists = AtomicInteger(0)
        val db = TestDb.file(dir)
        val store = TestStores.nutrition(db, faultInjector = { persists.incrementAndGet() })
        val r = NutritionRepository(store)

        val logged = r.logMeal(
            fields(
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                items = listOf(
                    MealItemInput("Chicken", grams = 150.0, calories = 247.0),
                    MealItemInput("Rice", grams = 200.0, calories = 260.0),
                ),
            ),
            iso,
            "",
        )
        store.flush()

        // One write, not one per table: the meal and its items commit together.
        assertEquals("meal + items must be a single persist", 1, persists.get())

        val reloaded = TestStores.nutrition(db.closeAndReopen(File(dir, "frank.db")))
        assertEquals(listOf(logged.meal.id), reloaded.meals.value.map { it.id })
        assertEquals(2, reloaded.mealItems.value.size)
        assertEquals(reloaded.meals.value.single().zoneId, r.zone().id)
    }
}
