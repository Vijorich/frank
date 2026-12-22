package app.frank.nutrition

import app.frank.db.AppDatabase
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.db.closeAndReopen
import app.frank.household.Product
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class NutritionStoreWriteRetryTest {

    private val context: android.content.Context =
        androidx.test.core.app.ApplicationProvider.getApplicationContext()

    private class Ctx(dir: File) {
        val file = File(dir, "frank.db")
        var db: AppDatabase = TestDb.file(dir)
            private set

        fun reopen(): AppDatabase {
            db = db.closeAndReopen(file)
            return db
        }
    }

    private fun freshCtx(): Ctx =
        Ctx(File(context.cacheDir, "nutretry-" + System.nanoTime()).apply { mkdirs() })

    private fun store(ctx: Ctx, failures: AtomicInteger) =
        TestStores.nutrition(
            ctx.db,
            retryBaseMs = 60_000L,
            faultInjector = { if (failures.getAndDecrement() > 0) throw java.io.IOException("disk full (injected)") },
        )

    @Test
    fun `failed write raises the flag and keeps the data queued`() {
        val failures = AtomicInteger(1)
        val store = store(freshCtx(), failures)
        store.updateMeals {
            it + Meal(
                id = "m1", description = "Soup", mealType = "lunch",
                calories = 200.0, loggedAtIso = "2026-06-20T12:00:00Z",
            )
        }
        runBlocking { store.flush() }
        assertTrue(
            "lastWriteFailed must surface while the write fails",
            store.lastWriteFailed.value
        )

        runBlocking {
            store.updateGoals { it.copy(dailyCalories = 2100.0) }
            store.flush()
        }
        assertFalse(store.lastWriteFailed.value)
    }

    @Test
    fun `flag clears once every pending table is written`() {
        val failures = AtomicInteger(0)
        val store = store(freshCtx(), failures)
        store.updateWater { it + WaterEntry("w1", 250, "2026-06-20T12:00:00Z") }
        runBlocking { store.flush() }
        assertFalse(store.lastWriteFailed.value)
    }

    @Test
    fun `retried data lands in the database after recovery`() {
        val ctx = freshCtx()
        val failures = AtomicInteger(1)
        val store = store(ctx, failures)
        store.updateMeals {
            it + Meal(
                id = "m9",
                description = "Tea",
                mealType = "snack",
                loggedAtIso = "2026-06-20T12:00:00Z"
            )
        }
        runBlocking { store.flush() }
        assertTrue(store.lastWriteFailed.value)
        store.updateMeals {
            it + Meal(
                id = "m10",
                description = "Coffee",
                mealType = "snack",
                loggedAtIso = "2026-06-20T12:05:00Z"
            )
        }
        runBlocking { store.flush() }
        assertFalse(store.lastWriteFailed.value)
        val reloaded = TestStores.nutrition(ctx.reopen())
        assertEquals(setOf("m9", "m10"), reloaded.meals.value.map { it.id }.toSet())
    }
}

@RunWith(RobolectricTestRunner::class)
class HouseholdStoreWriteRetryTest {

    @Test
    fun `failed write is retried on the next flush and the flag clears`() = runBlocking {
        val failures = AtomicInteger(1)
        val store = TestStores.household(
            TestDb.inMemory(),
            retryBaseMs = 60_000L,
            faultInjector = { if (failures.getAndDecrement() > 0) throw java.io.IOException("disk full (injected)") },
        )
        store.updateProducts {
            it + Product(
                id = "p1",
                name = "Milk",
                normalizedName = "milk",
                createdAtIso = "2026-06-20T08:00:00Z"
            )
        }
        store.flush()
        assertTrue(store.lastWriteFailed.value)

        store.updateShoppingItems {
            it + app.frank.household.ShoppingItem(
                id = "s1",
                productId = "p1",
                quantity = 1.0,
                addedBy = app.frank.household.HouseholdActor.USER,
                createdAtIso = "2026-06-20T08:00:00Z",
            )
        }
        store.flush()
        assertFalse(store.lastWriteFailed.value)
        assertEquals(listOf("Milk"), store.products.value.map { it.name })
    }

    @Test
    fun `nested suspendWrites need matching resumeWrites before writes run`() = runBlocking {
        val dir = File.createTempFile("hnest", "test").apply { delete(); mkdirs() }
        val store = TestStores.household(TestDb.forDir(dir))
        store.suspendWrites()
        store.suspendWrites()
        store.resumeWrites() // one owner released — the outer one must keep writes deferred

        store.updateProducts {
            it + Product(
                id = "p1",
                name = "Milk",
                normalizedName = "milk",
                createdAtIso = "2026-06-20T08:00:00Z"
            )
        }
        store.flush()
        assertTrue(
            "writes must stay deferred while an outer owner holds them",
            TestStores.household(TestDb.forDir(dir)).products.value.isEmpty(),
        )

        store.resumeWrites() // last release — writes run now
        store.flush()
        assertEquals(
            listOf("Milk"),
            TestStores.household(TestDb.forDir(dir)).products.value.map { it.name })
    }
}
