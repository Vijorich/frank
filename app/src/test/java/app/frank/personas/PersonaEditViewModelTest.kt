package app.frank.personas

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.frank.awaitUntil
import app.frank.db.TestDb
import app.frank.db.TestStores
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** Turbine coverage for [PersonaEditViewModel]: save success/failure and prompt reset. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class PersonaEditViewModelTest {

    private val main = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun repo(faultInjector: (() -> Unit)? = null): PersonaRepository =
        PersonaRepository(TestStores.personas(TestDb.inMemory(), faultInjector = faultInjector))

    @Test
    fun `save commits a new persona trimmed and emits Saved`() = runTest {
        val repo = repo()
        val vm = PersonaEditViewModel(personaId = null, deps = PersonaEditScreenDeps(repo))
        vm.effects.test {
            vm.setName("Коуч ")
            vm.setEmoji("🥑")
            vm.setPrompt("Ты коуч.")
            vm.save()
            assertEquals(PersonaEditEffect.Saved, awaitItem())
            // Re-entrancy: saving must not park on true, or a retry save would be
            // silently swallowed by the guard and the VM would be a dead end.
            // A second commit still runs and emits.
            vm.save()
            assertEquals(PersonaEditEffect.Saved, awaitItem())
        }
        // The second save creates its own row (create-new mints a fresh id each
        // commit), so look the drafts up with firstOrNull.
        val saved = repo.personas.value.firstOrNull { it.name == "Коуч" }
        assertNotNull(saved)
        assertEquals("🥑", saved?.emoji)
        assertEquals("Ты коуч.", saved?.systemPrompt)
    }

    @Test
    fun `an unsaved persona draft survives view-model reconstruction`() = runTest {
        val repo = repo()
        val handle = SavedStateHandle()
        val first = PersonaEditViewModel(
            personaId = null,
            deps = PersonaEditScreenDeps(repo),
            savedState = handle,
        )
        first.setName("Draft coach")
        first.setPrompt("A long unsaved prompt")

        val restored = PersonaEditViewModel(
            personaId = null,
            deps = PersonaEditScreenDeps(repo),
            savedState = handle,
        )
        val state = restored.state.value
        assertEquals("Draft coach", state.name)
        assertEquals("A long unsaved prompt", state.prompt)
        assertTrue(state.dirty)
    }

    @Test
    fun `new persona seeds the draft with the default prompt`() = runTest {
        val repo = repo()
        val vm = PersonaEditViewModel(personaId = null, deps = PersonaEditScreenDeps(repo))
        vm.state.test {
            val seeded = awaitItem()
            assertEquals(DEFAULT_SYSTEM_PROMPT, seeded.prompt)
            // Seeding the default must not make a blank new-persona editor dirty.
            assertFalse(seeded.dirty)
        }
    }

    @Test
    fun `blank prompt never reaches the store`() = runTest {
        val repo = repo()
        val vm = PersonaEditViewModel(personaId = null, deps = PersonaEditScreenDeps(repo))
        vm.effects.test {
            vm.setName("Коуч")
            vm.setPrompt("   ")
            vm.save()
            assertEquals(PersonaEditEffect.Saved, awaitItem())
        }
        val saved = repo.personas.value.first { it.name == "Коуч" }
        assertEquals(DEFAULT_SYSTEM_PROMPT, saved.systemPrompt)
    }

    @Test
    fun `failed save emits SaveFailed and re-enables the save bar`() = runTest {
        var failWrites = false
        val repo = repo(faultInjector = { if (failWrites) throw IOException("disk full") })
        failWrites = true
        val vm = PersonaEditViewModel(personaId = null, deps = PersonaEditScreenDeps(repo))
        vm.setName("Коуч")
        vm.state.test {
            vm.save()
            awaitUntil { it.saving }
            awaitUntil { !it.saving }
        }
        // The channel buffered the effect while only the state was being collected.
        vm.effects.test {
            assertEquals(PersonaEditEffect.SaveFailed, awaitItem())
        }
        assertTrue(repo.personas.value.none { it.name == "Коуч" })
    }

    @Test
    fun `default persona is flagged read-only`() = runTest {
        val repo = repo()
        val vm = PersonaEditViewModel(
            personaId = repo.store.getDefault().id,
            deps = PersonaEditScreenDeps(repo)
        )
        vm.state.test {
            val s = awaitUntil { it.initial?.isDefault == true }
            assertTrue(s.readOnly)
        }
    }

    @Test
    fun `custom persona is not flagged read-only`() = runTest {
        val repo = repo()
        val custom = Persona(name = "Кето", systemPrompt = "Мало углеводов.")
        repo.store.upsert(custom)

        val vm = PersonaEditViewModel(personaId = custom.id, deps = PersonaEditScreenDeps(repo))
        vm.state.test {
            val s = awaitUntil { it.initial?.id == custom.id }
            assertFalse(s.readOnly)
        }
    }

    @Test
    fun `emoji setter updates the draft`() = runTest {
        val repo = repo()
        val vm = PersonaEditViewModel(personaId = null, deps = PersonaEditScreenDeps(repo))
        vm.setEmoji("🥑")
        vm.state.test {
            val s = awaitUntil { it.emoji == "🥑" }
            assertEquals("🥑", s.emoji)
            assertTrue(s.dirty)
        }
    }

    @Test
    fun `discard reseeds the draft instead of leaving it dirty`() = runTest {
        val repo = repo()
        val persona = Persona(name = "Сила", systemPrompt = "Ты тренер.")
        repo.store.upsert(persona)
        val vm = PersonaEditViewModel(personaId = persona.id, deps = PersonaEditScreenDeps(repo))
        vm.state.test {
            awaitUntil { it.initial?.id == persona.id }
            vm.setName("Другое имя")
            awaitUntil { it.name == "Другое имя" && it.dirty }
            vm.requestLeave()
            awaitUntil { it.discardOpen }
            vm.effects.test {
                vm.confirmDiscard()
                assertEquals(PersonaEditEffect.Leave, awaitItem())
            }
            // The entry-scoped VM can still be alive during the pop: the draft must
            // already be clean, not just the dialog dismissed.
            awaitUntil { it.name == "Сила" && !it.dirty }
        }
    }

    @Test
    fun `deleting the persona elsewhere marks the editor removed and blocks save`() = runTest {
        val repo = repo()
        val persona = Persona(name = "Сила", systemPrompt = "Ты тренер.")
        repo.store.upsert(persona)
        val vm = PersonaEditViewModel(personaId = persona.id, deps = PersonaEditScreenDeps(repo))
        vm.state.test {
            awaitUntil { it.initial?.id == persona.id }
            repo.store.delete(persona.id)
            awaitUntil { it.removed }
        }
        vm.effects.test {
            vm.setName("Другое имя")
            vm.save()
            // An editor of a deleted persona never falls through to create-new.
            expectNoEvents()
        }
    }
}
