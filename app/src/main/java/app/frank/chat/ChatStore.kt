package app.frank.chat

import androidx.room3.withWriteTransaction
import app.frank.R
import app.frank.StringsResolver
import app.frank.atomicMove
import app.frank.containedFile
import app.frank.db.AppDatabase
import app.frank.db.DomainStore
import app.frank.db.ChatMessageRow
import app.frank.db.ReadinessGatedStateFlow
import app.frank.uniqueTmpSuffix
import app.frank.writeSynced
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** UI-side ceiling for a title typed into a chat rename field. */
const val MAX_CHAT_TITLE_CHARS = 200

open class ChatStore(
    private val db: AppDatabase,
    /** The live chat-photo corpus root. Exposed because a full-backup restore stages a
     *  sibling directory and swaps it over this one; deriving it from a probe path kept
     *  the root a guess. */
    internal val photosRoot: File,
    internal val sessionSyncIntervalMs: Long = 0L,
    private val strings: StringsResolver = StringsResolver.placeholder,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : DomainStore {
    private val dao get() = db.chatDao()

    private val writeLock = Any()

    /** Reference count, like WriteScheduler's: a restore and an export may nest.
     *  While suspended, mutating calls fail fast instead of landing inside (or right
     *  after) the wholesale DB transaction a restore/export is staging — the
     *  read-model they would mutate against is about to be replaced. Eager
     *  persistence has nothing to defer, so rejection is the only safe choice.
     *  [adopt] bypasses the gate: it is the restore's own write. */
    private var suspendDepth = 0

    override fun suspendWrites() {
        synchronized(writeLock) { suspendDepth++ }
    }

    override fun resumeWrites() {
        synchronized(writeLock) {
            check(suspendDepth > 0) { "resumeWrites without a matching suspendWrites" }
            suspendDepth--
        }
    }

    private fun requireWritesAllowed() =
        check(suspendDepth == 0) { "ChatStore writes are suspended (a backup restore/export is in progress)" }

    private val lastSessionSyncMs = ConcurrentHashMap<String, Long>()

    private val _ready = CompletableDeferred<Unit>()

    /** Suspends until the initial session load has populated the read-model. */
    override suspend fun awaitReady() = _ready.await()

    private val _sessions = MutableStateFlow(emptyList<ChatSession>())
    val sessions: StateFlow<List<ChatSession>> =
        ReadinessGatedStateFlow(_sessions, "ChatStore.sessions") { _ready.isCompleted }

    init {
        photosRoot.mkdirs()
        scope.launch {
            try {
                // Best-effort GC: a sweep failure must not fail startup — the
                // soft-deleted rows simply wait for the next launch.
                runCatching { sweepDeleted() }
                    .onFailure {
                        Timber.w(
                            it,
                            "sweepDeleted failed; soft-deleted chats stay until the next launch"
                        )
                    }
                _sessions.value = loadSessions()
                _ready.complete(Unit)
            } catch (e: Exception) {
                _ready.completeExceptionally(e)
            }
        }
    }

    private fun requireLoaded() =
        check(_ready.isCompleted) { "ChatStore mutated before the initial load completed" }

    private fun photosDir(id: String) = File(photosRoot, "$id/photos")

    fun create(personaId: String? = null): ChatSession = synchronized(writeLock) {
        requireWritesAllowed()
        val session = ChatSession(personaId = personaId)
        photosDir(session.id).mkdirs()
        opWriteCount++
        runBlocking { dao.upsertSessions(listOf(session)) }
        touchSessionFlow(session)
        session
    }

    fun rename(id: String, title: String) {
        synchronized(writeLock) {
            requireWritesAllowed()
            val session = session(id) ?: return
            persistSession(session.copy(title = title))
            opWriteCount++
        }
    }

    fun setPersona(id: String, personaId: String?) {
        synchronized(writeLock) {
            requireWritesAllowed()
            val session = session(id) ?: return
            persistSession(session.copy(personaId = personaId))
            opWriteCount++
        }
    }

    /** Persists the rolling history fold written by TurnRunner (see
     *  [ChatSession.summary]). */
    fun setSessionSummary(id: String, summary: String, coveredWireMessages: Int) {
        synchronized(writeLock) {
            requireWritesAllowed()
            val session = session(id) ?: return
            persistSession(
                session.copy(summary = summary, summaryUpTo = coveredWireMessages)
            )
            opWriteCount++
        }
    }

    /** Soft delete: the session disappears from the read-model now, but rows and
     *  photos survive until [sweepDeleted] on the next launch — so [undoDelete] can
     *  restore everything in between. */
    fun delete(id: String) {
        synchronized(writeLock) {
            requireWritesAllowed()
            // Row, not the read-model, is the source of truth: a read-model miss must
            // still soft-delete the row unconditionally (like undoDelete reads it).
            val session = runBlocking { dao.sessionRow(id) } ?: return
            if (session.deletedAt != null) return
            lastSessionSyncMs.remove(id)
            opWriteCount++
            runBlocking { dao.upsertSessions(listOf(session.copy(deletedAt = System.currentTimeMillis()))) }
            _sessions.update { list -> list.filterNot { it.id == id } }
        }
    }

    /** Undoes a soft [delete] while the sweep has not yet finalized it. */
    fun undoDelete(id: String) {
        synchronized(writeLock) {
            requireWritesAllowed()
            val session = runBlocking { dao.sessionRow(id) } ?: return
            if (session.deletedAt == null) return
            opWriteCount++
            val restored = session.copy(deletedAt = null)
            runBlocking { dao.upsertSessions(listOf(restored)) }
            touchSessionFlow(restored)
        }
    }

    /** Finalizes soft deletes committed in earlier runs: purges their rows and photo
     *  dirs. Runs at startup before the session load; a process that never restarts
     *  keeps soft-deleted chats hidden but on disk. Open so tests can simulate a
     *  sweep failure (it must degrade to the next launch, never fail startup). */
    internal open fun sweepDeleted() {
        synchronized(writeLock) {
            requireWritesAllowed()
            val ids = runBlocking { dao.deletedSessionIds() }
            if (ids.isEmpty()) return
            ids.forEach { lastSessionSyncMs.remove(it) }
            // Photos only after the rows commit, like delete()/clearAll().
            runBlocking { dao.deleteSessionsWithMessages(ids) }
            ids.forEach { File(photosRoot, it).deleteRecursively() }
        }
    }

    fun deleteIfEmpty(id: String): Boolean {
        synchronized(writeLock) {
            requireWritesAllowed()
            if (session(id) == null) return false
            if (runBlocking { dao.hasMessages(id) }) return false
            delete(id)
            return true
        }
    }

    /** Deletes every message-less session in one DAO query; returns the deleted ids. */
    fun deleteEmptySessions(): List<String> {
        synchronized(writeLock) {
            requireWritesAllowed()
            val empties = runBlocking { dao.emptySessionIds() }
            empties.forEach { delete(it) }
            return empties
        }
    }

    fun session(id: String): ChatSession? = _sessions.value.firstOrNull { it.id == id }

    internal fun adopt(newSessions: List<ChatSession>) {
        requireLoaded()
        synchronized(writeLock) {
            lastSessionSyncMs.clear()
            _sessions.value = newSessions.sortedByDescending { it.updatedAt }
        }
    }

    /**
     * Replaces the transcript tables inside the caller's restore transaction, so the row
     * mapping a restore needs (a message's position becomes its `sortIndex`) lives with
     * the rest of the chat storage instead of in the backup module. Opens no transaction
     * of its own - the whole restore is one - and never touches the read-model:
     * [adopt] publishes the sessions after the commit.
     */
    internal suspend fun writeRowsIn(chats: List<ChatFile>) {
        dao.deleteAllMessages()
        dao.deleteAllSessions()
        if (chats.isEmpty()) return
        dao.upsertSessions(chats.map { it.session })
        dao.upsertMessages(
            chats.flatMap { file ->
                file.messages.mapIndexed { index, message ->
                    ChatMessageRow(file.session.id, (index + 1).toLong(), message)
                }
            },
        )
    }

    fun searchContent(query: String): Map<String, String> = synchronized(writeLock) {
        val q = query.trim()
        if (q.isEmpty()) return emptyMap()
        // Push matching into SQL (GLOB with per-character case classes keeps
        // case-insensitivity for Cyrillic, which LIKE only offers for ASCII);
        // only matching rows come back, not every message of every chat.
        val rows = runBlocking { dao.searchInText(caseInsensitiveGlob(q)) }
        val hits = LinkedHashMap<String, String>()
        for (row in rows) {
            if (hits.containsKey(row.chatId) || session(row.chatId) == null) continue
            val idx = row.text.indexOf(q, ignoreCase = true)
            if (idx >= 0) hits[row.chatId] = searchExcerpt(row.text, idx)
        }
        hits
    }

    private fun searchExcerpt(text: String, matchIndex: Int, radius: Int = 48): String {
        val start = maxOf(0, matchIndex - radius)
        val end = minOf(text.length, matchIndex + radius)
        var s = text.substring(start, end).replace('\n', ' ').trim()
        if (start > 0) s = "…$s"
        if (end < text.length) s = "$s…"
        return s
    }

    fun get(id: String): ChatFile? = synchronized(writeLock) {
        // The in-memory flow is the snapshot of record: every mutation updates
        // _sessions under this same lock, so this is consistent without re-reading
        // the whole sessions table per lookup (exportChats() calls get() per session).
        val session = _sessions.value.firstOrNull { it.id == id } ?: return null
        runBlocking {
            ChatFile(session, dao.messagesForChat(id).map { it.message })
        }
    }

    fun appendMessage(chatId: String, msg: StoredMessage) {
        synchronized(writeLock) {
            requireWritesAllowed()
            val session = session(chatId) ?: run {
                // A deleted chat or a restore that wiped this session mid-turn: the
                // append is dropped by design — but never silently.
                Timber.e(
                    "appendMessage: session %s is gone (deleted or replaced by a restore); dropping a %s message",
                    chatId,
                    msg.role
                )
                return
            }
            opWriteCount++
            val updated = runBlocking {
                db.withWriteTransaction {
                    val seq = dao.maxSeq(chatId) + 1L
                    dao.upsertMessages(listOf(ChatMessageRow(chatId, seq, msg)))
                    val next = session.copy(
                        title = autoTitle(session, msg),
                        updatedAt = System.currentTimeMillis(),
                        preview = previewFromLatestRow(chatId),
                    )
                    dao.upsertSessions(listOf(next))
                    next
                }
            }
            touchSessionFlow(updated)
            lastSessionSyncMs[chatId] = System.currentTimeMillis()
        }
    }

    fun updateMessage(chatId: String, msgId: String, transform: (StoredMessage) -> StoredMessage) {
        synchronized(writeLock) {
            requireWritesAllowed()
            if (runBlocking { liveSessionRow(chatId) } == null) return
            val row = runBlocking { dao.messageRow(chatId, msgId) } ?: return
            runBlocking { dao.upsertMessages(listOf(row.copy(message = transform(row.message)))) }
            val now = System.currentTimeMillis()
            if (now - (lastSessionSyncMs[chatId] ?: 0L) >= sessionSyncIntervalMs) {
                lastSessionSyncMs[chatId] = now
                syncSessionLocked(chatId)
            }
        }
    }

    fun syncSession(chatId: String) {
        synchronized(writeLock) {
            requireWritesAllowed()
            lastSessionSyncMs[chatId] = System.currentTimeMillis()
            syncSessionLocked(chatId)
        }
    }

    private fun syncSessionLocked(chatId: String) {
        val session = session(chatId) ?: return
        persistSession(
            session.copy(
                updatedAt = System.currentTimeMillis(),
                preview = runBlocking { previewFromLatestRow(chatId) },
            ),
        )
        opWriteCount++
    }

    fun truncateAfter(chatId: String, msgId: String) {
        synchronized(writeLock) {
            requireWritesAllowed()
            if (runBlocking { liveSessionRow(chatId) } == null) return
            val rows = runBlocking { dao.messagesForChat(chatId) }
            val idx = rows.indexOfFirst { it.message.id == msgId }
            if (idx < 0 || idx == rows.lastIndex) return
            val removed = rows.drop(idx + 1)
            opWriteCount++
            val updated = runBlocking {
                db.withWriteTransaction {
                    dao.deleteMessagesAfter(chatId, rows[idx].seq)
                    bumpSession(chatId)
                }
            }
            // Photos only after the commit: a rolled-back transaction must not leave
            // surviving rows pointing at deleted files.
            removed.forEach { deletePhotosOf(chatId, it.message.id) }
            updated?.let { touchSessionFlow(it) }
        }
    }

    fun removeMessage(chatId: String, msgId: String) {
        synchronized(writeLock) {
            requireWritesAllowed()
            if (runBlocking { liveSessionRow(chatId) } == null) return
            val row = runBlocking { dao.messageRow(chatId, msgId) } ?: return
            opWriteCount++
            val updated = runBlocking {
                db.withWriteTransaction {
                    dao.deleteMessage(chatId, msgId)
                    bumpSession(chatId)
                }
            }
            deletePhotosOf(chatId, msgId)
            updated?.let { touchSessionFlow(it) }
        }
    }

    fun removeTurn(chatId: String, msgId: String) {
        synchronized(writeLock) {
            requireWritesAllowed()
            if (runBlocking { liveSessionRow(chatId) } == null) return
            val rows = runBlocking { dao.messagesForChat(chatId) }
            val idx = rows.indexOfFirst { it.message.id == msgId }
            if (idx < 0) return
            var end = rows.lastIndex
            for (j in idx + 1..rows.lastIndex) {
                if (rows[j].message.role == "user") {
                    end = j - 1
                    break
                }
            }
            val removed = rows.subList(idx, end + 1).toList()
            opWriteCount++
            val updated = runBlocking {
                db.withWriteTransaction {
                    dao.deleteMessagesAtSeqs(chatId, removed.map { it.seq })
                    bumpSession(chatId)
                }
            }
            removed.forEach { deletePhotosOf(chatId, it.message.id) }
            updated?.let { touchSessionFlow(it) }
        }
    }

    /** Undoes a [removeTurn]: splices the removed messages back after [afterMsgId]
     *  (or at the start of the transcript when null; at the end when the anchor itself
     *  is gone). Implemented as one rewrite of the chat's rows with fresh sequence
     *  numbers, so the restored turn keeps its original position. Photos ride along:
     *  they live in the message payloads, and [deletePhotosOf] only cleared the file
     *  cache keyed by message id, which is rebuilt from the payload on demand. */
    fun restoreTurn(chatId: String, afterMsgId: String?, msgs: List<StoredMessage>) {
        synchronized(writeLock) {
            requireWritesAllowed()
            if (msgs.isEmpty()) return
            if (runBlocking { liveSessionRow(chatId) } == null) return
            val rows = runBlocking { dao.messagesForChat(chatId) }
            val insertAt = when {
                afterMsgId == null -> 0
                else -> rows.indexOfFirst { it.message.id == afterMsgId }
                    .takeIf { it >= 0 }
                    ?.plus(1)
                    ?: rows.size
            }
            val spliced = buildList {
                addAll(rows.subList(0, insertAt).map { it.message })
                addAll(msgs)
                addAll(rows.subList(insertAt, rows.size).map { it.message })
            }
            opWriteCount++
            val updated = runBlocking {
                db.withWriteTransaction {
                    dao.deleteMessagesAtSeqs(chatId, rows.map { it.seq })
                    dao.upsertMessages(spliced.mapIndexed { i, m -> ChatMessageRow(chatId, i.toLong(), m) })
                    bumpSession(chatId)
                }
            }
            updated?.let { touchSessionFlow(it) }
        }
    }

    fun clearAll() {
        requireLoaded()
        synchronized(writeLock) {
            requireWritesAllowed()
            lastSessionSyncMs.clear()
            opWriteCount++
            runBlocking {
                db.withWriteTransaction {
                    dao.deleteAllMessages()
                    dao.deleteAllSessions()
                }
            }
            // Photos only after the commit, like delete()/truncateAfter(): a failed
            // wipe must not leave surviving rows pointing at deleted files.
            photosRoot.listFiles()?.forEach { it.deleteRecursively() }
            _sessions.value = emptyList()
        }
    }

    /**
     * Snapshot of every session with its ordered messages, for full export. Callers
     * that need chats and photos from ONE consistent window take [exportPhotoFiles]
     * right after this, under a store write-suspension (see FullBackupOps).
     */
    fun exportChats(): List<ChatFile> =
        _sessions.value.mapNotNull { get(it.id) }

    /** Photo file snapshot taken under the write lock: relative path → file. The
     *  files themselves are immutable once written (atomicMove), so bytes may be
     *  read lazily after the snapshot — only the size-cap eviction can race it. */
    fun exportPhotoFiles(): List<Pair<String, File>> = synchronized(writeLock) {
        _sessions.value.flatMap { session ->
            photosDir(session.id).listFiles { f -> f.isFile }
                ?.map { f -> "${session.id}/photos/${f.name}" to f }
                ?: emptyList()
        }
    }

    fun persistPhotos(chatId: String, msgId: String, dataUrls: List<String>): List<String> =
        dataUrls.mapIndexed { i, du ->
            val bytes = decodeDataUrlBytes(du)
            if (bytes != null) writePhoto(chatId, msgId, i, bytes) else du
        }

    fun writePhoto(chatId: String, msgId: String, index: Int, bytes: ByteArray): String =
        synchronized(writeLock) {
            requireWritesAllowed()
            val dir = photosDir(chatId).apply { mkdirs() }
            val rel = "$chatId/photos/$msgId-$index.${imageFormatOf(bytes).extension}"
            val target = File(photosRoot, rel)
            val tmp = File(dir, target.name + uniqueTmpSuffix())
            tmp.writeSynced(bytes)
            atomicMove(tmp, target)
            rel
        }

    fun photoFile(relPath: String): File? = containedFile(photosRoot, relPath)

    fun photoDataUrl(relPath: String): String? {
        val f = photoFile(relPath) ?: return null
        if (!f.isFile) return null
        return runCatching {
            "data:${mimeForExtension(f.name.substringAfterLast('.', "jpg"))};base64," +
                java.util.Base64.getEncoder().encodeToString(f.readBytes())
        }.getOrNull()
    }

    fun evictOldPhotos(maxBytes: Long = 500L * 1024 * 1024): Int {
        // Directory walk and stat run OUTSIDE the write lock (it can touch thousands
        // of files); only the delete + DB patch phase is serialized.
        val allPhotos = photosRoot.walkTopDown()
            .filter { it.isFile && it.parentFile?.name == "photos" }
            .sortedBy { it.lastModified() }
            .toList()
        var totalSize = allPhotos.sumOf { it.length() }
        if (totalSize <= maxBytes) return 0
        return synchronized(writeLock) {
            requireWritesAllowed()
            var deleted = 0
            val touched = mutableListOf<Triple<String, String, String>>()
            for (f in allPhotos) {
                if (totalSize <= maxBytes) break
                val size = f.length()
                if (f.delete()) {
                    totalSize -= size
                    deleted++
                    val chatId = f.parentFile?.parentFile?.name
                    val msgId = f.name.substringBeforeLast('-')
                    if (chatId != null && msgId.isNotBlank()) {
                        touched += Triple(chatId, msgId, "$chatId/photos/${f.name}")
                    }
                }
            }
            touched.groupBy { it.first to it.second }.forEach { (key, rels) ->
                val (chatId, msgId) = key
                updateMessage(chatId, msgId) {
                    it.copy(
                        images = it.images - rels.map { rel -> rel.third }.toSet(),
                        evictedPhotos = it.evictedPhotos + rels.size,
                    )
                }
                lastSessionSyncMs[chatId] = System.currentTimeMillis()
                syncSessionLocked(chatId)
            }
            deleted
        }
    }

    /** Deletes photo files no message row references: [writePhoto] lands the file
     *  before the message commits, so a crash or rolled-back transaction in that
     *  window leaves an orphan nothing else ever reclaims (the size-cap eviction
     *  only deletes referenced photos). Files younger than [graceMs] are kept — the
     *  owning message may simply not have committed yet. Returns the number deleted. */
    fun sweepOrphanPhotos(
        nowMs: Long = System.currentTimeMillis(),
        graceMs: Long = 24L * 60 * 60 * 1000,
    ): Int {
        val referenced = synchronized(writeLock) {
            _sessions.value.flatMap { session ->
                get(session.id)?.messages?.flatMap { it.images } ?: emptyList()
            }.toHashSet()
        }
        var deleted = 0
        photosRoot.walkTopDown()
            .filter { it.isFile && it.parentFile?.name == "photos" }
            .forEach { f ->
                val chatId = f.parentFile?.parentFile?.name ?: return@forEach
                val rel = "$chatId/photos/${f.name}"
                if (rel !in referenced && nowMs - f.lastModified() > graceMs && f.delete()) {
                    deleted++
                }
            }
        // Bottom-up so an emptied photos/ dir and its emptied session dir both go.
        photosRoot.walkBottomUp()
            .filter { it.isDirectory && it != photosRoot }
            .forEach { dir -> if (dir.listFiles().isNullOrEmpty()) dir.delete() }
        return deleted
    }

    private fun persistSession(session: ChatSession) {
        runBlocking { dao.upsertSessions(listOf(session)) }
        touchSessionFlow(session)
    }

    /** The persisted row when the chat is live (present and not soft-deleted), else
     *  null. In-flight writes must never resurrect or mutate a soft-deleted chat:
     *  its rows belong to [undoDelete] until [sweepDeleted] finalizes them. */
    private suspend fun liveSessionRow(chatId: String): ChatSession? =
        dao.sessionRow(chatId)?.takeIf { it.deletedAt == null }

    /** Bumps updatedAt/preview from the persisted row; returns null and writes
     *  nothing when the row is missing or soft-deleted — an in-flight write must
     *  never fabricate a session over a soft-deleted one. */
    private suspend fun bumpSession(chatId: String): ChatSession? {
        val current = liveSessionRow(chatId) ?: return null
        val updated = current.copy(
            updatedAt = System.currentTimeMillis(),
            preview = previewFromLatestRow(chatId),
        )
        dao.upsertSessions(listOf(updated))
        return updated
    }

    private fun touchSessionFlow(session: ChatSession) {
        requireLoaded()
        _sessions.update { list ->
            val patched = if (list.any { it.id == session.id }) {
                list.map { if (it.id == session.id) session else it }
            } else {
                list + session
            }
            patched.sortedByDescending { it.updatedAt }
        }
    }

    private fun deletePhotosOf(chatId: String, msgId: String) {
        photosDir(chatId).listFiles { f -> f.name.startsWith("$msgId-") }?.forEach { it.delete() }
    }

    private fun previewOfMessage(msg: StoredMessage, cap: Int = 80): String {
        if (msg.role != "user" && msg.role != "assistant") return ""
        return msg.text.trim().take(cap).ifBlank {
            when {
                msg.images.isNotEmpty() -> strings.resolve(R.string.preview_photo)
                msg.evictedPhotos > 0 -> strings.resolve(R.string.preview_photo_evicted)
                else -> ""
            }
        }
    }

    /** Preview from the single newest user/assistant row (one indexed query), never a
     *  full-chat read. */
    private suspend fun previewFromLatestRow(chatId: String): String =
        dao.latestPreviewRow(chatId)?.let { previewOfMessage(it.message) } ?: ""

    private fun autoTitle(session: ChatSession, msg: StoredMessage): String {
        if (session.title != ChatSession.DEFAULT_TITLE || msg.role != "user") return session.title
        if (msg.text.isNotBlank()) return msg.text.take(40)
        if (msg.images.isNotEmpty()) return strings.resolve(R.string.title_photo)
        if (msg.evictedPhotos > 0) return strings.resolve(R.string.title_photo_evicted)
        return session.title
    }

    private fun decodeDataUrlBytes(dataUrl: String): ByteArray? {
        val i = dataUrl.indexOf(";base64,")
        if (i < 0) return null
        return runCatching {
            java.util.Base64.getDecoder().decode(dataUrl.substring(i + 8))
        }.getOrNull()
    }

    private enum class ImageFormat(val extension: String, val mime: String) {
        JPEG("jpg", "image/jpeg"),
        PNG("png", "image/png"),
        WEBP("webp", "image/webp"),
        GIF("gif", "image/gif"),
    }

    /** Detects the real image format from magic bytes; unknown payloads keep the
     *  historical JPEG handling (the camera/picker pipeline only produces JPEG). */
    private fun imageFormatOf(bytes: ByteArray): ImageFormat = when {
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() ->
            ImageFormat.JPEG

        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() ->
            ImageFormat.PNG

        bytes.size >= 12 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte() ->
            ImageFormat.WEBP

        bytes.size >= 4 &&
            bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x38.toByte() ->
            ImageFormat.GIF

        else -> ImageFormat.JPEG
    }

    private fun mimeForExtension(ext: String): String =
        ImageFormat.entries.firstOrNull { it.extension == ext }?.mime ?: ImageFormat.JPEG.mime

    internal var opWriteCount = 0
        private set

    internal var opIndexReloadCount = 0
        private set

    /** A DB failure here must NOT be flattened into an empty list: that would silently
     *  "lose" every chat and still flip dataReady. Let it throw - [init] completes
     *  [_ready] exceptionally and AppStartup surfaces it as a startup error, exactly
     *  like every other store. */
    private fun loadSessions(): List<ChatSession> {
        opIndexReloadCount++
        return runBlocking { dao.allSessions() }
            .sortedByDescending { it.updatedAt }
    }
}

/**
 * SQLite GLOB pattern matching [query] as a substring under Unicode case-folding.
 * SQLite LIKE only folds ASCII, but chat search must find a lowercase Cyrillic word
 * for an ALL-CAPS Cyrillic query, so every cased character becomes a `[xX]` class and
 * GLOB metacharacters are wrapped to match literally. GLOB matches the whole string,
 * hence the surrounding `*` wildcards.
 */
internal fun caseInsensitiveGlob(query: String): String = buildString {
    append('*')
    for (c in query) {
        val lower = c.lowercaseChar()
        val upper = c.uppercaseChar()
        when {
            lower != upper -> append('[').append(lower).append(upper).append(']')
            c == '*' || c == '?' || c == '[' -> append('[').append(c).append(']')
            c == ']' -> append("[]]")
            else -> append(c)
        }
    }
    append('*')
}
