package app.frank.db

class ListDiff<T, K>(val upsert: List<T>, val deleteKeys: List<K>)

fun <T, K> diffByKey(old: List<T>, new: List<T>, key: (T) -> K): ListDiff<T, K> {
    if (old.isEmpty()) return ListDiff(new, emptyList())
    val oldByKey = LinkedHashMap<K, T>(old.size * 2)
    for (o in old) oldByKey[key(o)] = o
    val seen = HashSet<K>(new.size * 2)
    val upsert = ArrayList<T>()
    for (n in new) {
        val k = key(n)
        seen += k
        if (oldByKey[k] != n) upsert += n
    }
    val deleteKeys = ArrayList<K>()
    for (o in old) {
        val k = key(o)
        if (k !in seen) deleteKeys += k
    }
    return ListDiff(upsert, deleteKeys)
}

class TableTracker<T, K>(
    initial: List<T>,
    private val keyOf: (T) -> K,
    private val upsert: suspend (List<T>) -> Unit,
    private val delete: suspend (List<K>) -> Unit,
) {
    var last: List<T> = initial
        private set

    /** Writes the diff between [last] and [current] without advancing the baseline.
     *  The baseline must move only after the caller's transaction committed ([adopt]
     *  via [syncCommitted]): a commit-time failure (disk full, IO error) would
     *  otherwise leave [last] claiming rows that never landed, so the retry would
     *  diff empty, report success and drop the table with nothing on disk. */
    suspend fun sync(current: List<T>) {
        val diff = diffByKey(last, current, keyOf)
        if (diff.upsert.isNotEmpty()) upsert(diff.upsert)
        delete(diff.deleteKeys)
    }

    fun adopt(current: List<T>) {
        last = current
    }
}

/** [TableTracker.sync] inside [transact], with the baseline advanced only once the
 *  transaction returned — i.e. committed. A failed commit leaves the diff intact so
 *  the retry (WriteScheduler) writes the same rows instead of a no-op. */
internal suspend fun <T, K> TableTracker<T, K>.syncCommitted(
    current: List<T>,
    transact: suspend (suspend () -> Unit) -> Unit,
) {
    transact { sync(current) }
    adopt(current)
}

fun <T> List<T>.chunkedForDelete(chunkSize: Int = DELETE_CHUNK_SIZE): List<List<T>> =
    chunked(chunkSize)

const val DELETE_CHUNK_SIZE = 500
