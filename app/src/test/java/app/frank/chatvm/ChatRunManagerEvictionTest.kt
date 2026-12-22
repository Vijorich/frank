package app.frank.chatvm

import app.frank.chat.ChatStore
import app.frank.db.TestDb
import app.frank.db.TestStores
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatRunManagerEvictionTest {

    private lateinit var dir: File
    private lateinit var store: ChatStore
    private lateinit var harness: ChatVmDepsHarness

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("chatevict").toFile()
        store = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
        harness = ChatVmDepsHarness(chatVmOkEngine())
    }

    @Test
    fun `session is cached while under the cap`() = runTest {
        val m = harness.manager(store, backgroundScope)
        assertSame(m.session("a"), m.session("a"))
    }

    @Test
    fun `idle sessions beyond the LRU cap are evicted`() = runTest {
        val m = harness.manager(store, backgroundScope)
        val first = m.session("c0")
        repeat(ChatRunManager.MAX_LIVE_SESSIONS) { m.session("over$it") }
        // c0 was the least recently used idle session and had to go.
        val recreated = m.session("c0")
        assertNotNull(recreated)
        assertNotSame(first, recreated)
    }

    @Test
    fun `dropSession releases the session and a new one is created on demand`() = runTest {
        val m = harness.manager(store, backgroundScope)
        val s1 = m.session("gone")
        m.dropSession("gone")
        val s2 = m.session("gone")
        assertNotSame(s1, s2)
    }

    @Test
    fun `dropSession for an unknown chat is a no-op`() = runTest {
        val m = harness.manager(store, backgroundScope)
        m.dropSession("never-existed")
        assertNotNull(m.session("never-existed"))
    }

    @Test
    fun `dropAll releases every session and fresh ones are created on demand`() = runTest {
        val m = harness.manager(store, backgroundScope)
        val s1 = m.session("a")
        val s2 = m.session("b")
        m.dropAll()
        assertNotSame(s1, m.session("a"))
        assertNotSame(s2, m.session("b"))
    }

    @Test
    fun `dropAll on an empty manager is a no-op`() = runTest {
        val m = harness.manager(store, backgroundScope)
        m.dropAll()
        assertNotNull(m.session("fresh"))
    }
}
