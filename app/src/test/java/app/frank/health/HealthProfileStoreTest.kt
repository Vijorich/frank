package app.frank.health

import androidx.test.core.app.ApplicationProvider
import app.frank.db.AppDatabase
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.db.closeAndReopen
import app.frank.healthconnect.CycleTrackingPort
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class HealthProfileStoreTest {

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    private class Ctx(val db: AppDatabase, val file: File)

    private fun freshDb(): Ctx {
        val dir = File(context.cacheDir, "hp-" + System.nanoTime()).apply { mkdirs() }
        val file = File(dir, "frank.db")
        return Ctx(TestDb.file(dir), file)
    }

    @Test
    fun `saves and reloads profile round trip`() = runBlocking {
        val ctx = freshDb()
        val store = TestStores.health(ctx.db)
        val repo = HealthProfileRepository(store)
        repo.update {
            it.copy(name = "Alex", heightCm = 175f, sex = Sex.FEMALE, allergies = listOf("peanut"))
        }
        store.flush()
        val reloaded =
            HealthProfileRepository(TestStores.health(ctx.db.closeAndReopen(ctx.file))).profile.value
        assertEquals("Alex", reloaded.name)
        assertEquals(175f, reloaded.heightCm!!, 0.001f)
        assertEquals(Sex.FEMALE, reloaded.sex)
        assertEquals(listOf("peanut"), reloaded.allergies)
    }

    @Test
    fun `first load seeds empty optional profile`() {
        val store = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        val p = store.profile.value
        assertNull(p.heightCm)
        assertNull(p.sex)
        assertTrue(p.isEmpty)
    }

    @Test
    fun `height is nullable and independent of other fields`() = runBlocking {
        val ctx = freshDb()
        val store = TestStores.health(ctx.db)
        val repo = HealthProfileRepository(store)
        repo.update { it.copy(heightCm = 170f) }
        store.flush()
        val p =
            HealthProfileRepository(TestStores.health(ctx.db.closeAndReopen(ctx.file))).profile.value
        assertEquals(170f, p.heightCm!!, 0.001f)
        assertNull(p.birthDateIso)
    }

    @Test
    fun `no write lands when update is a no-op`() = runBlocking {
        val ctx = freshDb()
        val store = TestStores.health(ctx.db)
        val repo = HealthProfileRepository(store)
        repo.update { it.copy(name = "Alex") }
        store.flush()
        repo.update { it }
        store.flush()
        val reopened = HealthProfileRepository(TestStores.health(ctx.db.closeAndReopen(ctx.file)))
        assertEquals("Alex", reopened.profile.value.name)
    }

    @Test
    fun `setting the profile to male clears the cycle opt-in`() {
        val cycle = object : CycleTrackingPort {
            override var enabled: Boolean = true
                set(value) {
                    field = value
                    if (!value) {
                        periodStartsIso = emptyList()
                        flowLogIso = emptyList()
                    }
                }
            override var periodStartsIso: List<String> = listOf("2026-08-01")
            override var flowLogIso: List<String> = listOf("2026-08-01|medium")
        }
        val repo = HealthProfileRepository(
            TestStores.health(TestDb.inMemory()),
            cycle,
        )
        repo.update { it.copy(sex = Sex.FEMALE) }
        assertTrue(cycle.enabled)

        repo.update { it.copy(sex = Sex.MALE) }
        assertFalse(cycle.enabled)
        assertTrue(cycle.periodStartsIso.isEmpty())
        assertTrue(cycle.flowLogIso.isEmpty())
    }

    @Test
    fun `failed write raises the flag and the retry lands after recovery`() = runBlocking {
        val ctx = freshDb()
        val failures = AtomicInteger(1)
        val store = TestStores.health(
            ctx.db,
            retryBaseMs = 60_000L,
            faultInjector = { if (failures.getAndDecrement() > 0) throw IOException("disk full (injected)") },
        )
        store.update { it.copy(name = "Alex") }
        store.flush()
        assertTrue(store.lastWriteFailed.value)

        store.update { it.copy(name = "Alexa") }
        store.flush()
        assertFalse(store.lastWriteFailed.value)
        val reloaded =
            HealthProfileRepository(TestStores.health(ctx.db.closeAndReopen(ctx.file))).profile.value
        assertEquals("Alexa", reloaded.name)
    }
}
