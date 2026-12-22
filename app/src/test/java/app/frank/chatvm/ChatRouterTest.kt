package app.frank.chatvm

import app.frank.chat.ChatSession
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.personas.Persona
import app.frank.personas.PersonaRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatRouterTest {

    private lateinit var repo: PersonaRepository

    @Before
    fun setUp() {
        repo = PersonaRepository(TestStores.personas(TestDb.inMemory()))
    }

    @Test
    fun `session personaId wins over repo selection`() {
        val custom = Persona(name = "C", systemPrompt = "custom prompt")
        repo.store.upsert(custom)
        val other = Persona(name = "O", systemPrompt = "other prompt")
        repo.store.upsert(other)
        repo.select(other.id)
        val s = ChatSession(personaId = custom.id)
        assertEquals("custom prompt", ChatRouter.resolveSystemPrompt(s, repo))
    }

    @Test
    fun `no session override falls back to repo selected`() {
        val other = Persona(name = "O", systemPrompt = "selected prompt")
        repo.store.upsert(other)
        repo.select(other.id)
        assertEquals("selected prompt", ChatRouter.resolveSystemPrompt(ChatSession(), repo))
    }

    @Test
    fun `unknown session personaId falls through to current`() {
        val s = ChatSession(personaId = "ghost")
        assertEquals(repo.store.getDefault().systemPrompt, ChatRouter.resolveSystemPrompt(s, repo))
    }

    @Test
    fun `nothing set resolves to default persona`() {
        assertEquals(
            repo.store.getDefault().systemPrompt,
            ChatRouter.resolveSystemPrompt(ChatSession(), repo)
        )
    }

    @Test
    fun `buildSystem appends extra with blank line`() {
        assertEquals("a\n\nb", ChatRouter.buildSystem("a", "b"))
    }

    @Test
    fun `buildSystem blank extra returns prompt unchanged`() {
        assertEquals("a", ChatRouter.buildSystem("a", ""))
        assertEquals("a", ChatRouter.buildSystem("a", "  "))
        assertFalse(ChatRouter.buildSystem("a", "").endsWith("\n"))
        assertTrue(ChatRouter.buildSystem("a", "x").contains("\n\n"))
    }
}
