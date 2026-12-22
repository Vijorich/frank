package app.frank.nutrition

import java.time.Instant
import java.util.UUID

/** The single resolution rule for every memory-id lookup (update_fact, forget_fact,
 *  repo.memoryNotFound): the full id, or any unambiguous prefix of it — including
 *  the bracketed short ids shown in the memory block — resolves to one entry. */
internal sealed interface MemoryIdResolution {
    data class Found(val entry: MemoryEntry) : MemoryIdResolution
    data class Ambiguous(val matches: List<MemoryEntry>) : MemoryIdResolution
    data object NotFound : MemoryIdResolution
}

internal class MemoryOps(private val store: NutritionStore) {

    fun addMemory(text: String, createdByUser: Boolean = false): NutritionRepository.SavedMemory {
        val clean = NutritionRepository.normalizeMemoryText(text)
            ?: throw IllegalArgumentException(
                "Memory fact must be 1..${NutritionRepository.MAX_MEMORY_TEXT_LEN} characters after trimming",
            )
        var result: NutritionRepository.SavedMemory? = null
        store.updateMemory { list ->
            val existing = list.firstOrNull { sameMemoryFact(it.text, clean) }
            if (existing != null) {
                result = NutritionRepository.SavedMemory(existing, duplicated = true)
                list
            } else {
                val entry = MemoryEntry(
                    UUID.randomUUID().toString(),
                    clean,
                    Instant.now().toString(),
                    createdByUser = createdByUser
                )
                result = NutritionRepository.SavedMemory(entry, duplicated = false)
                (listOf(entry) + list).sortedByLoggedAtDescending { m -> m.createdAtIso }
            }
        }
        return result ?: error("store update failed")
    }

    fun updateMemoryText(id: String, text: String): NutritionRepository.SavedMemory? {
        val clean = NutritionRepository.normalizeMemoryText(text)
            ?: throw IllegalArgumentException(
                "Memory fact must be 1..${NutritionRepository.MAX_MEMORY_TEXT_LEN} characters after trimming",
            )
        var result: NutritionRepository.SavedMemory? = null
        store.updateMemory { list ->
            val target = list.firstOrNull { it.id == id } ?: return@updateMemory list
            val duplicate = list.firstOrNull { it.id != id && sameMemoryFact(it.text, clean) }
            val saved = if (duplicate != null) {
                NutritionRepository.SavedMemory(duplicate, duplicated = true)
            } else {
                NutritionRepository.SavedMemory(
                    target.copy(
                        text = clean,
                        updatedAtIso = Instant.now().toString()
                    ), duplicated = false
                )
            }
            result = saved
            val updated = saved.entry
            if (saved.duplicated) list else list.map { m -> if (m.id == target.id) updated else m }
        }
        return result
    }

    fun clearMemory(): Int {
        var removed = 0
        store.updateMemory { list -> removed = list.size; emptyList() }
        return removed
    }

    fun deleteMemory(id: String): Boolean {
        var deleted = false
        store.updateMemory { list ->
            val next = list.filterNot { it.id == id }
            deleted = next.size != list.size
            next
        }
        return deleted
    }

    /** Exact undo of a delete: restores the original entry (id, timestamps, source)
     *  if its id is not already present; never dedupes against other facts. */
    fun restoreMemory(entry: MemoryEntry) {
        store.updateMemory { list ->
            if (list.any { it.id == entry.id }) list
            else (list + entry).sortedByLoggedAtDescending { it.createdAtIso }
        }
    }

    fun resolveMemoryId(raw: String): MemoryEntry? = when (val r = resolve(raw)) {
        is MemoryIdResolution.Found -> r.entry
        is MemoryIdResolution.Ambiguous, MemoryIdResolution.NotFound -> null
    }

    /** An exact full-id match wins over prefix ambiguity; otherwise every entry
     *  whose id starts with the trimmed input is a candidate. Blank input is
     *  NotFound: an empty prefix would match (and with a single stored entry,
     *  "resolve") everything. */
    fun resolve(raw: String): MemoryIdResolution {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return MemoryIdResolution.NotFound
        val list = store.memory.value
        list.firstOrNull { it.id == trimmed }?.let { return MemoryIdResolution.Found(it) }
        val prefixMatches = list.filter { it.id.startsWith(trimmed) }
        return when (prefixMatches.size) {
            0 -> MemoryIdResolution.NotFound
            1 -> MemoryIdResolution.Found(prefixMatches.single())
            else -> MemoryIdResolution.Ambiguous(prefixMatches)
        }
    }

    private fun sameMemoryFact(storedText: String, cleanCandidate: String): Boolean =
        NutritionRepository.normalizeMemoryText(storedText)
            ?.equals(cleanCandidate, ignoreCase = true) == true
}
