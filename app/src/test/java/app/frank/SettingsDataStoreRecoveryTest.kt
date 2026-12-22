package app.frank

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsDataStoreRecoveryTest {

    private class FlakyStore(failures: Int) : DataStore<Preferences> {
        private val remainingFailures = AtomicInteger(failures)
        var current: Preferences = emptyPreferences()

        override val data: Flow<Preferences> = flowOf(current)

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences {
            if (remainingFailures.getAndDecrement() > 0) throw IOException("disk full")
            current = transform(current)
            return current
        }
    }

    @Test
    fun `a later success does not hide an earlier failed edit and retry replays it`() = runTest {
        val a = intPreferencesKey("a")
        val b = intPreferencesKey("b")
        val store = FlakyStore(failures = 1)
        val handle = SettingsDataStore.Handle(store, "recovery-test")
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())

        handle.editAsync(scope) { it[a] = 1 }
        advanceUntilIdle()
        assertTrue(handle.lastWriteFailed.value)

        handle.editAsync(scope) { it[b] = 2 }
        advanceUntilIdle()
        assertTrue("a successful unrelated edit must not hide A", handle.lastWriteFailed.value)

        handle.retryPersist(scope)
        advanceUntilIdle()

        assertFalse(handle.lastWriteFailed.value)
        assertEquals(1, store.current[a])
        assertEquals(2, store.current[b])
    }

    @Test
    fun `retry replays a failed edit before a newer edit to the same key`() = runTest {
        val key = intPreferencesKey("same")
        val store = FlakyStore(failures = 1)
        val handle = SettingsDataStore.Handle(store, "recovery-order-test")
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())

        handle.editAsync(scope) { it[key] = 1 }
        advanceUntilIdle()
        handle.editAsync(scope) { it[key] = 2 }
        advanceUntilIdle()
        assertTrue(handle.lastWriteFailed.value)

        handle.retryPersist(scope)
        advanceUntilIdle()

        assertEquals(2, store.current[key])
        assertFalse(handle.lastWriteFailed.value)
    }
}
