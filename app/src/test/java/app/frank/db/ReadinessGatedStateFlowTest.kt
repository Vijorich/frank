package app.frank.db

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The read-model facade that turns a silent pre-ready empty read into a loud failure. */
class ReadinessGatedStateFlowTest {

    @Test
    fun `value throws before ready and delegates afterwards, live updates included`() {
        val source = MutableStateFlow(listOf("oats"))
        var ready = false
        val gated: StateFlow<List<String>> =
            ReadinessGatedStateFlow(source, "TestStore.meals") { ready }

        val failure = runCatching { gated.value }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(failure?.message.orEmpty().contains("TestStore.meals not loaded yet"))
        assertTrue(failure?.message.orEmpty().contains("awaitReady"))

        ready = true
        assertEquals(listOf("oats"), gated.value)
        source.value = listOf("oats", "milk")
        assertEquals(listOf("oats", "milk"), gated.value)
        assertEquals(listOf(listOf("oats", "milk")), gated.replayCache)
    }

    @Test
    fun `collect streams the current value and later updates even before ready`() = runTest {
        val source = MutableStateFlow(listOf("oats"))
        var ready = false
        val gated: StateFlow<List<String>> =
            ReadinessGatedStateFlow(source, "TestStore.meals") { ready }
        val seen = mutableListOf<List<String>>()
        val job = backgroundScope.launch { gated.collect { seen += it } }

        runCurrent()
        source.value = listOf("oats", "milk")
        runCurrent()
        ready = true
        source.value = listOf("eggs")
        runCurrent()

        job.cancel()
        assertEquals(listOf(listOf("oats"), listOf("oats", "milk"), listOf("eggs")), seen)
    }
}
