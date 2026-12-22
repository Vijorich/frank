package app.frank.chat

import androidx.test.core.app.ApplicationProvider
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.db.closeAndReopen
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ChatStorePersistenceTest {

    private lateinit var dir: File
    private lateinit var photosRoot: File
    private lateinit var dbFile: File
    private lateinit var db: app.frank.db.AppDatabase
    private lateinit var store: ChatStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        dir = File(context.cacheDir, "layout-" + System.nanoTime()).apply { mkdirs() }
        photosRoot = File(dir, "chats")
        dbFile = File(dir, "frank.db")
        db = TestDb.file(dir)
        store = TestStores.chat(db, photosRoot)
    }

    private fun reopenStore(): ChatStore {
        db = db.closeAndReopen(dbFile)
        return TestStores.chat(db, photosRoot)
    }

    private fun photoBytes(seed: Byte): ByteArray = ByteArray(64) { i -> (seed + i).toByte() }

    @Test
    fun `photos live as files under the photo root layout`() {
        val s = store.create()
        val msg = StoredMessage(role = "user", text = "look")
        val path = store.writePhoto(s.id, msg.id, 0, photoBytes(1))
        store.appendMessage(s.id, msg.copy(images = listOf(path)))

        assertTrue(File(photosRoot, "${s.id}/photos/${msg.id}-0.jpg").isFile)
        assertArrayEquals(photoBytes(1), store.photoFile(path)!!.readBytes())
        assertEquals("data:image/jpeg;base64,", store.photoDataUrl(path)!!.take(23))

        val reloaded = reopenStore()
        val loaded = reloaded.get(s.id)!!.messages.single()
        assertEquals(listOf(path), loaded.images)
    }

    @Test
    fun `append isolation - update and delete of one message never touch other photos`() {
        val s = store.create()
        val msgs = (1..5).map { StoredMessage(role = "user", text = "m$it") }
        msgs.forEach { m ->
            val path = store.writePhoto(s.id, m.id, 0, photoBytes(m.text.last().code.toByte()))
            store.appendMessage(s.id, m.copy(images = listOf(path)))
        }
        val bytesBefore = store.get(s.id)!!.messages.associate {
            it.id to store.photoFile(it.images.single())!!.readBytes()
        }

        store.updateMessage(s.id, msgs[1].id) { it.copy(text = "edited") }
        bytesBefore.forEach { (id, bytes) ->
            val m = store.get(s.id)!!.messages.first { it.id == id }
            assertArrayEquals(
                "photo of $id changed by an unrelated update",
                bytes,
                store.photoFile(m.images.single())!!.readBytes()
            )
        }

        store.removeMessage(s.id, msgs[2].id)
        val after = store.get(s.id)!!.messages
        assertEquals(4, after.size)
        assertFalse(File(photosRoot, "${s.id}/photos/${msgs[2].id}-0.jpg").exists())
        after.forEach { m ->
            assertArrayEquals(bytesBefore[m.id], store.photoFile(m.images.single())!!.readBytes())
        }
    }

    @Test
    fun `updateMessage rewrites only the one message`() {
        val s = store.create()
        val a = StoredMessage(role = "user", text = "one")
        val b = StoredMessage(role = "assistant", text = "two")
        store.appendMessage(s.id, a)
        store.appendMessage(s.id, b)

        store.updateMessage(s.id, b.id) { it.copy(text = "two point five") }

        val msgs = store.get(s.id)!!.messages
        assertEquals("one", msgs.first { it.id == a.id }.text)
        assertEquals("two point five", msgs.first { it.id == b.id }.text)
    }

    @Test
    fun `photo payload never lands in message text columns`() {
        val s = store.create()
        val marker = "R39-PHOTO-MARKER-π∆€"
        val msg = StoredMessage(role = "user", text = "look")
        val path = store.writePhoto(s.id, msg.id, 0, marker.encodeToByteArray())
        store.appendMessage(s.id, msg.copy(images = listOf(path)))
        store.updateMessage(s.id, msg.id) { it.copy(text = "look again") }

        val stored = store.get(s.id)!!.messages.single()
        val b64Marker = java.util.Base64.getEncoder().encodeToString(marker.encodeToByteArray())
        listOf(
            stored.text,
            stored.reasoning,
            stored.structuredContent,
            stored.widgetUri.orEmpty()
        ).forEach {
            assertFalse("raw marker in db", it.contains(marker))
            assertFalse("base64 marker in db", it.contains(b64Marker))
        }
        assertFalse(stored.images.any { it.contains(marker) })
        assertArrayEquals(marker.encodeToByteArray(), store.photoFile(path)!!.readBytes())
    }

    @Test
    fun `persistPhotos decodes dataUrls and passes undecodable through`() {
        val s = store.create()
        val payload = "hello bytes".encodeToByteArray()
        val dataUrl =
            "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(payload)
        val paths = store.persistPhotos(s.id, "m1", listOf(dataUrl, "not-a-data-url"))
        assertArrayEquals(payload, store.photoFile(paths[0])!!.readBytes())
        assertEquals("not-a-data-url", paths[1])
    }

    @Test
    fun `photoFile rejects path traversal`() {
        val s = store.create()
        assertNull(store.photoFile("../outside.jpg"))
        assertNull(store.photoFile("${s.id}/../../etc/passwd"))
    }

    @Test
    fun `truncateAfter removes tail photos`() {
        val s = store.create()
        val a = StoredMessage(role = "user", text = "one")
        val b = StoredMessage(role = "assistant", text = "two")
        val pathA = store.writePhoto(s.id, a.id, 0, photoBytes(10))
        val pathB = store.writePhoto(s.id, b.id, 0, photoBytes(20))
        store.appendMessage(s.id, a.copy(images = listOf(pathA)))
        store.appendMessage(s.id, b.copy(images = listOf(pathB)))

        store.truncateAfter(s.id, a.id)

        assertArrayEquals(photoBytes(10), store.photoFile(pathA)!!.readBytes())
        assertFalse(File(photosRoot, pathB).exists())
    }

    @Test
    fun `seq survives process restart without reuse or reorder`() {
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "one"))
        val reloaded = reopenStore()
        reloaded.appendMessage(s.id, StoredMessage(role = "assistant", text = "two"))
        reloaded.appendMessage(s.id, StoredMessage(role = "user", text = "three"))
        assertEquals(
            listOf("one", "two", "three"),
            reopenStore().get(s.id)!!.messages.map { it.text },
        )
    }

    @Test
    fun `append on unknown chat is a no-op`() {
        val writes = store.opWriteCount
        store.appendMessage("ghost", StoredMessage(role = "user", text = "x"))
        assertEquals(writes, store.opWriteCount)
    }

    @Test
    fun `preview of tool-tail chat reads last user message`() {
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "log lunch"))
        store.appendMessage(s.id, StoredMessage(role = "tool", text = "{}", toolCallId = "c1"))
        assertEquals("log lunch", store.sessions.value.first { it.id == s.id }.preview)
    }
}
