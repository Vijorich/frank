package app.frank.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import app.frank.chat.ChatSession

/** Projection for [ChatDao.searchInText]. */
data class ChatTextHit(
    val chatId: String,
    val text: String,
)

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_sessions WHERE deletedAt IS NULL ORDER BY updatedAt DESC")
    suspend fun allSessions(): List<ChatSession>

    @Query("SELECT * FROM chat_sessions WHERE id = :id")
    suspend fun sessionRow(id: String): ChatSession?

    @Upsert
    suspend fun upsertSessions(sessions: List<ChatSession>)

    @Query("DELETE FROM chat_sessions WHERE id IN (:ids)")
    suspend fun deleteSessionsByIds(ids: List<String>)

    @Query("DELETE FROM chat_sessions")
    suspend fun deleteAllSessions()

    /** Ids of soft-deleted sessions whose rows await the next-launch sweep. */
    @Query("SELECT id FROM chat_sessions WHERE deletedAt IS NOT NULL")
    suspend fun deletedSessionIds(): List<String>

    @Query("SELECT * FROM chat_messages WHERE chatId = :chatId ORDER BY seq")
    suspend fun messagesForChat(chatId: String): List<ChatMessageRow>

    /** Row behind the session preview: the newest user/assistant message. role is a
     *  flattened column of the embedded StoredMessage. Deliberately no text filter —
     *  an empty-text message still yields its photo-marker preview. */
    @Query(
        "SELECT * FROM chat_messages WHERE chatId = :chatId " +
            "AND role IN ('user','assistant') ORDER BY seq DESC LIMIT 1",
    )
    suspend fun latestPreviewRow(chatId: String): ChatMessageRow?

    @Upsert
    suspend fun upsertMessages(messages: List<ChatMessageRow>)

    @Query("SELECT COALESCE(MAX(seq), 0) FROM chat_messages WHERE chatId = :chatId")
    suspend fun maxSeq(chatId: String): Long

    @Query("SELECT EXISTS(SELECT 1 FROM chat_messages WHERE chatId = :chatId)")
    suspend fun hasMessages(chatId: String): Boolean

    @Query(
        "SELECT id FROM chat_sessions WHERE deletedAt IS NULL AND NOT EXISTS " +
            "(SELECT 1 FROM chat_messages WHERE chatId = chat_sessions.id)",
    )
    suspend fun emptySessionIds(): List<String>

    /** Substring search over message text; [pattern] is a GLOB with per-character
     *  case classes so matching stays case-insensitive for non-ASCII too. */
    @Query("SELECT chatId, text FROM chat_messages WHERE text GLOB :pattern ORDER BY chatId, seq")
    suspend fun searchInText(pattern: String): List<ChatTextHit>

    @Query("SELECT * FROM chat_messages WHERE chatId = :chatId AND id = :id")
    suspend fun messageRow(chatId: String, id: String): ChatMessageRow?

    @Query("DELETE FROM chat_messages WHERE chatId = :chatId AND id = :id")
    suspend fun deleteMessage(chatId: String, id: String)

    @Query("DELETE FROM chat_messages WHERE chatId = :chatId AND seq > :seq")
    suspend fun deleteMessagesAfter(chatId: String, seq: Long)

    @Query("DELETE FROM chat_messages WHERE chatId = :chatId AND seq IN (:seqs)")
    suspend fun deleteMessagesAtSeqs(chatId: String, seqs: List<Long>)

    @Query("DELETE FROM chat_messages WHERE chatId IN (:chatIds)")
    suspend fun deleteMessagesForChats(chatIds: List<String>)

    @Query("DELETE FROM chat_messages")
    suspend fun deleteAllMessages()

    @Transaction
    suspend fun deleteSessionsWithMessages(ids: List<String>) {
        deleteSessionsByIds(ids)
        deleteMessagesForChats(ids)
    }
}
