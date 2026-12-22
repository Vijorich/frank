package app.frank.personas

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Turbine coverage for [PersonasViewModel] (screen tests only before). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class PersonasViewModelTest {

    private val main = UnconfinedTestDispatcher()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }


    @Test
    fun `select then delete falls back to the default persona`() = runTest {
        val repo = PersonaRepository(TestStores.personas(TestDb.inMemory()))
        val created = Persona(name = "Коуч", systemPrompt = "Ты коуч.")
        repo.store.upsert(created)
        val vm = PersonasViewModel(PersonasScreenDeps(repo))
        vm.state.test {
            awaitUntil { it.personas.size == 2 }
            vm.select(created.id)
            awaitUntil { it.selectedId == created.id }
            vm.requestDelete(created)
            awaitUntil { it.pendingDelete?.id == created.id }
            vm.confirmDelete()
            val after = awaitUntil {
                it.personas.size == 1 && it.pendingDelete == null && it.selectedId == repo.store.getDefault().id
            }
            assertNull(after.pendingDelete)
            assertEquals(repo.store.getDefault().id, after.selectedId)
        }
    }
}
