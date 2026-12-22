package app.frank.planning

import app.frank.household.HouseholdActor
import app.frank.household.HouseholdRepository
import app.frank.household.MenuPlanSlot
import app.frank.household.PlanMealLogRequest
import app.frank.household.PlanMealLogResult
import app.frank.household.mealType
import app.frank.household.recipeMacrosFor
import app.frank.nutrition.NutritionRepository

/**
 * The one application-level orchestration between a planned entry and the diary.
 * Both UI surfaces (plan screen, diary ghost rows) and the coach tool reach it
 * through [logSlot]; it owns serving scaling, diary source
 * identity, dedupe handling and failure compensation.
 */
class PlanMealService(
    private val householdRepo: HouseholdRepository,
    private val nutritionRepo: NutritionRepository,
) {
    /** Fresh diary source id per entry + log attempt: editing/reopening increments
     *  the entry's logSequence, so changed food is never mistaken for an old meal. */
    fun sourceIdFor(slot: MenuPlanSlot): String =
        "menuplan:${slot.id}:${slot.logSequence}"

    fun logSlot(request: PlanMealLogRequest): PlanMealLogResult {
        val before = householdRepo.planEntryById(request.slotId)
            ?: throw IllegalArgumentException("No planned meal found: ${request.slotId}.")
        require(!before.isCompleted) { "Planned meal is already completed: ${before.id}." }
        require(!before.isSkipped) { "Skipped planned meal cannot be logged: ${before.id}." }
        require(request.portions in 1..MAX_PORTIONS) {
            "portions must be between 1 and $MAX_PORTIONS: ${request.portions}"
        }

        val title = householdRepo.planSlotTitle(before)
        val mealType = before.slot.mealType
        val recipe = before.recipeId?.let { householdRepo.recipeById(it) }
        val macros = recipeMacrosFor(recipe, request.portions)
        val supplied = request.productNutrition
        val description = request.description?.trim()?.ifEmpty { null }
            ?: if (recipe != null && request.portions > 1) {
                "${recipe.title} (${request.portions} servings)"
            } else {
                title
            }
        val fields = NutritionRepository.MealFields(
            description = description,
            mealType = mealType,
            calories = if (recipe != null) macros.calories else supplied?.calories,
            proteinG = if (recipe != null) macros.proteinG else supplied?.proteinG,
            carbsG = if (recipe != null) macros.carbsG else supplied?.carbsG,
            fatG = if (recipe != null) macros.fatG else supplied?.fatG,
            fiberG = if (recipe != null) macros.fiberG else supplied?.fiberG,
            sugarG = if (recipe != null) macros.sugarG else supplied?.sugarG,
            caffeineMg = null,
            sodiumMg = if (recipe != null) macros.sodiumMg else supplied?.sodiumMg,
            notes = request.note,
        )
        val sourceId = sourceIdFor(before)
        val logged = nutritionRepo.logMeal(
            fields,
            request.atIso,
            // One stable key per entry + attempt: a retry of this action dedupes,
            // while a reopened/edited attempt carries a fresh key and source id.
            idempotencyKey = sourceId,
            sourceId = sourceId,
        )
        val completed = try {
            householdRepo.completePlanSlotById(
                id = before.id,
                loggedMealId = logged.meal.id,
                actor = request.actor,
                reason = request.reason,
                atIso = request.atIso,
            ) ?: throw IllegalStateException("Plan entry disappeared while logging: ${before.id}")
        } catch (e: Throwable) {
            if (!logged.deduplicated) {
                try {
                    nutritionRepo.deleteMeal(logged.meal.id)
                } catch (_: Throwable) {
                    // The original failure below is the actionable error.
                }
            }
            throw e
        }
        return PlanMealLogResult(
            before = before,
            completed = completed,
            mealId = logged.meal.id,
            mealCreated = !logged.deduplicated,
            deduplicated = logged.deduplicated,
        )
    }

    private companion object {
        const val MAX_PORTIONS = 100
    }
}
