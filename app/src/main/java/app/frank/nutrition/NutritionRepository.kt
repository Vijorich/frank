package app.frank.nutrition

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

@SingleIn(AppScope::class)
@Inject
class NutritionRepository(
    private val store: NutritionStore,
    /** Opt-in cycle context for insight lines; [CycleContext.Empty] when the user
     *  never enabled tracking. */
    private val cycleContext: CycleContext = CycleContext.Empty,
) {

    val meals: StateFlow<List<Meal>> = store.meals
    val mealItems: StateFlow<List<MealItem>> = store.mealItems
    val water: StateFlow<List<WaterEntry>> = store.water
    val measurements: StateFlow<List<MeasurementEntry>> = store.measurements
    val weight: StateFlow<List<WeightEntry>> = store.weight
    val goals: StateFlow<NutritionGoals> = store.goals
    val settings: StateFlow<NutritionSettings> = store.settings
    val memory: StateFlow<List<MemoryEntry>> = store.memory
    val lastWriteFailed: StateFlow<Boolean> = store.lastWriteFailed

    private val dayIndex = DayIndex(store) { zone() }
    private val mealsOps = MealsOps(store, dayIndex) { zone() }
    private val waterOps = WaterOps(store, dayIndex)
    private val measurementOps = MeasurementOps(store)
    private val memoryOps = MemoryOps(store)
    private val settingsOps = SettingsOps(store)

    /** Opt-in menstrual-cycle context (period starts, ascending) for the coach's
     *  insight line. Empty means tracking is off. */
    fun cycleStarts(): List<String> = cycleContext.periodStarts()

    /** Same opt-in context: menstrual-flow entries ("YYYY-MM-DD|level"). */
    fun cycleFlow(): List<String> = cycleContext.flowLog()

    suspend fun awaitReady() = store.awaitReady()

    suspend fun flush() = store.flush()

    suspend fun retryWrite() = store.retryWrite()

    fun zone(): ZoneId = resolveZone(store.settings.value.timezone)

    data class LoggedMeal(val meal: Meal, val deduplicated: Boolean)

    data class LoggedWater(val entry: WaterEntry, val deduplicated: Boolean)

    data class LoggedWeight(val entry: WeightEntry, val deduplicated: Boolean)

    data class LoggedMeasurement(val entry: MeasurementEntry, val deduplicated: Boolean)

    data class MealFields(
        val description: String,
        val mealType: String,
        val calories: Double?,
        val proteinG: Double?,
        val carbsG: Double?,
        val fatG: Double?,
        val fiberG: Double?,
        val sugarG: Double?,
        val caffeineMg: Double?,
        val sodiumMg: Double? = null,
        val saturatedFatG: Double? = null,
        val addedSugarG: Double? = null,
        val notes: String? = null,
        /** When non-empty, the parent meal's totals are recomputed from these
         *  items and the description is generated if it is blank. */
        val items: List<MealItemInput> = emptyList(),
    )

    fun logMeal(
        fields: MealFields,
        loggedAtIso: String,
        idempotencyKey: String,
        sourceId: String? = null,
        autoKeyScope: String = "",
    ): LoggedMeal = mealsOps.logMeal(fields, loggedAtIso, idempotencyKey, sourceId, autoKeyScope)

    /** Copies a meal and its item rows into a fresh diary entry at [loggedAtIso]
     *  in the diary zone. The source's stored parent nutrients are preserved
     *  verbatim even when they differ from the item sums; the source stays
     *  untouched. */
    fun duplicateMeal(meal: Meal, loggedAtIso: String): Meal =
        mealsOps.duplicateMeal(meal, loggedAtIso)

    fun updateMeal(
        id: String,
        transform: (Meal) -> Meal,
    ): Meal? = mealsOps.updateMeal(id, transform)

    fun deleteMeal(id: String): Boolean = mealsOps.deleteMeal(id)

    /** Delete-undo: [MealsOps.restoreMeal]; items are restored when the caller
     *  kept them (the diary undo effect does). */
    fun restoreMeal(meal: Meal, items: List<MealItem> = emptyList()): Boolean =
        mealsOps.restoreMeal(meal, items)

    fun mealItemsFor(mealId: String): List<MealItem> =
        store.mealItems.value.filter { it.mealId == mealId }.sortedBy { it.sortIndex }

    /** Replace one meal's item rows and recompute the parent totals from them. */
    fun replaceMealItems(mealId: String, items: List<MealItemInput>): Meal? =
        mealsOps.replaceMealItems(mealId, items)

    fun logWater(amountMl: Int, loggedAtIso: String, idempotencyKey: String = ""): LoggedWater =
        waterOps.logWater(amountMl, loggedAtIso, idempotencyKey)

    /** Quick-add of water "now" for one-tap surfaces (home-screen widget, in-chat
     *  card): every tap is a fresh entry, never a dedup hit against an earlier one. */
    fun logWaterNow(amountMl: Int): LoggedWater =
        logWater(amountMl, Instant.now().toString(), idempotencyKey = "manual:" + UUID.randomUUID())

    fun updateWater(id: String, amountMl: Int? = null, loggedAtIso: String? = null): WaterEntry? =
        waterOps.updateWater(id, amountMl, loggedAtIso)

    fun deleteWater(id: String): Boolean = waterOps.deleteWater(id)

    /** [deleteWater] for a whole batch: one store transform. */
    fun deleteWater(ids: Collection<String>): Int = waterOps.deleteWater(ids)

    fun logWeight(
        weightG: Double,
        loggedAtIso: String,
        idempotencyKey: String = "",
        photoIds: List<String> = emptyList(),
    ): LoggedWeight =
        measurementOps.logWeight(weightG, loggedAtIso, idempotencyKey, photoIds)

    /** Onboarding-only: keeps exactly one weight entry. */
    fun logOnboardingWeight(weightG: Double, loggedAtIso: String): LoggedWeight =
        measurementOps.logOnboardingWeight(weightG, loggedAtIso)

    fun updateWeight(
        id: String,
        weightG: Double,
        loggedAtIso: String? = null,
        photoIds: List<String>? = null,
    ): WeightEntry? =
        measurementOps.updateWeight(id, weightG, loggedAtIso, photoIds)

    fun deleteWeight(id: String): Boolean = measurementOps.deleteWeight(id)

    /** [deleteWeight] for a whole batch: one store transform. */
    fun deleteWeights(ids: Collection<String>): Int = measurementOps.deleteWeights(ids)

    fun restoreWeight(entry: WeightEntry) = measurementOps.restoreWeight(entry)

    fun setGoals(transform: (NutritionGoals) -> NutritionGoals) = settingsOps.setGoals(transform)

    fun logMeasurement(
        metric: MetricKind,
        value: Double,
        loggedAtIso: String,
        idempotencyKey: String = ""
    ): LoggedMeasurement =
        measurementOps.logMeasurement(metric, value, loggedAtIso, idempotencyKey)

    /** [logMeasurement] for a whole batch: one store transform, one journal
     *  re-sort, one debounced write. */
    fun logMeasurements(inputs: List<MeasurementInput>): List<LoggedMeasurement> =
        measurementOps.logMeasurements(inputs)

    fun updateMeasurement(
        id: String,
        value: Double?,
        loggedAtIso: String? = null,
        metric: MetricKind? = null,
    ): MeasurementEntry? =
        measurementOps.updateMeasurement(id, value, loggedAtIso, metric)

    fun deleteMeasurement(id: String): Boolean = measurementOps.deleteMeasurement(id)

    /** [deleteMeasurement] for a whole batch: one store transform. */
    fun deleteMeasurements(ids: Collection<String>): Int = measurementOps.deleteMeasurements(ids)

    fun restoreMeasurement(entry: MeasurementEntry) = measurementOps.restoreMeasurement(entry)

    fun measurementsOf(metric: MetricKind): List<MeasurementEntry> =
        measurementOps.measurementsOf(metric)

    fun latestMeasurement(metric: MetricKind): MeasurementEntry? =
        measurementOps.latestMeasurement(metric)

    fun clearMeasurements(): Int = measurementOps.clearMeasurements()

    /** Removes every measurement (weights included — they share the table) and
     *  water entry whose idempotency key matches [predicate], in ONE read-model
     *  update and one transaction: pruning an imported corpus must not be able
     *  to die between the tables and still report success. Returns the number of
     *  rows removed. */
    fun removeEntriesWhere(predicate: (idempotencyKey: String) -> Boolean): Int {
        var removed = 0
        store.updateMeasurementsAndWater(
            measurements = { list ->
                list.filterNot { predicate(it.idempotencyKey) }
                    .also { next -> removed += list.size - next.size }
            },
            water = { list ->
                list.filterNot { predicate(it.idempotencyKey) }
                    .also { next -> removed += list.size - next.size }
            },
        )
        return removed
    }

    fun updateSettings(transform: (NutritionSettings) -> NutritionSettings) =
        settingsOps.updateSettings(transform)

    fun setMetricEnabled(kind: MetricKind, enabled: Boolean) =
        settingsOps.setMetricEnabled(kind, enabled)

    fun clearMeals(): Int = mealsOps.clearMeals()

    fun clearWater(): Int = waterOps.clearWater()

    fun addMemory(text: String, createdByUser: Boolean = false): SavedMemory =
        memoryOps.addMemory(text, createdByUser)

    fun updateMemoryText(id: String, text: String): SavedMemory? =
        memoryOps.updateMemoryText(id, text)

    fun clearMemory(): Int = memoryOps.clearMemory()

    fun deleteMemory(id: String): Boolean = memoryOps.deleteMemory(id)

    fun restoreMemory(entry: MemoryEntry) = memoryOps.restoreMemory(entry)

    fun resolveMemoryId(raw: String): MemoryEntry? = memoryOps.resolveMemoryId(raw)

    /** Error text that separates "several entries share this prefix" from "no such
     *  entry", listing the candidates so the model can pick a longer prefix without
     *  an extra list_memories round-trip. The Found branch only happens if the store
     *  mutated between the caller's resolve and this call. */
    fun memoryNotFound(id: String): String = when (val r = memoryOps.resolve(id)) {
        is MemoryIdResolution.Ambiguous ->
            "Memory id prefix '$id' matches several entries (" +
                r.matches.joinToString(", ") { it.id } +
                "). Pass a longer prefix or the full id."

        is MemoryIdResolution.Found ->
            "Memory entry '$id' changed before the failure could be reported; re-run list_memories."

        MemoryIdResolution.NotFound -> "Memory entry not found: $id"
    }

    data class SavedMemory(val entry: MemoryEntry, val duplicated: Boolean)

    /** Meals whose diary day is [date]. The day is derived from each meal's own
     *  log-time zone ([Meal.zoneId]), so a profile-timezone change does not move
     *  history; legacy rows without a stamp follow the current profile zone. */
    fun mealsOn(date: String): List<Meal> = mealsOps.mealsOn(date)

    fun waterOn(date: String): List<WaterEntry> = waterOps.waterOn(date)

    fun latestWeight(): WeightEntry? = measurementOps.latestWeight()

    fun currentWeightKg(): Double? = measurementOps.currentWeightKg()

    companion object {
        const val MAX_MEMORY_TEXT_LEN = 500

        /** One glass — the shared amount for every one-tap water surface (the
         *  notification quick action, the in-chat card, the dashboard quick-add). */
        const val QUICK_WATER_ML = 250

        fun normalizeMemoryText(text: String): String? {
            val clean = text.trim().replace(Regex("\\s+"), " ")
            return clean.ifEmpty { null }?.takeIf { it.length <= MAX_MEMORY_TEXT_LEN }
        }

        fun autoKey(fields: MealFields, loggedAtIso: String, scope: String = ""): String {
            // One rounding scheme for every nutrient component: keys that differ only
            // below stored precision (499.6 vs 500.4 kcal, 0.01 g macros) must collide
            // so a model replay of the same meal dedups instead of double-logging.
            fun stored(v: Double): String = roundTo(v, 1).toString()
            val joined = listOf(
                fields.description,
                fields.mealType,
                fields.calories?.let(::stored),
                fields.proteinG?.let(::stored),
                fields.carbsG?.let(::stored),
                fields.fatG?.let(::stored),
                fields.fiberG?.let(::stored),
                fields.sugarG?.let(::stored),
                fields.caffeineMg?.let(::stored),
                fields.sodiumMg?.let(::stored),
                // saturatedFatG/addedSugarG are deliberately NOT part of the hash:
                // the auto key is a PERSISTED format (released rows carry it), so
                // adding components would change every recomputed key and turn a
                // model replay or re-import into a duplicate meal.
                fields.notes,
                fields.items.joinToString(",") { it.name + ":" + (it.grams ?: it.quantity ?: 0.0) },
                loggedAtIso,
            ).joinToString("\u0000") { it ?: "" }
            val hash = sha256(joined)
            return if (scope.isEmpty()) "auto:" + hash else "auto:$scope:$hash"
        }

        fun autoWaterKey(amountMl: Int, loggedAtIso: String): String =
            "water:" + sha256(amountMl.toString() + "\u0000" + loggedAtIso)

        fun autoWeightKey(weightG: Double, loggedAtIso: String): String =
            "weight:" + sha256(weightG.toString() + "\u0000" + loggedAtIso)

        fun autoMeasurementKey(metric: MetricKind, value: Double, loggedAtIso: String): String =
            "measurement:" + sha256(metric.name + "\u0000" + value.toString() + "\u0000" + loggedAtIso)

        fun sha256(s: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(s.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
