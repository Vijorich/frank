package app.frank.chatvm

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.frank.App
import app.frank.awaitUntil
import app.frank.di.AppGraph
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatRuntimeWiringTest {

    private val original = App.graph
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private lateinit var container: AppGraph

    @org.junit.Before
    fun setUp() {
        container = createGraphFactory<AppGraph.Factory>().create(
            app,
            CoroutineScope(Dispatchers.Unconfined),
            "providers_deps_${System.nanoTime()}",
        )
        App.graph = container
        container.appStartup.start()
        runBlocking { container.appStartup.awaitDataReady() }
    }

    @After
    fun restore() {
        App.graph = original
    }

    @Test
    fun `container builds the chat runtime graph`() {
        val runtime = container.chatRunManager.runtime.value
        assertNotNull(runtime.registry)
        assertNotNull(runtime.personaRepo)
        assertNotNull(runtime.localWeeklySummary)
        assertNotNull(runtime.nutritionTools)
        assertNotNull(runtime.householdTools)
        assertSame(container.registry, runtime.registry)
        // The deps bags carry the graph accessor: the run manager's runtime and the
        // one the chat surfaces wire must be the same object, not a second runtime.
        assertSame(runtime, container.chatRuntime)
    }

    @Test
    fun `seamless VM send on an empty container reaches the documented fallback`() = runTest {
        val chatStore = container.chatStore
        val chatId = chatStore.create().id
        val v = ChatViewModel(chatId, chatStore, container.chatRunManager, container.chatRuntime)
        v.send("hello")
        // Idle the paused main looper until the send settles; the shared poller fails
        // with a named timeout instead of hot-spinning past it.
        awaitUntil("send settles", timeoutMs = 3_000, intervalMs = 5) {
            ShadowLooper.idleMainLooper()
            v.sendJob?.isCompleted == true
        }
        ShadowLooper.idleMainLooper()

        assertEquals("Connect AI first", v.error.value)
    }
}
