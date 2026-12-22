package app.frank.chat

import android.util.LruCache
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.parseMarkdown

private class Parsed(val text: String, val state: State)

private val parsedCache = object : LruCache<String, Parsed>(128) {}

/** Cheap key for one answer: the id, its length and its String hash. Unlike the old
 *  SHA-256 plus per-byte `"%02x".format`, this allocates no digest, byte array or
 *  Formatter. A collision cannot serve the wrong parse: the entry keeps its source
 *  text and is only a hit when that text matches. */
internal fun markdownCacheKey(id: String, text: String): String =
    id + ":" + text.length + ":" + text.hashCode()

internal fun parsedMarkdown(id: String, text: String): State {
    val key = markdownCacheKey(id, text)
    parsedCache.get(key)?.takeIf { it.text == text }?.let { return it.state }
    return parseMarkdown(text).also { parsedCache.put(key, Parsed(text, it)) }
}

internal fun markdownCached(id: String, text: String): Boolean =
    parsedCache.get(markdownCacheKey(id, text))?.text == text

/** The assistant rows whose markdown is not parsed yet (the prewarm list). Pure,
 *  and main-thread-cheap now that the key is a length plus a String hash instead of
 *  a digest of the whole answer, so it is safe to call from composition or off it. */
internal fun coldAssistantMessages(
    msgs: List<StoredMessage>,
    streamingId: String?
): List<StoredMessage> =
    msgs.filter {
        it.role == StoredMessage.ROLE_ASSISTANT && it.text.isNotBlank() && it.id != streamingId &&
            !markdownCached(it.id, it.text)
    }
