package app.frank.household

/** One diary entry written for a planned slot: the household layer stays free of
 *  nutrition types, AppGraph's PlanMealService adapts this to the diary repository. */
data class PlanMeal(
    val description: String,
    val mealType: String,
    val calories: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    val sodiumMg: Double? = null,
)

/** Input for the single plan -> diary write path. [productNutrition] is supplied
 *  only for product entries whose caller knows the nutrition; recipe entries derive
 *  their scaled macros from the recipe itself. */
data class PlanMealLogRequest(
    val slotId: String,
    val description: String? = null,
    val portions: Int = 1,
    val note: String? = null,
    val productNutrition: PlanMeal? = null,
    val actor: HouseholdActor = HouseholdActor.USER,
    val reason: String? = null,
    val atIso: String,
)

data class PlanMealLogResult(
    val before: MenuPlanSlot,
    val completed: MenuPlanSlot,
    val mealId: String,
    val mealCreated: Boolean,
    val deduplicated: Boolean,
)

/** The single household -> diary write seam. Production wires it to the shared
 *  PlanMealService; tests record requests or provide their own seam. */
fun interface PlanMealLogger {
    fun log(request: PlanMealLogRequest): PlanMealLogResult

    companion object {
        /** Executor default so tests can omit the seam; production wires the
         *  service in AppGraph. A missing wire fails loudly, never silently. */
        val Unwired: PlanMealLogger = PlanMealLogger {
            throw IllegalStateException("log_menu_slot is not wired: missing PlanMealLogger")
        }
    }
}
