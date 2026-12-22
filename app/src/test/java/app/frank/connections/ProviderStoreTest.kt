package app.frank.connections

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import app.frank.SettingsDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ProviderStoreTest {

    private lateinit var store: ProviderStore

    @Before
    fun setUp() {
        store = ProviderStore(
            ApplicationProvider.getApplicationContext(),
            "providers_test_${System.nanoTime()}",
        )
    }

    @Test
    fun `fresh store emits empty list without OpenAI seed`() = runTest {
        assertTrue(store.providers.first().isEmpty())
        assertFalse(store.loadFailed.value)
    }

    @Test
    fun `a corrupt stored blob is quarantined before it can be overwritten`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val name = "providers_corrupt_${System.nanoTime()}"
        val rawKey = stringPreferencesKey("providers_json")
        val corruptKey = stringPreferencesKey("providers_json.corrupt")
        SettingsDataStore.dataStore(ctx, name).edit { it[rawKey] = "{not json" }

        val store = ProviderStore(ctx, name)
        // The read model starts empty (recoverable by re-adding) but the failure is
        // surfaced instead of being silent.
        assertTrue(store.providers.first().isEmpty())
        assertTrue(store.loadFailed.value)

        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "G")
        store.upsert(conn)

        // The overwrite preserved the raw blob under the quarantine key.
        val stored = SettingsDataStore.dataStore(ctx, name).data.first()
        assertEquals("{not json", stored[corruptKey])
        assertEquals(listOf(conn.id), store.providers.first().map { it.id })
    }

    @Test
    fun `upsert inserts and updates`() = runTest {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Groq")
        store.upsert(conn)
        assertTrue(store.providers.first().any { it.id == conn.id })

        store.upsert(conn.copy(displayName = "Groq2"))
        val list = store.providers.first()
        assertEquals("Groq2", list.first { it.id == conn.id }.displayName)
        assertEquals(1, list.count { it.id == conn.id })
    }

    @Test
    fun `toggle favorite adds then removes`() = runTest {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "M")
        store.upsert(conn)
        store.toggleFavoriteModel(conn.id, "m1")
        assertTrue(store.providers.first().first { it.id == conn.id }.favoriteModels.contains("m1"))
        store.toggleFavoriteModel(conn.id, "m1")
        assertFalse(
            store.providers.first().first { it.id == conn.id }.favoriteModels.contains("m1")
        )
    }

    @Test
    fun `setModel and setHiddenModels`() = runTest {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "X")
        store.upsert(conn)
        store.setModel(conn.id, "grok-2")
        store.setHiddenModels(conn.id, setOf("a", "b"))
        val loaded = store.providers.first().first { it.id == conn.id }
        assertEquals("grok-2", loaded.modelId)
        assertEquals(setOf("a", "b"), loaded.hiddenModels)
    }

    @Test
    fun `hidden models default to empty (all visible)`() = runTest {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "G")
        store.upsert(conn)
        assertTrue(store.providers.first().first { it.id == conn.id }.hiddenModels.isEmpty())
    }

    @Test
    fun `toggleHiddenModel flips membership atomically`() = runTest {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "G")
        store.upsert(conn)
        store.toggleHiddenModel(conn.id, "m1")
        assertEquals(setOf("m1"), store.providers.first().first { it.id == conn.id }.hiddenModels)
        store.toggleHiddenModel(conn.id, "m1")
        assertTrue(store.providers.first().first { it.id == conn.id }.hiddenModels.isEmpty())
    }

    @Test
    fun `updateConnection mutates only the two edited fields`() = runTest {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "Old",
            modelId = "keep",
            hiddenModels = setOf("m1")
        )
        store.upsert(conn)
        store.updateConnection(conn.id, "New", "http://127.0.0.1:11434")
        val loaded = store.providers.first().first { it.id == conn.id }
        assertEquals("New", loaded.displayName)
        assertEquals("http://127.0.0.1:11434", loaded.baseUrlOverride)
        assertEquals("keep", loaded.modelId)
        assertEquals(setOf("m1"), loaded.hiddenModels)
    }

    @Test
    fun `pruneHiddenModels drops stale ids`() = runTest {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "G",
            hiddenModels = setOf("a", "b", "c")
        )
        store.upsert(conn)
        store.pruneHiddenModels(conn.id, setOf("b", "c"))
        assertEquals(
            setOf("b", "c"),
            store.providers.first().first { it.id == conn.id }.hiddenModels
        )
    }

    @Test
    fun `remove deletes row`() = runTest {
        val conn = ProviderConnection(kind = ProviderKind.ANTHROPIC_COMPAT, displayName = "T")
        store.upsert(conn)
        store.remove(conn.id)
        assertFalse(store.providers.first().any { it.id == conn.id })
    }

    @Test
    fun `two stores over the same file share one DataStore`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val name = "providers_shared_${System.nanoTime()}"
        val a = ProviderStore(ctx, name)
        val b = ProviderStore(ctx, name)
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "G")
        a.upsert(conn)
        assertTrue(b.providers.first().any { it.id == conn.id })
    }
}
