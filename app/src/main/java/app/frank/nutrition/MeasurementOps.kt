package app.frank.nutrition

import java.util.UUID

/** One measurement to write in a batch: the same inputs as
 *  [NutritionRepository.logMeasurement]. */
data class MeasurementInput(
    val metric: MetricKind,
    val value: Double,
    val loggedAtIso: String,
    val idempotencyKey: String = "",
)

internal class MeasurementOps(private val store: NutritionStore) {

    fun logMeasurement(
        metric: MetricKind,
        value: Double,
        loggedAtIso: String,
        idempotencyKey: String = ""
    ): NutritionRepository.LoggedMeasurement {
        val spec = MeasurementCatalog.spec(metric)
        require(spec.isValidValue(value)) {
            "Value ${nf(value)} is outside the plausible range for $metric (${nf(spec.minValue)}..${nf(spec.maxValue)} canonical)"
        }
        val key = idempotencyKey.ifBlank {
            NutritionRepository.autoMeasurementKey(
                metric,
                value,
                loggedAtIso
            )
        }
        var deduplicated = false
        var result: MeasurementEntry? = null
        store.updateMeasurements { list ->
            val existing = list.firstOrNull { it.idempotencyKey == key }
            if (existing != null) {
                deduplicated = true
                result = existing
                list
            } else {
                val entry = MeasurementEntry(
                    UUID.randomUUID().toString(),
                    metric,
                    value,
                    loggedAtIso,
                    idempotencyKey = key
                )
                result = entry
                list + entry
            }
        }
        return NutritionRepository.LoggedMeasurement(
            result ?: error("store update failed"),
            deduplicated
        )
    }

    /** Logs many measurements in ONE store transform: an import pass resolves a
     *  whole batch against the read-model once instead of re-sorting the journal
     *  per row. Dedup by idempotency key matches [logMeasurement], so a replayed
     *  pass reports the existing rows as deduplicated instead of stacking them.
     *  Unlike the per-row path, validation is all-or-nothing: one out-of-range
     *  value rejects the batch before anything is written. */
    fun logMeasurements(
        inputs: List<MeasurementInput>
    ): List<NutritionRepository.LoggedMeasurement> {
        if (inputs.isEmpty()) return emptyList()
        for (input in inputs) {
            val spec = MeasurementCatalog.spec(input.metric)
            require(spec.isValidValue(input.value)) {
                "Value ${nf(input.value)} is outside the plausible range for ${input.metric} (${nf(spec.minValue)}..${nf(spec.maxValue)} canonical)"
            }
        }
        val results = arrayOfNulls<NutritionRepository.LoggedMeasurement>(inputs.size)
        store.updateMeasurements { list ->
            val byKey = HashMap<String, MeasurementEntry>(list.size * 2)
            for (entry in list) byKey.putIfAbsent(entry.idempotencyKey, entry)
            val added = ArrayList<MeasurementEntry>(inputs.size)
            inputs.forEachIndexed { index, input ->
                val key = input.idempotencyKey.ifBlank {
                    NutritionRepository.autoMeasurementKey(
                        input.metric,
                        input.value,
                        input.loggedAtIso
                    )
                }
                val existing = byKey[key]
                if (existing != null) {
                    results[index] = NutritionRepository.LoggedMeasurement(existing, true)
                } else {
                    val entry = MeasurementEntry(
                        UUID.randomUUID().toString(),
                        input.metric,
                        input.value,
                        input.loggedAtIso,
                        idempotencyKey = key,
                    )
                    byKey[key] = entry
                    added += entry
                    results[index] = NutritionRepository.LoggedMeasurement(entry, false)
                }
            }
            if (added.isEmpty()) list else list + added
        }
        return results.map { it ?: error("store update failed") }
    }

    /** Corrects one row in place. [metric] re-types the entry (the coach's
     *  update_measurement can fix a mis-typed metric); [value] is canonical for
     *  [metric] when both are given, else for the stored metric. Weight rows live in
     *  this same table and the store re-derives its weight projection from it. */
    fun updateMeasurement(
        id: String,
        value: Double?,
        loggedAtIso: String? = null,
        metric: MetricKind? = null,
    ): MeasurementEntry? {
        val current = store.measurements.value.firstOrNull { it.id == id } ?: return null
        val targetKind = metric ?: current.metric
        val nextValue = value ?: current.value
        val spec = MeasurementCatalog.spec(targetKind)
        require(spec.isValidValue(nextValue)) {
            "Value $nextValue is outside the plausible range for $targetKind (${spec.minValue}..${spec.maxValue} canonical)"
        }
        var updated: MeasurementEntry? = null
        store.updateMeasurements { list ->
            list.map { e ->
                if (e.id == id) {
                    val copy = e.copy(
                        metric = targetKind,
                        value = nextValue,
                        loggedAtIso = loggedAtIso ?: e.loggedAtIso,
                    )
                    updated = copy
                    copy
                } else e
            }
        }
        return updated
    }

    fun deleteMeasurement(id: String): Boolean {
        var deleted = false
        store.updateMeasurements { list ->
            val next = list.filterNot { it.id == id }
            deleted = next.size != list.size
            next
        }
        return deleted
    }

    /** Deletes every row in [ids] in ONE store transform; returns how many rows
     *  were actually there. A prune pass collects its whole batch first. */
    fun deleteMeasurements(ids: Collection<String>): Int {
        if (ids.isEmpty()) return 0
        val targets = ids.toHashSet()
        var removed = 0
        store.updateMeasurements { list ->
            val next = list.filterNot { it.id in targets }
            removed = list.size - next.size
            next
        }
        return removed
    }

    fun restoreMeasurement(entry: MeasurementEntry) {
        store.updateMeasurements { list ->
            // Same re-sort invariant as restoreWeight: an undo of a delete must land
            // in the read-model's chronological order, not at the tail.
            if (list.any { it.id == entry.id }) list
            else (list + entry).sortedByLoggedAt { it.loggedAtIso }
        }
    }

    fun measurementsOf(metric: MetricKind): List<MeasurementEntry> =
        store.measurements.value.filter { it.metric == metric }

    fun latestMeasurement(metric: MetricKind): MeasurementEntry? =
        measurementsOf(metric).maxByLoggedAt { it.loggedAtIso }

    fun clearMeasurements(): Int {
        var removed = 0
        store.updateMeasurements { list -> removed = list.size; emptyList() }
        return removed
    }

    /** Onboarding owns its own weight draft: while the wizard is open, every edit
     *  replaces the wizard's previous draft entry (matched by its idempotency-key
     *  prefix) instead of stacking journal rows. It never touches entries it did
     *  not write — a restored or otherwise pre-existing history survives the
     *  wizard intact. After onboarding the normal [logWeight] journal takes over. */
    fun logOnboardingWeight(
        weightG: Double,
        loggedAtIso: String
    ): NutritionRepository.LoggedWeight {
        var result: WeightEntry? = null
        store.updateWeight { list ->
            val previousDraft = list.lastOrNull { it.idempotencyKey.startsWith(ONBOARDING_WEIGHT_KEY_PREFIX) }
            val entry = WeightEntry(
                id = previousDraft?.id ?: UUID.randomUUID().toString(),
                weightG = weightG,
                loggedAtIso = loggedAtIso,
                idempotencyKey = ONBOARDING_WEIGHT_KEY_PREFIX + UUID.randomUUID(),
            )
            result = entry
            (list.filterNot { it.id == entry.id } + entry).sortedByLoggedAt { it.loggedAtIso }
        }
        return NutritionRepository.LoggedWeight(
            result ?: error("store update failed"),
            deduplicated = false,
        )
    }

    fun logWeight(
        weightG: Double,
        loggedAtIso: String,
        idempotencyKey: String = "",
        photoIds: List<String> = emptyList(),
    ): NutritionRepository.LoggedWeight {
        val key = idempotencyKey.ifBlank { NutritionRepository.autoWeightKey(weightG, loggedAtIso) }
        var deduplicated = false
        var result: WeightEntry? = null
        store.updateWeight { list ->
            val existing = list.firstOrNull { it.idempotencyKey == key }
            if (existing != null) {
                deduplicated = true
                val merged = if (photoIds.isEmpty()) {
                    existing
                } else {
                    existing.copy(photoIds = (existing.photoIds + photoIds).distinct())
                }
                result = merged
                if (merged == existing) list else list.map { if (it.id == existing.id) merged else it }
            } else {
                val entry = WeightEntry(
                    UUID.randomUUID().toString(),
                    weightG,
                    loggedAtIso,
                    idempotencyKey = key,
                    photoIds = photoIds,
                )
                result = entry
                (list + entry).sortedByLoggedAt { e -> e.loggedAtIso }
            }
        }
        return NutritionRepository.LoggedWeight(
            result ?: error("store update failed"),
            deduplicated
        )
    }

    fun updateWeight(
        id: String,
        weightG: Double,
        loggedAtIso: String? = null,
        photoIds: List<String>? = null,
    ): WeightEntry? {
        var updated: WeightEntry? = null
        store.updateWeight { list ->
            val next = list.map { e ->
                if (e.id == id) {
                    val copy = e.copy(
                        weightG = weightG,
                        loggedAtIso = loggedAtIso ?: e.loggedAtIso,
                        photoIds = photoIds ?: e.photoIds,
                    )
                    updated = copy
                    copy
                } else e
            }
            next.sortedByLoggedAt { it.loggedAtIso }
        }
        return updated
    }

    fun deleteWeight(id: String): Boolean {
        var deleted = false
        store.updateWeight { list ->
            val next = list.filterNot { it.id == id }
            deleted = next.size != list.size
            next
        }
        return deleted
    }

    /** [deleteMeasurements] for the weight projection: the rows live in the
     *  measurements journal and the store re-derives the projection. */
    fun deleteWeights(ids: Collection<String>): Int {
        if (ids.isEmpty()) return 0
        val targets = ids.toHashSet()
        var removed = 0
        store.updateWeight { list ->
            val next = list.filterNot { it.id in targets }
            removed = list.size - next.size
            next
        }
        return removed
    }

    fun restoreWeight(entry: WeightEntry) {
        store.updateWeight { list ->
            if (list.any { it.id == entry.id }) list
            else (list + entry).sortedByLoggedAt { it.loggedAtIso }
        }
    }

    fun latestWeight(): WeightEntry? = store.weight.value.maxByLoggedAt { it.loggedAtIso }

    fun currentWeightKg(): Double? = latestWeight()?.let { it.weightG / 1000.0 }
}

/** Marks the weight entry the onboarding wizard owns, so its edits replace the
 *  draft in place instead of stacking rows or touching user history. */
internal const val ONBOARDING_WEIGHT_KEY_PREFIX = "onboarding:"
