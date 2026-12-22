package app.frank.nutrition

import java.util.UUID

internal class WaterOps(
    private val store: NutritionStore,
    private val dayIndex: DayIndex,
) {
    fun logWater(
        amountMl: Int,
        loggedAtIso: String,
        idempotencyKey: String = ""
    ): NutritionRepository.LoggedWater {
        val key = idempotencyKey.ifBlank { NutritionRepository.autoWaterKey(amountMl, loggedAtIso) }
        var deduplicated = false
        var result: WaterEntry? = null
        store.updateWater { list ->
            val existing = list.firstOrNull { it.idempotencyKey == key }
            if (existing != null) {
                deduplicated = true
                result = existing
                list
            } else {
                val entry = WaterEntry(
                    UUID.randomUUID().toString(),
                    amountMl,
                    loggedAtIso,
                    idempotencyKey = key
                )
                result = entry
                (list + entry).sortedByLoggedAt { it.loggedAtIso }
            }
        }
        return NutritionRepository.LoggedWater(result ?: error("store update failed"), deduplicated)
    }

    fun updateWater(
        id: String,
        amountMl: Int? = null,
        loggedAtIso: String? = null,
    ): WaterEntry? {
        var updated: WaterEntry? = null
        store.updateWater { list ->
            val next = list.map { entry ->
                if (entry.id == id) {
                    entry.copy(
                        amountMl = amountMl ?: entry.amountMl,
                        loggedAtIso = loggedAtIso ?: entry.loggedAtIso,
                    ).also { updated = it }
                } else entry
            }
            // The list is chronological ([logWater] sorts), so a re-stamped entry must
            // move to its new position instead of keeping its old index: the day
            // buckets read this list in order.
            if (loggedAtIso != null) next.sortedByLoggedAt { it.loggedAtIso } else next
        }
        return updated
    }

    fun deleteWater(id: String): Boolean {
        var deleted = false
        store.updateWater { list ->
            val next = list.filterNot { it.id == id }
            deleted = next.size != list.size
            next
        }
        return deleted
    }

    /** Deletes every row in [ids] in ONE store transform; returns how many rows
     *  were actually there. A prune pass collects its whole batch first. */
    fun deleteWater(ids: Collection<String>): Int {
        if (ids.isEmpty()) return 0
        val targets = ids.toHashSet()
        var removed = 0
        store.updateWater { list ->
            val next = list.filterNot { it.id in targets }
            removed = list.size - next.size
            next
        }
        return removed
    }

    fun waterOn(date: String): List<WaterEntry> = dayIndex.waterOn(date)

    fun clearWater(): Int {
        var removed = 0
        store.updateWater { list -> removed = list.size; emptyList() }
        return removed
    }
}
