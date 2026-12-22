package app.frank.nutrition

import java.time.ZoneId
import java.util.UUID

internal class DayIndex(
    private val store: NutritionStore,
    private val zoneProvider: () -> ZoneId,
) {
    private var cachedMealsList: List<Meal>? = null
    private var cachedWaterList: List<WaterEntry>? = null
    private var cachedIndexZone: ZoneId? = null
    private var mealsByDate: Map<String, List<Meal>> = emptyMap()
    private var waterByDate: Map<String, List<WaterEntry>> = emptyMap()

    private fun rebuildIndexIfNeeded() {
        val mealsList = store.meals.value
        val waterList = store.water.value
        val z = zoneProvider()
        if (mealsList !== cachedMealsList || waterList !== cachedWaterList || z != cachedIndexZone) {
            // Meals bucket by the zone they were logged in (Meal.diaryDayKey), so a later
            // profile-zone change does not move history. The zone still belongs to the
            // cache key: legacy rows logged before the zoneId column carry no stamp and
            // must follow the current profile zone. Water is deliberately unaffected —
            // it keeps the current-zone behavior.
            mealsByDate = groupByDayKey(mealsList, z, zoneOf = { it.logZone(z) }) { it.loggedAtIso }
            waterByDate = groupByDayKey(waterList, z) { it.loggedAtIso }
            cachedMealsList = mealsList
            cachedWaterList = waterList
            cachedIndexZone = z
        }
    }

    /** The index is read from the diary (Main) and the coach tools (IO), so the
     *  rebuild and the map reads are guarded by one lock per [DayIndex] instance:
     *  a reader can never observe a half-rebuilt index (new meals list paired with
     *  a stale water map, or a torn map write). */
    @Synchronized
    fun mealsOn(date: String): List<Meal> {
        rebuildIndexIfNeeded()
        return mealsByDate[date].orEmpty()
    }

    @Synchronized
    fun waterOn(date: String): List<WaterEntry> {
        rebuildIndexIfNeeded()
        return waterByDate[date].orEmpty()
    }
}

internal class MealsOps(
    private val store: NutritionStore,
    private val dayIndex: DayIndex,
    private val zoneProvider: () -> ZoneId,
) {
    fun logMeal(
        fields: NutritionRepository.MealFields,
        loggedAtIso: String,
        idempotencyKey: String,
        sourceId: String? = null,
        autoKeyScope: String = "",
    ): NutritionRepository.LoggedMeal {
        // Repo-level bounds: the Compose editors and the coach tools already validate,
        // but every other caller (imports, plan ghosts, restore seams) reached the
        // tables unvalidated. Same limits the coach path enforces, so its behavior is
        // unchanged. mealType stays free-form on purpose: imports carry unknown types.
        val zone = zoneProvider()
        validateLoggedAt(loggedAtIso, zone)
        validateNutrients(
            calories = fields.calories,
            proteinG = fields.proteinG,
            carbsG = fields.carbsG,
            fatG = fields.fatG,
            fiberG = fields.fiberG,
            sugarG = fields.sugarG,
            caffeineMg = fields.caffeineMg,
            sodiumMg = fields.sodiumMg,
            saturatedFatG = fields.saturatedFatG,
            addedSugarG = fields.addedSugarG,
        )
        fields.items.forEach(::validateItem)
        val key = idempotencyKey.ifBlank {
            NutritionRepository.autoKey(
                fields,
                loggedAtIso,
                autoKeyScope
            )
        }
        val items = fields.items
        val totals = if (items.isEmpty()) {
            MealTotals(
                calories = fields.calories,
                proteinG = fields.proteinG,
                carbsG = fields.carbsG,
                fatG = fields.fatG,
                fiberG = fields.fiberG,
                sugarG = fields.sugarG,
                caffeineMg = fields.caffeineMg,
                sodiumMg = fields.sodiumMg,
                saturatedFatG = fields.saturatedFatG,
                addedSugarG = fields.addedSugarG,
            )
        } else {
            items.totals()
        }
        val description = fields.description.trim().ifBlank {
            items.joinToString(", ") { it.name }.ifBlank { "Meal" }
        }
        var deduplicated = false
        var result: Meal? = null
        var created = false
        // One read-model update and one debounced write for both tables: a reader can
        // never observe the meal without its items, and the persist commits them in one
        // transaction (no half-written mid-batch state).
        store.updateMealWithItems(
            meals = { list ->
                val existing = list.firstOrNull { it.idempotencyKey == key }
                    ?: sourceId?.let { sid -> list.firstOrNull { it.sourceId == sid || it.id == sid } }
                if (existing != null) {
                    deduplicated = true
                    result = existing
                    list
                } else {
                    val meal = Meal(
                        id = UUID.randomUUID().toString(),
                        description = description,
                        mealType = fields.mealType,
                        calories = totals.calories,
                        proteinG = totals.proteinG,
                        carbsG = totals.carbsG,
                        fatG = totals.fatG,
                        fiberG = totals.fiberG,
                        sugarG = totals.sugarG,
                        caffeineMg = totals.caffeineMg,
                        sodiumMg = totals.sodiumMg,
                        saturatedFatG = totals.saturatedFatG,
                        addedSugarG = totals.addedSugarG,
                        loggedAtIso = loggedAtIso,
                        notes = fields.notes,
                        idempotencyKey = key,
                        sourceId = sourceId,
                        // Pin the diary day to the zone the meal was logged in.
                        zoneId = zone.id,
                    )
                    result = meal
                    created = true
                    (list + meal).sortedByLoggedAt { it.loggedAtIso }
                }
            },
            items = { current ->
                if (!created) {
                    current
                } else if (items.isEmpty()) {
                    current
                } else {
                    val mealId = result?.id ?: error("store update failed")
                    current.filterNot { it.mealId == mealId } +
                        items.mapIndexed { index, input -> input.toEntity(mealId, index) }
                }
            },
        )
        return NutritionRepository.LoggedMeal(result ?: error("store update failed"), deduplicated)
    }

    /** Duplicates [meal] as a fresh diary entry at [loggedAtIso] in the diary zone,
     *  copying its item rows under the new meal id (all item fields and sortIndex)
     *  in the same single read-model update + one transaction seam as [logMeal].
     *  The parent nutrient fields are copied verbatim instead of being recomputed
     *  from the item sums: manual macro edits and coach updates can legitimately
     *  leave parent totals that differ from the rows, and a duplicate must reproduce
     *  the source row exactly. The source meal and its items stay untouched. */
    fun duplicateMeal(meal: Meal, loggedAtIso: String): Meal {
        val zone = zoneProvider()
        var copy: Meal? = null
        store.updateMealWithItems(
            meals = { list ->
                // Read the live row, not the row snapshot the menu captured: a coach
                // delete since then must fail cleanly rather than resurrect the meal,
                // and a concurrent edit must be the version the duplicate carries.
                val source = list.firstOrNull { it.id == meal.id }
                    ?: error("Meal ${meal.id} no longer exists")
                val next = Meal(
                    id = UUID.randomUUID().toString(),
                    description = source.description,
                    mealType = source.mealType,
                    calories = source.calories,
                    proteinG = source.proteinG,
                    carbsG = source.carbsG,
                    fatG = source.fatG,
                    fiberG = source.fiberG,
                    sugarG = source.sugarG,
                    caffeineMg = source.caffeineMg,
                    sodiumMg = source.sodiumMg,
                    saturatedFatG = source.saturatedFatG,
                    addedSugarG = source.addedSugarG,
                    loggedAtIso = loggedAtIso,
                    notes = source.notes,
                    idempotencyKey = manualEntryKey(),
                    // A duplicate is its own diary entry: never reuse the source's external
                    // source id, or a later import/plan retry could dedup onto the copy.
                    sourceId = null,
                    zoneId = zone.id,
                )
                validateMeal(next, zone)
                copy = next
                (list + next).sortedByLoggedAt { it.loggedAtIso }
            },
            items = { rows ->
                val copyId = copy?.id ?: error("Meal duplicate was not created")
                val sourceItems = rows.filter { it.mealId == meal.id }.sortedBy { it.sortIndex }
                sourceItems.forEach(::validateItem)
                rows + sourceItems.map { item ->
                    item.copy(id = UUID.randomUUID().toString(), mealId = copyId)
                }
            },
        )
        return copy ?: error("Meal duplicate was not created")
    }

    /** Replaces one meal's item list and rewrites the meal's totals from it, through
     *  the same single read-model update + one transaction seam [logMeal] uses. A
     *  reader (or a crash) can otherwise catch totals that describe items the table
     *  does not have yet, since nothing cascades a meal's totals back to its items. */
    fun replaceMealItems(
        mealId: String,
        items: List<MealItemInput>,
    ): Meal? {
        val current = store.meals.value.firstOrNull { it.id == mealId } ?: return null
        // Same repo-level bounds as logMeal: this seam is reached by the manual
        // editor and the coach tool, but the store must not depend on them.
        items.forEach(::validateItem)
        if (items.isEmpty()) {
            // Clearing the item list keeps the meal's manually entered totals.
            store.updateMealWithItems(
                meals = { list -> list },
                items = { rows -> rows.filterNot { it.mealId == mealId } },
            )
            return current
        }
        val totals = items.totals()
        val generated = items.joinToString(", ") { it.name }
        val description = if (current.description.isBlank() && generated.isNotBlank()) {
            generated
        } else {
            current.description
        }
        var updated: Meal? = null
        store.updateMealWithItems(
            meals = { list ->
                list.map { meal ->
                    if (meal.id == mealId) {
                        meal.copy(
                            description = description,
                            calories = totals.calories,
                            proteinG = totals.proteinG,
                            carbsG = totals.carbsG,
                            fatG = totals.fatG,
                            fiberG = totals.fiberG,
                            sugarG = totals.sugarG,
                            caffeineMg = totals.caffeineMg,
                            sodiumMg = totals.sodiumMg,
                            saturatedFatG = totals.saturatedFatG,
                            addedSugarG = totals.addedSugarG,
                        ).also { updated = it }
                    } else {
                        meal
                    }
                }
            },
            items = { rows ->
                rows.filterNot { it.mealId == mealId } +
                    items.mapIndexed { index, input -> input.toEntity(mealId, index) }
            },
        )
        return updated
    }

    private data class MealTotals(
        val calories: Double?,
        val proteinG: Double?,
        val carbsG: Double?,
        val fatG: Double?,
        val fiberG: Double?,
        val sugarG: Double?,
        val caffeineMg: Double?,
        val sodiumMg: Double?,
        val saturatedFatG: Double?,
        val addedSugarG: Double?,
    )

    private fun List<MealItemInput>.totals(): MealTotals = MealTotals(
        calories = sumOrNull { it.calories },
        proteinG = sumOrNull { it.proteinG },
        carbsG = sumOrNull { it.carbsG },
        fatG = sumOrNull { it.fatG },
        fiberG = sumOrNull { it.fiberG },
        sugarG = sumOrNull { it.sugarG },
        caffeineMg = sumOrNull { it.caffeineMg },
        sodiumMg = sumOrNull { it.sodiumMg },
        saturatedFatG = sumOrNull { it.saturatedFatG },
        addedSugarG = sumOrNull { it.addedSugarG },
    )

    private fun <T> List<T>.sumOrNull(selector: (T) -> Double?): Double? {
        val values = mapNotNull(selector)
        return if (values.isEmpty()) null else roundTo(values.sum(), 1)
    }

    private fun MealItemInput.toEntity(mealId: String, index: Int) = MealItem(
        id = UUID.randomUUID().toString(),
        mealId = mealId,
        name = name,
        normalizedName = name.lowercase(),
        quantity = quantity,
        unit = unit,
        grams = grams,
        calories = calories,
        proteinG = proteinG,
        carbsG = carbsG,
        fatG = fatG,
        fiberG = fiberG,
        sugarG = sugarG,
        caffeineMg = caffeineMg,
        sodiumMg = sodiumMg,
        saturatedFatG = saturatedFatG,
        addedSugarG = addedSugarG,
        source = source,
        sourceId = sourceId,
        sortIndex = index,
    )

    fun updateMeal(
        id: String,
        transform: (Meal) -> Meal,
    ): Meal? {
        val zone = zoneProvider()
        var updated: Meal? = null
        store.updateMeals { list ->
            val next =
                list.map { m ->
                    if (m.id == id) {
                        // Validate the RESULT, before the read-model moves: a transform
                        // that would store a NaN, a negative or an out-of-range number is
                        // rejected whole, exactly like the coach path's bounded fields.
                        val candidate = transform(m)
                        validateMeal(candidate, zone)
                        updated = candidate
                        candidate
                    } else m
                }
            next.sortedByLoggedAt { it.loggedAtIso }
        }
        return updated
    }

    fun deleteMeal(id: String): Boolean {
        var deleted = false
        store.updateMeals { list ->
            val next = list.filterNot { it.id == id }
            deleted = next.size != list.size
            next
        }
        if (deleted) {
            store.updateMealItems { rows -> rows.filterNot { it.mealId == id } }
        }
        return deleted
    }

    /** Re-inserts a deleted meal with its original id and timestamp (delete-undo).
     *  A no-op when the meal is already back — a double-undo must not duplicate.
     *  The whole row is restored, so the meal keeps its log-time [Meal.zoneId] and
     *  therefore its diary day. */
    fun restoreMeal(meal: Meal, items: List<MealItem> = emptyList()): Boolean {
        var restored = false
        store.updateMeals { list ->
            if (list.any { it.id == meal.id }) {
                list
            } else {
                restored = true
                (list + meal).sortedByLoggedAt { it.loggedAtIso }
            }
        }
        if (restored && items.isNotEmpty()) {
            store.updateMealItems { rows ->
                rows.filterNot { row -> items.any { it.id == row.id } } + items
            }
        }
        return restored
    }

    fun mealsOn(date: String): List<Meal> = dayIndex.mealsOn(date)

    fun clearMeals(): Int {
        var removed = 0
        store.updateMeals { list -> removed = list.size; emptyList() }
        store.updateMealItems { emptyList() }
        return removed
    }

    /** Every numeric nutrient is checked against its [NutrientBounds] ceiling here, so no
     *  caller can persist a NaN, a negative or an absurd value even when it skipped the
     *  coach path or the editors. `value in 0.0..max` already rejects NaN and the
     *  infinities (both compare false). */
    private fun validateNutrients(
        calories: Double?,
        proteinG: Double?,
        carbsG: Double?,
        fatG: Double?,
        fiberG: Double?,
        sugarG: Double?,
        caffeineMg: Double?,
        sodiumMg: Double?,
        saturatedFatG: Double?,
        addedSugarG: Double?,
    ) {
        NutrientBounds.require("calories", calories)
        NutrientBounds.require("protein_g", proteinG)
        NutrientBounds.require("carbs_g", carbsG)
        NutrientBounds.require("fat_g", fatG)
        NutrientBounds.require("fiber_g", fiberG)
        NutrientBounds.require("sugar_g", sugarG)
        NutrientBounds.require("caffeine_mg", caffeineMg)
        NutrientBounds.require("sodium_mg", sodiumMg)
        NutrientBounds.require("saturated_fat_g", saturatedFatG)
        NutrientBounds.require("added_sugar_g", addedSugarG)
    }

    private fun validateItem(item: MealItemInput) {
        // quantity is unit-relative; it is bounded like grams (see NutrientBounds).
        NutrientBounds.require("quantity", item.quantity)
        NutrientBounds.require("grams", item.grams)
        NutrientBounds.require("calories", item.calories)
        NutrientBounds.require("protein_g", item.proteinG)
        NutrientBounds.require("carbs_g", item.carbsG)
        NutrientBounds.require("fat_g", item.fatG)
        NutrientBounds.require("fiber_g", item.fiberG)
        NutrientBounds.require("sugar_g", item.sugarG)
        NutrientBounds.require("caffeine_mg", item.caffeineMg)
        NutrientBounds.require("sodium_mg", item.sodiumMg)
        NutrientBounds.require("saturated_fat_g", item.saturatedFatG)
        NutrientBounds.require("added_sugar_g", item.addedSugarG)
    }

    private fun validateItem(item: MealItem) = validateItem(
        MealItemInput(
            name = item.name,
            quantity = item.quantity,
            unit = item.unit,
            grams = item.grams,
            calories = item.calories,
            proteinG = item.proteinG,
            carbsG = item.carbsG,
            fatG = item.fatG,
            fiberG = item.fiberG,
            sugarG = item.sugarG,
            caffeineMg = item.caffeineMg,
            sodiumMg = item.sodiumMg,
            saturatedFatG = item.saturatedFatG,
            addedSugarG = item.addedSugarG,
            source = item.source,
            sourceId = item.sourceId,
        ),
    )

    private fun validateMeal(meal: Meal, zone: ZoneId) {
        validateLoggedAt(meal.loggedAtIso, zone)
        validateNutrients(
            calories = meal.calories,
            proteinG = meal.proteinG,
            carbsG = meal.carbsG,
            fatG = meal.fatG,
            fiberG = meal.fiberG,
            sugarG = meal.sugarG,
            caffeineMg = meal.caffeineMg,
            sodiumMg = meal.sodiumMg,
            saturatedFatG = meal.saturatedFatG,
            addedSugarG = meal.addedSugarG,
        )
    }

    /** The stored timestamp must be readable by every day-key reader; the message and
     *  reason wording come from the shared [parseLoggedAt] helpers. */
    private fun validateLoggedAt(raw: String, zone: ZoneId) {
        parseLoggedAt(raw, zone).onFailure { e ->
            val failure = (e as? LoggedAtException)?.failure
            throw IllegalArgumentException(
                "logged_at is invalid: " + (failure?.let(::loggedAtFailureReason) ?: e.message),
            )
        }
    }
}
