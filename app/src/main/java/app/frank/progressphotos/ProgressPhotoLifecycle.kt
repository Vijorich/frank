package app.frank.progressphotos

import app.frank.nutrition.WeightEntry
import app.frank.nutrition.maxByLoggedAt
import app.frank.nutrition.parseInstantOrNull
import kotlin.math.abs

/** Unreferenced photos younger than this are kept: they may belong to a staged
 *  editor session or an in-flight write that has not committed yet. */
internal const val PHOTO_ORPHAN_GRACE_MS = 24L * 60 * 60 * 1000

/**
 * Maps each legacy photo to the weight entry whose timestamp is closest to the
 * photo's file timestamp. Falls back to the newest entry when a timestamp cannot
 * be parsed; an empty weight list leaves everything unassigned. Legacy corpora
 * may exceed [MAX_PHOTOS_PER_WEIGHT] on one entry; the editor shows all of them
 * and simply hides the add tile.
 */
internal fun assignLegacyPhotos(
    photos: List<ProgressPhotoStore.ProgressPhoto>,
    weights: List<WeightEntry>,
): Map<String, List<String>> {
    if (photos.isEmpty() || weights.isEmpty()) return emptyMap()
    val moments = weights.mapNotNull { weight ->
        parseInstantOrNull(weight.loggedAtIso)?.toEpochMilli()?.let { weight.id to it }
    }
    val fallbackId = weights.maxByLoggedAt { it.loggedAtIso }?.id ?: weights.last().id
    val assignments = linkedMapOf<String, MutableList<String>>()
    photos.forEach { photo ->
        val target = moments
            .minByOrNull { (_, at) -> abs(at - photo.takenAtEpochMs) }
            ?.first ?: fallbackId
        assignments.getOrPut(target) { mutableListOf() } += photo.id
    }
    return assignments
}

/**
 * Startup reconciliation for the weight-entry photo model:
 * 1. On the first run after upgrading, adopts every unreferenced progress photo
 *    into the closest weight entry, so legacy files stay reachable and removable.
 * 2. Deletes unreferenced files older than [PHOTO_ORPHAN_GRACE_MS], reclaiming
 *    files from deleted weights, wiped measurements and abandoned staged sessions.
 *
 * The marker lives inside the corpus directory, so a full restore or reset drops
 * it and the reconciled restore corpus runs through adoption again (benign:
 * already linked photos are skipped; legacy backup photos get adopted).
 *
 * Returns true when the weight entries changed. Photo deletion failures are
 * swallowed here (the next launch retries the sweep). If the adoption write
 * reports failure, neither the marker nor the sweep runs, so the next launch
 * retries adoption instead of treating the photos as orphans.
 */
internal suspend fun reconcileProgressPhotos(
    store: ProgressPhotoStore,
    weights: List<WeightEntry>,
    updateWeights: ((List<WeightEntry>) -> List<WeightEntry>) -> Unit,
    flush: suspend () -> Unit,
    writeFailed: () -> Boolean = { false },
    nowMs: Long = System.currentTimeMillis(),
): Boolean {
    val photos = store.list()
    if (photos.isEmpty()) return false
    // Only weight rows currently carry photoIds; extend this set if another metric
    // ever stores photo references.
    var referenced = weights.flatMap { it.photoIds }.toSet()
    var updated = false
    if (!store.legacyAdoptionDone()) {
        if (weights.isEmpty()) return false
        val assignments = assignLegacyPhotos(photos.filter { it.id !in referenced }, weights)
        if (assignments.isNotEmpty()) {
            updateWeights { list ->
                list.map { weight ->
                    val add = assignments[weight.id].orEmpty()
                    if (add.isEmpty()) {
                        weight
                    } else {
                        weight.copy(photoIds = (weight.photoIds + add).distinct())
                    }
                }
            }
            flush()
            if (writeFailed()) return false
            referenced = referenced + assignments.values.flatten()
            updated = true
        }
        store.markLegacyAdoptionDone()
    }
    photos
        .filter { it.id !in referenced && nowMs - it.takenAtEpochMs >= PHOTO_ORPHAN_GRACE_MS }
        .forEach { store.delete(it.id) }
    return updated
}
