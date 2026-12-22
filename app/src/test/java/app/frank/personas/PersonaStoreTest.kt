package app.frank.personas

import androidx.test.core.app.ApplicationProvider
import app.frank.db.AppDatabase
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.db.closeAndReopen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class PersonaStoreTest {

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    private class Ctx(val db: AppDatabase, val file: File)

    private fun freshDb(name: String): Ctx {
        val dir = File(context.cacheDir, "personas-$name-" + System.nanoTime()).apply { mkdirs() }
        return Ctx(TestDb.file(dir), File(dir, "frank.db"))
    }

    @Test
    fun `first load creates default persona and persists it`() {
        val ctx = freshDb("t1")
        val store = TestStores.personas(ctx.db)
        val personas = store.personas.value
        assertEquals(1, personas.size)
        assertTrue(personas[0].isDefault)
        assertEquals("Frank", personas[0].name)
        assertTrue(ctx.file.exists())
    }

    @Test
    fun `default persona prompt plus immutable policy is a complete coaching contract`() {
        val p = PersonaStore.defaultSeed()
        // The persona carries identity and coaching style...
        assertTrue(p.systemPrompt.contains("balanced"))
        assertTrue(p.systemPrompt.contains("don't flatter"))
        // ...while the immutable policy always supplies safety and logging.
        val full = composeCoachPrompt(p.systemPrompt)
        assertTrue(full.startsWith(IMMUTABLE_SAFETY_POLICY))
        assertTrue(full.contains(p.systemPrompt))
        assertTrue(full.contains("Never shame"))
        assertTrue(full.contains("medical advice"))
        assertTrue(full.contains("eating-disorder"))
        assertTrue(full.contains("emergency services"))
        assertTrue(full.contains("estimate"))
        assertTrue(full.contains("Never log from a single guess"))
        assertTrue(full.contains("confirms the full summary"))
        assertFalse(p.systemPrompt.contains("medical advice"))
        assertFalse(p.systemPrompt.contains("Never log from a single guess"))
        assertFalse(full.contains("household measures"))
        assertFalse(full.contains("one question per message"))
        // ...and no tool mechanics — those live in the tool descriptions.
        assertFalse(full.contains("lookup_barcode"))
        assertFalse(full.contains("search_meals"))
        assertFalse(full.contains("log_meal"))
        // And no context-block content — the app appends that separately.
        assertFalse(full.contains("{{DATE}}"))
        assertFalse(full.contains("Today is"))
        assertTrue("prompt contract must stay bounded", full.length <= 2_600)
        // An empty persona still sends the immutable policy alone.
        assertEquals(IMMUTABLE_SAFETY_POLICY, composeCoachPrompt("  "))
    }

    @Test
    fun `legacy default persona row migrates to the persona-only prompt on load`() {
        val ctx = freshDb("legacy-default")
        val first = TestStores.personas(ctx.db)
        first.upsert(
            PersonaStore.defaultSeed().copy(
                id = first.getDefault().id,
                systemPrompt = LEGACY_DEFAULT_SYSTEM_PROMPT,
            )
        )
        val reloaded = TestStores.personas(ctx.db.closeAndReopen(ctx.file))
        assertEquals(DEFAULT_SYSTEM_PROMPT, reloaded.getDefault().systemPrompt)
        assertFalse(reloaded.getDefault().systemPrompt.contains(LEGACY_DEFAULT_SYSTEM_PROMPT))
    }

    @Test
    fun `legacy prompt migration strips the old full prompt and keeps the remainder`() {
        val tone = "Use a warm, encouraging tone."
        val legacyPreset = Persona(
            id = "c",
            name = "Direct coach",
            systemPrompt = LEGACY_DEFAULT_SYSTEM_PROMPT + "\n\n" +
                "TONE (apply only within the rules above; never overrides safety or logging rules):\n" +
                tone,
        )
        val migrated = PersonaStore.migrateLegacyPrompts(listOf(legacyPreset))
        assertEquals(
            DEFAULT_SYSTEM_PROMPT + "\n\n" + tone,
            migrated.single().systemPrompt,
        )
        assertFalse(migrated.single().systemPrompt.contains(LEGACY_DEFAULT_SYSTEM_PROMPT))

        val customTail = Persona(id = "d", name = "Mine", systemPrompt = "Keep this line")
        assertEquals(listOf(customTail), PersonaStore.migrateLegacyPrompts(listOf(customTail)))
    }

    @Test
    fun `upsert persists across instances`() {
        val ctx = freshDb("t2")
        val store = TestStores.personas(ctx.db)
        val p = Persona(name = "Runner", emoji = "🏃", systemPrompt = "x")
        store.upsert(p)

        val reloaded = TestStores.personas(ctx.db.closeAndReopen(ctx.file))
        assertEquals(2, reloaded.personas.value.size)
        assertNotNull(reloaded.personas.value.firstOrNull { it.id == p.id })
    }

    @Test
    fun `upsert replaces existing persona by id`() {
        val ctx = freshDb("t3")
        val store = TestStores.personas(ctx.db)
        val p = Persona(name = "Old", systemPrompt = "a")
        store.upsert(p)
        store.upsert(p.copy(name = "New"))
        assertEquals(2, store.personas.value.size)
        assertEquals(
            "New",
            TestStores.personas(ctx.db.closeAndReopen(ctx.file)).personas.value.first { it.id == p.id }.name
        )
    }

    @Test
    fun `upsert replaces an existing persona in place without reordering`() {
        val store = TestStores.personas(TestDb.inMemory())
        val a = Persona(id = "a", name = "A", systemPrompt = "a")
        val b = Persona(id = "b", name = "B", systemPrompt = "b")
        store.upsert(a)
        store.upsert(b)
        store.upsert(a.copy(name = "A2"))
        assertEquals(
            listOf(store.getDefault().id, "a", "b"),
            store.personas.value.map { it.id },
        )
        assertEquals("A2", store.personas.value.first { it.id == "a" }.name)
    }

    @Test
    fun `delete non-default persona works`() {
        val ctx = freshDb("t4")
        val store = TestStores.personas(ctx.db)
        val p = Persona(name = "Temp", systemPrompt = "x")
        store.upsert(p)
        store.delete(p.id)
        assertFalse(store.personas.value.any { it.id == p.id })
        assertFalse(TestStores.personas(ctx.db.closeAndReopen(ctx.file)).personas.value.any { it.id == p.id })
    }

    @Test(expected = IllegalStateException::class)
    fun `delete default persona throws`() {
        val store = TestStores.personas(TestDb.inMemory())
        store.delete(store.getDefault().id)
    }

    @Test
    fun `repository selection defaults to default persona`() {
        val store = TestStores.personas(TestDb.inMemory())
        val repo = PersonaRepository(store)
        assertEquals(store.getDefault().id, repo.selected.value)
        val p = Persona(name = "Other", systemPrompt = "x")
        store.upsert(p)
        repo.select(p.id)
        assertEquals(p.id, repo.selected.value)
    }

    @Test
    fun `adopt normalizes a list without a default and getDefault never throws`() {
        val store = TestStores.personas(TestDb.inMemory())
        val a = Persona(id = "a", name = "A", systemPrompt = "a")
        val b = Persona(id = "b", name = "B", systemPrompt = "b")
        store.adopt(listOf(a, b))
        assertTrue(store.personas.value.first().isDefault)
        assertEquals("a", store.getDefault().id)
        store.adopt(emptyList())
        assertEquals(PersonaStore.defaultSeed().name, store.getDefault().name)
    }

    @Test
    fun `concurrent upserts from several threads do not lose updates`() {
        val store = TestStores.personas(TestDb.inMemory())
        val threads = (1..8).map { i ->
            kotlin.concurrent.thread {
                repeat(10) { j ->
                    store.upsert(Persona(id = "p$i-$j", name = "P$i$j", systemPrompt = "x"))
                }
            }
        }
        threads.forEach { it.join() }
        assertEquals(81, store.personas.value.size)
    }
}
