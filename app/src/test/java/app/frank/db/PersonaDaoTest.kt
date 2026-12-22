package app.frank.db

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.personas.Persona
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersonaDaoTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun persona(id: String, name: String, isDefault: Boolean = false) = Persona(
        id = id, name = name, emoji = "🥗", systemPrompt = "prompt", isDefault = isDefault,
    )

    @Test
    fun `upsertAll insert then get then deleteAll round-trips`() = runBlocking {
        val dao = db.personaDao()
        assertEquals(emptyList<Persona>(), dao.all())
        dao.upsertAll(listOf(persona("p1", "Coach", isDefault = true)))
        assertEquals(listOf("Coach"), dao.all().map { it.name })
        dao.upsertAll(listOf(persona("p1", "Coach2")))
        assertEquals(1, dao.all().size)
        assertEquals("Coach2", dao.all().first().name)
        dao.deleteAll()
        assertEquals(emptyList<Persona>(), dao.all())
    }

    @Test
    fun `replaceAll swaps the whole table atomically`() = runBlocking {
        val dao = db.personaDao()
        dao.upsertAll(listOf(persona("old", "Old")))
        dao.replaceAll(listOf(persona("new1", "New1", isDefault = true), persona("new2", "New2")))
        assertEquals(listOf("New1", "New2"), dao.all().sortedBy { it.id }.map { it.name })
    }

    @Test
    fun `DatabaseFactory opens a file database and data survives close reopen`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = java.io.File(context.cacheDir, "factory-${System.nanoTime()}.db")
        val factoryDb = DatabaseFactory.open(context, file)
        factoryDb.personaDao().upsertAll(listOf(persona("f1", "Persistent")))
        factoryDb.close()
        assertEquals(true, file.exists())
        val reopened = DatabaseFactory.open(context, file)
        assertEquals(listOf("Persistent"), reopened.personaDao().all().map { it.name })
        reopened.close()
    }
}
