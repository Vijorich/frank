package app.frank

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.frank.di.AppGraph
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppGraphTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun newGraph(): AppGraph {
        val g = createGraphFactory<AppGraph.Factory>()
            .create(app(), App.appScope, "providers_ct_${System.nanoTime()}")
        g.appStartup.start()
        runBlocking { g.appStartup.awaitDataReady() }
        return g
    }

    @Test
    fun `graph built on test context exposes all singletons`() {
        val g = newGraph()

        assertNotNull(g.registry)
        assertNotNull(g.chatStore)
        assertNotNull(g.personaStore)
        assertNotNull(g.personaRepo)
        assertNotNull(g.uiPrefs)
        assertNotNull(g.personalizationResetter)
        assertNotNull(g.autoConnector)

        assertSame(g.registry, g.registry)
    }

    @Test
    fun `second graph builds next to the first`() {
        val a = newGraph()
        val b = newGraph()

        assertNotSame(a.registry, b.registry)
        assertNotSame(a.chatStore, b.chatStore)
        assertSame(
            a.uiPrefs,
            b.uiPrefs
        ) // deliberate: UiPrefs.get caches one instance per Application
    }
}
