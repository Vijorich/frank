package app.frank.nutrition

import androidx.room3.withWriteTransaction
import app.frank.db.AppDatabase
import app.frank.db.DebouncedDomainStore
import app.frank.db.GoalsRow
import app.frank.db.ReadinessGatedStateFlow
import app.frank.db.SettingsRow
import app.frank.db.TableTracker
import app.frank.db.WriteScheduler
import app.frank.db.chunkedForDelete
import app.frank.db.syncCommitted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

internal enum class NutritionTable {
    MEALS, MEAL_ITEMS, MEALS_AND_ITEMS, WATER, MEASUREMENTS, MEASUREMENTS_AND_WATER, GOALS,
    SETTINGS, MEMORY,
}

class NutritionStore(
    private val db: AppDatabase,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val debounceMs: Long = 300L,
    private val retryBaseMs: Long = 2_000L,
    private val faultInjector: (() -> Unit)? = null,
) : DebouncedDomainStore {
    private val dao get() = db.nutritionDao()

    private val _ready = CompletableDeferred<Unit>()

    /** Suspends until the initial DAO load has populated the read-model. */
    override suspend fun awaitReady() = _ready.await()

    private val _meals = MutableStateFlow(emptyList<Meal>())
    val meals: StateFlow<List<Meal>> = gated(_meals, "NutritionStore.meals")

    private val _mealItems = MutableStateFlow(emptyList<MealItem>())
    val mealItems: StateFlow<List<MealItem>> = gated(_mealItems, "NutritionStore.mealItems")

    private val _water = MutableStateFlow(emptyList<WaterEntry>())
    val water: StateFlow<List<WaterEntry>> = gated(_water, "NutritionStore.water")

    private val _measurements = MutableStateFlow(emptyList<MeasurementEntry>())
    val measurements: StateFlow<List<MeasurementEntry>> =
        gated(_measurements, "NutritionStore.measurements")

    private val _weight = MutableStateFlow(emptyList<WeightEntry>())
    val weight: StateFlow<List<WeightEntry>> = gated(_weight, "NutritionStore.weight")

    private val _goals = MutableStateFlow(NutritionGoals())
    val goals: StateFlow<NutritionGoals> = gated(_goals, "NutritionStore.goals")

    private val _settings = MutableStateFlow(NutritionSettings())
    val settings: StateFlow<NutritionSettings> = gated(_settings, "NutritionStore.settings")

    private val _memory = MutableStateFlow(emptyList<MemoryEntry>())
    val memory: StateFlow<List<MemoryEntry>> = gated(_memory, "NutritionStore.memory")

    /** Public read-model facade: `.value` fails loudly until the initial load lands. */
    private fun <T> gated(flow: StateFlow<T>, label: String): StateFlow<T> =
        ReadinessGatedStateFlow(flow, label) { _ready.isCompleted }

    private val mealsTracker = TableTracker(
        initial = emptyList(),
        keyOf = { it: Meal -> it.id },
        upsert = { dao.upsertMeals(it) },
        delete = { keys -> keys.chunkedForDelete().forEach { dao.deleteMealsByIds(it) } },
    )
    private val mealItemsTracker = TableTracker(
        initial = emptyList(),
        keyOf = { it: MealItem -> it.id },
        upsert = { dao.upsertMealItems(it) },
        delete = { keys -> keys.chunkedForDelete().forEach { dao.deleteMealItemsByIds(it) } },
    )
    private val waterTracker = TableTracker(
        initial = emptyList(),
        keyOf = { it: WaterEntry -> it.id },
        upsert = { dao.upsertWater(it) },
        delete = { keys -> keys.chunkedForDelete().forEach { dao.deleteWaterByIds(it) } },
    )
    private val measurementsTracker = TableTracker(
        initial = emptyList(),
        keyOf = { it: MeasurementEntry -> it.id },
        upsert = { dao.upsertMeasurements(it) },
        delete = { keys -> keys.chunkedForDelete().forEach { dao.deleteMeasurementsByIds(it) } },
    )
    private val memoryTracker = TableTracker(
        initial = emptyList(),
        keyOf = { it: MemoryEntry -> it.id },
        upsert = { dao.upsertMemory(it) },
        delete = { keys -> keys.chunkedForDelete().forEach { dao.deleteMemoryByIds(it) } },
    )

    private val writer = WriteScheduler(
        scope = scope,
        debounceMs = debounceMs,
        retryBaseMs = retryBaseMs,
        persist = ::persist,
    )
    override val lastWriteFailed: StateFlow<Boolean> = writer.lastWriteFailed

    private val updateLock = Any()

    // Declared after updateLock and the trackers on purpose: the loader coroutine must never
    // observe a not-yet-initialized property (the launch below can run before the constructor ends).
    init {
        scope.launch {
            try {
                val meals = dao.allMeals()
                val mealItems = dao.allMealItems()
                val water = dao.allWater()
                val measurements = dao.allMeasurements().sortedByLoggedAt { it.loggedAtIso }
                val goals = dao.goalsRow()?.goals ?: NutritionGoals()
                val settings = dao.settingsRow()?.settings ?: NutritionSettings()
                val memory = dao.allMemory()
                synchronized(updateLock) {
                    _meals.value = meals
                    _mealItems.value = mealItems
                    _water.value = water
                    _measurements.value = measurements
                    _weight.value = weightProjection(measurements)
                    _goals.value = goals
                    _settings.value = settings
                    _memory.value = memory
                    mealsTracker.adopt(meals)
                    mealItemsTracker.adopt(mealItems)
                    waterTracker.adopt(water)
                    measurementsTracker.adopt(measurements)
                    memoryTracker.adopt(memory)
                }
                _ready.complete(Unit)
            } catch (e: Exception) {
                Timber.e(e, "NutritionStore: initial load failed")
                _ready.completeExceptionally(e)
            }
        }
    }

    fun updateMeals(transform: (List<Meal>) -> List<Meal>) =
        updateFlow(_meals, NutritionTable.MEALS, transform)

    fun updateMealItems(transform: (List<MealItem>) -> List<MealItem>) =
        updateFlow(_mealItems, NutritionTable.MEAL_ITEMS, transform)

    /** Applies one meals transform and one meal-items transform in a SINGLE read-model
     *  update and one debounced write, which persists both tables inside one
     *  `withWriteTransaction`. A meal and its items are one logical row: seen
     *  separately, a reader could catch the meal before its items, and a failure
     *  between the two writes left half a meal on disk. [items] runs after [meals],
     *  inside the same lock, so it may read what [meals] decided. */
    fun updateMealWithItems(
        meals: (List<Meal>) -> List<Meal>,
        items: (List<MealItem>) -> List<MealItem>,
    ) {
        check(_ready.isCompleted) { "NutritionStore written before the initial load completed" }
        var changed = false
        synchronized(updateLock) {
            val nextMeals = meals(_meals.value)
            val nextItems = items(_mealItems.value)
            if (nextMeals != _meals.value) {
                _meals.value = nextMeals
                changed = true
            }
            if (nextItems != _mealItems.value) {
                _mealItems.value = nextItems
                changed = true
            }
        }
        if (changed) writer.scheduleWrite(NutritionTable.MEALS_AND_ITEMS)
    }

    fun updateWater(transform: (List<WaterEntry>) -> List<WaterEntry>) =
        updateFlow(_water, NutritionTable.WATER, transform)

    fun updateMeasurements(transform: (List<MeasurementEntry>) -> List<MeasurementEntry>) {
        check(_ready.isCompleted) { "NutritionStore written before the initial load completed" }
        synchronized(updateLock) {
            val next = transform(_measurements.value).sortedByLoggedAt { it.loggedAtIso }
            if (next == _measurements.value) return
            _measurements.value = next
            _weight.value = weightProjection(next)
        }
        writer.scheduleWrite(NutritionTable.MEASUREMENTS)
    }

    fun updateWeight(transform: (List<WeightEntry>) -> List<WeightEntry>) {
        updateMeasurements { list ->
            val nextWeights = transform(weightProjection(list))
            list.filter { it.metric != MetricKind.WEIGHT } + nextWeights.map { it.toMeasurement() }
        }
    }

    /** Applies one measurements transform (weight projection re-derived) and one
     *  water transform in a SINGLE read-model update and one debounced write,
     *  persisted inside one `withWriteTransaction`. A caller that removes a
     *  corpus spanning both tables — the Health Connect "remove imported data"
     *  action — must not be able to die between them and leave half of it
     *  behind, so the pair is one logical mutation like [updateMealWithItems]. */
    fun updateMeasurementsAndWater(
        measurements: (List<MeasurementEntry>) -> List<MeasurementEntry>,
        water: (List<WaterEntry>) -> List<WaterEntry>,
    ) {
        check(_ready.isCompleted) { "NutritionStore written before the initial load completed" }
        var changed = false
        synchronized(updateLock) {
            val nextMeasurements = measurements(_measurements.value)
                .sortedByLoggedAt { it.loggedAtIso }
            if (nextMeasurements != _measurements.value) {
                _measurements.value = nextMeasurements
                _weight.value = weightProjection(nextMeasurements)
                changed = true
            }
            val nextWater = water(_water.value)
            if (nextWater != _water.value) {
                _water.value = nextWater
                changed = true
            }
        }
        if (changed) writer.scheduleWrite(NutritionTable.MEASUREMENTS_AND_WATER)
    }

    fun updateGoals(transform: (NutritionGoals) -> NutritionGoals) =
        updateFlow(_goals, NutritionTable.GOALS, transform)

    fun updateSettings(transform: (NutritionSettings) -> NutritionSettings) =
        updateFlow(_settings, NutritionTable.SETTINGS, transform)

    fun updateMemory(transform: (List<MemoryEntry>) -> List<MemoryEntry>) =
        updateFlow(_memory, NutritionTable.MEMORY, transform)

    private fun <T> updateFlow(
        flow: MutableStateFlow<T>,
        table: NutritionTable,
        transform: (T) -> T
    ) {
        check(_ready.isCompleted) { "NutritionStore written before the initial load completed" }
        synchronized(updateLock) {
            val next = transform(flow.value)
            if (next == flow.value) return
            flow.value = next
        }
        writer.scheduleWrite(table)
    }

    internal fun adopt(snapshot: NutritionRestoreSnapshot) {
        check(_ready.isCompleted) { "NutritionStore adopted before the initial load completed" }
        synchronized(updateLock) {
            val sortedMeasurements = snapshot.measurements.sortedByLoggedAt { it.loggedAtIso }
            _meals.value = snapshot.meals
            mealsTracker.adopt(snapshot.meals)
            _mealItems.value = snapshot.mealItems
            mealItemsTracker.adopt(snapshot.mealItems)
            _water.value = snapshot.water
            waterTracker.adopt(snapshot.water)
            _measurements.value = sortedMeasurements
            measurementsTracker.adopt(sortedMeasurements)
            _weight.value = weightProjection(sortedMeasurements)
            _goals.value = snapshot.goals
            _settings.value = snapshot.settings
            _memory.value = snapshot.memory
            memoryTracker.adopt(snapshot.memory)
        }
    }

    /**
     * Replaces every diary table inside the caller's restore transaction, so the tables a
     * restore rewrites are named here and nowhere else. It opens no transaction of its own
     * (the whole restore is one) and never touches the read-model: [adopt] publishes that
     * after the commit, once the restore can no longer roll back.
     */
    internal suspend fun writeRowsIn(snapshot: NutritionRestoreSnapshot) {
        val n = dao
        n.deleteAllMeals()
        n.deleteAllMealItems()
        n.deleteAllWater()
        n.deleteAllMeasurements()
        n.deleteGoalsRow()
        n.deleteSettingsRow()
        n.deleteAllMemory()
        if (snapshot.meals.isNotEmpty()) n.upsertMeals(snapshot.meals)
        if (snapshot.mealItems.isNotEmpty()) n.upsertMealItems(snapshot.mealItems)
        if (snapshot.water.isNotEmpty()) n.upsertWater(snapshot.water)
        if (snapshot.measurements.isNotEmpty()) n.upsertMeasurements(snapshot.measurements)
        n.upsertGoalsRow(GoalsRow(goals = snapshot.goals))
        n.upsertSettingsRow(SettingsRow(settings = snapshot.settings))
        if (snapshot.memory.isNotEmpty()) n.upsertMemory(snapshot.memory)
    }

    override suspend fun flush() {
        awaitReady()
        writer.flush()
    }

    override suspend fun retryWrite() {
        writer.retryNow()
        writer.flush()
    }

    /** Defers debounced writes while a full-backup restore replaces the tables; see WriteScheduler. */
    override fun suspendWrites() = writer.suspendWrites()

    /** Releases [suspendWrites] and writes whatever was deferred. */
    override fun resumeWrites() = writer.resumeWrites()

    private suspend fun persist(table: NutritionTable): Boolean = try {
        when (table) {
            NutritionTable.MEALS -> mealsTracker.syncCommitted(_meals.value, ::transact)
            NutritionTable.MEAL_ITEMS -> mealItemsTracker.syncCommitted(
                _mealItems.value,
                ::transact,
            )

            // Meals before items: an item row has an FK to its parent meal, so both
            // diffs must land in the same transaction with the parent upsert first.
            NutritionTable.MEALS_AND_ITEMS -> {
                val meals = _meals.value
                val items = _mealItems.value
                transact {
                    mealsTracker.sync(meals)
                    mealItemsTracker.sync(items)
                }
                mealsTracker.adopt(meals)
                mealItemsTracker.adopt(items)
            }

            NutritionTable.WATER -> waterTracker.syncCommitted(_water.value, ::transact)
            NutritionTable.MEASUREMENTS -> measurementsTracker.syncCommitted(
                _measurements.value,
                ::transact
            )

            // Both tables in one transaction for the same reason as MEALS_AND_ITEMS:
            // a caller removing a corpus that spans them cannot leave one behind.
            NutritionTable.MEASUREMENTS_AND_WATER -> {
                val measurements = _measurements.value
                val water = _water.value
                transact {
                    measurementsTracker.sync(measurements)
                    waterTracker.sync(water)
                }
                measurementsTracker.adopt(measurements)
                waterTracker.adopt(water)
            }

            NutritionTable.GOALS -> transact { dao.upsertGoalsRow(GoalsRow(goals = _goals.value)) }
            NutritionTable.SETTINGS -> transact { dao.upsertSettingsRow(SettingsRow(settings = _settings.value)) }
            NutritionTable.MEMORY -> memoryTracker.syncCommitted(_memory.value, ::transact)
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "NutritionStore: failed to persist %s", table)
        false
    }

    private suspend fun transact(block: suspend () -> Unit) {
        faultInjector?.invoke()
        db.withWriteTransaction { block() }
    }

    private fun weightProjection(list: List<MeasurementEntry>): List<WeightEntry> =
        list.filter { it.metric == MetricKind.WEIGHT }.map { it.toWeightEntry() }
}
