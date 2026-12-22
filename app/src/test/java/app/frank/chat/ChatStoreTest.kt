package app.frank.chat

import androidx.test.core.app.ApplicationProvider
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ChatStoreTest {

    private var counter = 0

    private fun freshStore(): Pair<ChatStore, File> {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = File(ctx.filesDir, "chattest_${counter++}_${System.nanoTime()}")
        dir.deleteRecursively()
        return TestStores.chat(
            TestDb.forDir(dir),
            File(dir, "chats"),
            strings = { resId, args -> ctx.getString(resId, *args) }) to dir
    }

    @Test
    fun `create appears in sessions flow`() {
        val (store) = freshStore()
        val s = store.create()
        assertEquals(ChatSession.DEFAULT_TITLE, s.title)
        assertTrue(store.sessions.value.any { it.id == s.id })
    }

    @Test
    fun `append user text auto-titles with first 40 chars`() {
        val (store) = freshStore()
        val s = store.create()
        val longText = "x".repeat(60)
        store.appendMessage(s.id, StoredMessage(role = "user", text = longText))
        val updated = store.sessions.value.first { it.id == s.id }
        assertEquals(longText.take(40), updated.title)
        assertEquals(1, store.get(s.id)!!.messages.size)
    }

    @Test
    fun `photo-only user message titles as photo`() {
        val (store) = freshStore()
        val s = store.create()
        store.appendMessage(
            s.id,
            StoredMessage(role = "user", images = listOf("data:image/jpeg;base64,xx"))
        )
        assertEquals("(photo)", store.sessions.value.first { it.id == s.id }.title)
    }

    @Test
    fun `non-user message does not auto-title`() {
        val (store) = freshStore()
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "assistant", text = "hi there"))
        assertEquals(ChatSession.DEFAULT_TITLE, store.sessions.value.first { it.id == s.id }.title)
    }

    @Test
    fun `rename updates title and persists`() {
        val (store, dir) = freshStore()
        val s = store.create()
        store.rename(s.id, "Dinner plan")
        assertEquals("Dinner plan", store.sessions.value.first { it.id == s.id }.title)
        val reloaded = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
        assertEquals("Dinner plan", reloaded.sessions.value.first { it.id == s.id }.title)
    }

    private fun sessionRow(dir: File, id: String): ChatSession? =
        kotlinx.coroutines.runBlocking { TestDb.forDir(dir).chatDao().sessionRow(id) }

    @Test
    fun `delete hides the chat now and sweeps rows and photos on next launch`() {
        val (store, dir) = freshStore()
        val s = store.create()
        store.writePhoto(s.id, "m1", 0, ByteArray(8))
        store.delete(s.id)
        assertFalse(store.sessions.value.any { it.id == s.id })
        assertNull(store.get(s.id))
        // Soft delete: rows and photos survive so undoDelete can restore them...
        assertTrue(File(File(dir, "chats"), s.id).exists())
        assertNotNull(sessionRow(dir, s.id))

        val reloaded = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
        assertNull(reloaded.get(s.id))
        assertFalse(File(File(dir, "chats"), s.id).exists())
        assertNull(sessionRow(dir, s.id))
    }

    @Test
    fun `undoDelete restores a deleted chat with its messages`() {
        val (store) = freshStore()
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "keep me"))
        store.delete(s.id)
        assertFalse(store.sessions.value.any { it.id == s.id })
        store.undoDelete(s.id)
        assertTrue(store.sessions.value.any { it.id == s.id })
        assertEquals("keep me", store.get(s.id)!!.messages.single().text)
    }

    @Test
    fun `writes for a soft-deleted chat never resurrect it`() {
        val (store, dir) = freshStore()
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "keep me"))
        val msg = store.get(s.id)!!.messages.single()
        store.delete(s.id)

        store.appendMessage(s.id, StoredMessage(role = "user", text = "late write"))
        store.removeMessage(s.id, msg.id)
        store.updateMessage(s.id, msg.id) { it.copy(text = "mutated") }

        assertFalse(store.sessions.value.any { it.id == s.id })
        assertNull(store.get(s.id))
        assertTrue("row must stay soft-deleted", sessionRow(dir, s.id)!!.deletedAt != null)
        // Rows stay frozen between delete and undo.
        store.undoDelete(s.id)
        assertEquals("keep me", store.get(s.id)!!.messages.single().text)
    }

    @Test
    fun `sweep failure degrades to the next launch instead of failing the load`() {
        val (store, dir) = freshStore()
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "doomed"))
        store.delete(s.id)

        val broken = object : ChatStore(TestDb.forDir(dir), File(dir, "chats")) {
            override fun sweepDeleted() = error("sweep boom")
        }
        kotlinx.coroutines.runBlocking { broken.awaitReady() }
        assertTrue(broken.sessions.value.isEmpty())
        // The failed sweep left the soft-deleted rows for the next launch.
        assertNotNull(sessionRow(dir, s.id))
    }

    @Test
    fun `deleteIfEmpty removes an empty chat`() {
        val (store) = freshStore()
        val s = store.create()
        assertTrue(store.deleteIfEmpty(s.id))
        assertFalse(store.sessions.value.any { it.id == s.id })
        assertNull(store.get(s.id))
    }

    @Test
    fun `deleteIfEmpty keeps a chat that has messages`() {
        val (store) = freshStore()
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "hi"))
        assertFalse(store.deleteIfEmpty(s.id))
        assertNotNull(store.get(s.id))
    }

    @Test
    fun `deleteIfEmpty no-ops for an unknown id`() {
        val (store) = freshStore()
        assertFalse(store.deleteIfEmpty("nope"))
    }

    @Test
    fun `deleteEmptySessions removes only empty chats`() {
        val (store) = freshStore()
        val empty = store.create()
        val full = store.create()
        store.appendMessage(full.id, StoredMessage(role = "user", text = "content"))
        val deleted = store.deleteEmptySessions()
        assertEquals(listOf(empty.id), deleted)
        assertFalse(store.sessions.value.any { it.id == empty.id })
        assertTrue(store.sessions.value.any { it.id == full.id })
    }

    @Test
    fun `updateMessage transform applies and persists`() {
        val (store, dir) = freshStore()
        val s = store.create()
        val msg = StoredMessage(role = "assistant", text = "hello")
        store.appendMessage(s.id, msg)
        store.updateMessage(s.id, msg.id) { it.copy(text = it.text + " world") }
        assertEquals("hello world", store.get(s.id)!!.messages.first().text)
        assertEquals(
            "hello world",
            TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
                .get(s.id)!!.messages.first().text
        )
    }

    @Test
    fun `sessions are ordered by updatedAt descending and activity bumps the stamp`() {
        val (store) = freshStore()
        val a = store.create()
        val b = store.create()
        // The list is always ordered by the stamp it orders on — asserted as an
        // invariant, never through a wall-clock sleep between creates (two stamps can
        // land in the same millisecond, and sleeping only made the test depend on
        // clock granularity).
        val times = store.sessions.value.map { it.updatedAt }
        assertEquals(times.sortedDescending(), times)

        val before = store.sessions.value.first { it.id == a.id }
        store.appendMessage(a.id, StoredMessage(role = "user", text = "bump"))
        val after = store.sessions.value.first { it.id == a.id }
        assertTrue(after.updatedAt >= before.updatedAt)
        assertTrue(after.preview.isNotBlank())
        assertEquals(b.id, store.sessions.value.first { it.id == b.id }.id)
        val bumped = store.sessions.value.map { it.updatedAt }
        assertEquals(bumped.sortedDescending(), bumped)
    }

    @Test
    fun `get returns null for unknown id`() {
        val (store) = freshStore()
        assertNull(store.get("nope"))
    }

    @Test
    fun `message round-trips toolCalls and widgetUri`() {
        val (store, dir) = freshStore()
        val s = store.create()
        val tc =
            ToolCall(id = "call_1", function = FunctionCall(name = "log_meal", arguments = "{}"))
        val msg = StoredMessage(role = "assistant", toolCalls = listOf(tc), widgetUri = "ui://x")
        store.appendMessage(s.id, msg)
        val loaded =
            TestStores.chat(TestDb.forDir(dir), File(dir, "chats")).get(s.id)!!.messages.first()
        assertEquals("log_meal", loaded.toolCalls.first().function.name)
        assertEquals("ui://x", loaded.widgetUri)
    }

    @Test
    fun `reasoning round-trips through persist and load`() {
        val (store, dir) = freshStore()
        val s = store.create()
        store.appendMessage(
            s.id,
            StoredMessage(role = "assistant", text = "hi", reasoning = "CoT here")
        )
        val loaded =
            TestStores.chat(TestDb.forDir(dir), File(dir, "chats")).get(s.id)!!.messages.first()
        assertEquals("CoT here", loaded.reasoning)
    }

    @Test
    fun `clearAll wipes everything`() {
        val (store, dir) = freshStore()
        store.create()
        store.create()
        store.clearAll()
        assertTrue(store.sessions.value.isEmpty())
        assertTrue(File(dir, "chats").listFiles()!!.isEmpty())
    }

    @Test
    fun `setPersona persists and reloads`() {
        val (store, dir) = freshStore()
        val s = store.create()
        store.setPersona(s.id, "p9")
        assertEquals("p9", store.get(s.id)!!.session.personaId)
        assertEquals(
            "p9",
            TestStores.chat(TestDb.forDir(dir), File(dir, "chats")).get(s.id)!!.session.personaId
        )
    }

    @Test
    fun `create persists personaId`() {
        val (store, dir) = freshStore()
        val s = store.create(personaId = "p1")
        assertNotNull(
            TestStores.chat(
                TestDb.forDir(dir),
                File(dir, "chats")
            ).sessions.value.first { it.id == s.id }.personaId
        )
    }

    @Test
    fun `message and session writes never reload the index`() {
        val (store) = freshStore()
        val s = store.create()
        val reloadsAfterInit = store.opIndexReloadCount

        store.appendMessage(s.id, StoredMessage(role = "user", text = "hello there"))
        val msg = store.get(s.id)!!.messages.first()
        store.updateMessage(s.id, msg.id) { it.copy(text = "hey") }
        store.rename(s.id, "Renamed")
        store.setPersona(s.id, "p7")
        store.appendMessage(s.id, StoredMessage(role = "assistant", text = "yo"))
        store.removeMessage(s.id, msg.id)

        assertEquals(reloadsAfterInit, store.opIndexReloadCount)
        val entry = store.sessions.value.single { it.id == s.id }
        assertEquals("Renamed", entry.title)
        assertEquals("p7", entry.personaId)
        assertEquals(s.id, store.sessions.value.first().id)
    }

    @Test
    fun `delete and clearAll patch the index without reload`() {
        val (store) = freshStore()
        val a = store.create()
        val b = store.create()
        val reloadsAfterInit = store.opIndexReloadCount
        store.delete(a.id)
        assertEquals(reloadsAfterInit, store.opIndexReloadCount)
        assertFalse(store.sessions.value.any { it.id == a.id })
        store.clearAll()
        assertEquals(reloadsAfterInit, store.opIndexReloadCount)
        assertTrue(store.sessions.value.isEmpty())
        assertFalse(store.sessions.value.any { it.id == b.id })
    }

    @Test
    fun `preview follows the latest visible message across mutations`() {
        // Empty chat.
        freshStore().let { (store) ->
            val s = store.create()
            assertEquals("", store.sessions.value.first { it.id == s.id }.preview)
            assertEquals("", store.get(s.id)!!.session.preview)
        }

        // Plain user text.
        freshStore().let { (store) ->
            val s = store.create()
            store.appendMessage(s.id, StoredMessage(role = "user", text = "hello there"))
            assertEquals("hello there", store.get(s.id)!!.session.preview)
            assertEquals("hello there", store.sessions.value.first { it.id == s.id }.preview)
        }

        // Latest assistant answer wins.
        freshStore().let { (store) ->
            val s = store.create()
            store.appendMessage(
                s.id, StoredMessage(role = "user", text = "how many calories in rice")
            )
            store.appendMessage(
                s.id, StoredMessage(role = "assistant", text = "About 200 per cup")
            )
            assertEquals("About 200 per cup", store.sessions.value.first { it.id == s.id }.preview)
        }

        // Tool rows are skipped; the last user text wins.
        freshStore().let { (store) ->
            val s = store.create()
            store.appendMessage(s.id, StoredMessage(role = "user", text = "log my lunch"))
            store.appendMessage(
                s.id,
                StoredMessage(
                    role = "tool", text = "{}", toolCallId = "call_1", toolName = "log_meal"
                ),
            )
            assertEquals("log my lunch", store.sessions.value.first { it.id == s.id }.preview)
        }

        // Photo-only messages show the marker.
        freshStore().let { (store) ->
            val s = store.create()
            store.appendMessage(
                s.id,
                StoredMessage(role = "user", images = listOf("data:image/jpeg;base64,xx")),
            )
            assertEquals("photo", store.sessions.value.first { it.id == s.id }.preview)
        }

        // Cap.
        freshStore().let { (store) ->
            val s = store.create()
            store.appendMessage(
                s.id, StoredMessage(role = "user", text = "lorem ipsum dolor sit amet ".repeat(6))
            )
            assertEquals(80, store.sessions.value.first { it.id == s.id }.preview.length)
        }

        // Edits refresh it.
        freshStore().let { (store) ->
            val s = store.create()
            store.appendMessage(s.id, StoredMessage(role = "assistant", text = "draft"))
            val msg = store.get(s.id)!!.messages.first()
            store.updateMessage(s.id, msg.id) { it.copy(text = "final answer") }
            assertEquals("final answer", store.get(s.id)!!.session.preview)
        }

        // Removal falls back to the previous visible message.
        freshStore().let { (store) ->
            val s = store.create()
            store.appendMessage(s.id, StoredMessage(role = "user", text = "first"))
            store.appendMessage(s.id, StoredMessage(role = "assistant", text = "second"))
            val second = store.get(s.id)!!.messages.last()
            store.removeMessage(s.id, second.id)
            assertEquals("first", store.get(s.id)!!.session.preview)
        }
    }

    @Test
    fun `evictOldPhotos drops image refs and records evicted count`() {
        val (store) = freshStore()
        val s = store.create()
        val dataUrl = "data:image/jpeg;base64," + java.util.Base64.getEncoder()
            .encodeToString(ByteArray(64) { 1 })
        val rels = store.persistPhotos(s.id, "msg1", listOf(dataUrl))
        assertEquals(1, rels.size)
        store.appendMessage(s.id, StoredMessage(role = "user", id = "msg1", images = rels))

        val deleted = store.evictOldPhotos(0)

        assertEquals(1, deleted)
        val msg = store.get(s.id)!!.messages.first { it.id == "msg1" }
        assertTrue(msg.images.isEmpty())
        assertEquals(1, msg.evictedPhotos)
        assertNull(store.photoDataUrl(rels[0]))
    }

    @Test
    fun `evictOldPhotos keeps survivor photos when under budget`() {
        val (store) = freshStore()
        val s = store.create()
        val dataUrlA = "data:image/jpeg;base64," + java.util.Base64.getEncoder()
            .encodeToString(ByteArray(16) { 1 })
        val dataUrlB = "data:image/jpeg;base64," + java.util.Base64.getEncoder()
            .encodeToString(ByteArray(256) { 1 })
        val rels = store.persistPhotos(s.id, "msg2", listOf(dataUrlA, dataUrlB))
        assertEquals(2, rels.size)
        store.appendMessage(s.id, StoredMessage(role = "user", id = "msg2", images = rels))
        store.photoFile(rels[0])!!.setLastModified(1000)
        store.photoFile(rels[1])!!.setLastModified(2000)

        val deleted = store.evictOldPhotos(store.photoFile(rels[1])!!.length() + 1)

        assertEquals(1, deleted)
        val msg = store.get(s.id)!!.messages.first { it.id == "msg2" }
        assertEquals(listOf(rels[1]), msg.images)
        assertEquals(1, msg.evictedPhotos)
        assertNull(store.photoDataUrl(rels[0]))
        assertNotNull(store.photoDataUrl(rels[1]))
    }

    @Test
    fun `evictOldPhotos rewrites a multi-photo message once and counts all evicted`() {
        val (store) = freshStore()
        val s = store.create()
        val dataUrlA = "data:image/jpeg;base64," + java.util.Base64.getEncoder()
            .encodeToString(ByteArray(16) { 1 })
        val dataUrlB = "data:image/jpeg;base64," + java.util.Base64.getEncoder()
            .encodeToString(ByteArray(16) { 2 })
        val rels = store.persistPhotos(s.id, "msg4", listOf(dataUrlA, dataUrlB))
        assertEquals(2, rels.size)
        store.appendMessage(s.id, StoredMessage(role = "user", id = "msg4", images = rels))

        val deleted = store.evictOldPhotos(0)

        assertEquals(2, deleted)
        val msg = store.get(s.id)!!.messages.first { it.id == "msg4" }
        assertTrue(msg.images.isEmpty())
        assertEquals(2, msg.evictedPhotos)
        assertNull(store.photoDataUrl(rels[0]))
        assertNull(store.photoDataUrl(rels[1]))
    }

    @Test
    fun `photo-only message preview shows evicted marker after full eviction`() {
        val (store) = freshStore()
        val s = store.create()
        val dataUrl = "data:image/jpeg;base64," + java.util.Base64.getEncoder()
            .encodeToString(ByteArray(64) { 1 })
        val rels = store.persistPhotos(s.id, "msg3", listOf(dataUrl))
        store.appendMessage(s.id, StoredMessage(role = "user", id = "msg3", images = rels))
        assertEquals("photo", store.sessions.value.first { it.id == s.id }.preview)

        store.evictOldPhotos(0)

        assertEquals("Photo removed", store.sessions.value.first { it.id == s.id }.preview)
        assertEquals("Photo removed", store.get(s.id)!!.session.preview)
    }

    @Test
    fun `writePhoto detects png from magic bytes and serves matching mime`() {
        val (store) = freshStore()
        val s = store.create()
        val png =
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(16)
        val rel = store.writePhoto(s.id, "m1", 0, png)
        assertTrue(rel.endsWith(".png"))
        assertTrue(store.photoDataUrl(rel)!!.startsWith("data:image/png;base64,"))
    }

    @Test
    fun `writePhoto detects webp and gif`() {
        val (store) = freshStore()
        val s = store.create()
        val webp =
            "RIFF".encodeToByteArray() + ByteArray(4) + "WEBP".encodeToByteArray() + ByteArray(8)
        assertTrue(store.writePhoto(s.id, "m1", 0, webp).endsWith(".webp"))
        val gif = "GIF89a".encodeToByteArray() + ByteArray(8)
        val gifRel = store.writePhoto(s.id, "m1", 1, gif)
        assertTrue(gifRel.endsWith(".gif"))
        assertTrue(store.photoDataUrl(gifRel)!!.startsWith("data:image/gif;base64,"))
    }

    @Test
    fun `exportPhotoFiles lists every stored photo exactly once`() {
        val (store) = freshStore()
        val a = store.create()
        val b = store.create()
        store.writePhoto(a.id, "m1", 0, ByteArray(8))
        store.writePhoto(b.id, "m2", 0, ByteArray(8))
        val exported = store.exportPhotoFiles()
        assertEquals(2, exported.size)
        assertTrue(exported.any { it.first.startsWith("${a.id}/photos/") })
        assertTrue(exported.any { it.first.startsWith("${b.id}/photos/") })
        exported.forEach { assertEquals(8L, it.second.length()) }
    }

    @Test
    fun `initial load failure fails awaitReady instead of silently emptying chats`() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = File(ctx.filesDir, "chatbroken_${counter++}_${System.nanoTime()}")
        dir.mkdirs()
        val db = TestDb.file(dir)
        db.close()
        val broken = ChatStore(db, File(dir, "chats"))
        val result = runCatching { kotlinx.coroutines.runBlocking { broken.awaitReady() } }
        assertTrue("expected awaitReady to fail", result.isFailure)
    }

    @Test
    fun `preview persists across process restart`() {
        val (store, dir) = freshStore()
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "sticky preview"))
        val reloaded = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
        assertEquals("sticky preview", reloaded.sessions.value.first { it.id == s.id }.preview)
    }
}
