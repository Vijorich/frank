package app.frank.nutrition

/**
 * Everything a full-backup restore replaces in the diary, already normalized for
 * insertion: meals and entries sorted by parsed instant, items of a missing meal dropped,
 * coach-memory text cleaned.
 *
 * The type exists so the diary owns its own restore shape: the backup module normalizes
 * the archive into this value, and [NutritionStore] is the only thing that knows which
 * tables it lands in.
 */
data class NutritionRestoreSnapshot(
    val meals: List<Meal>,
    val mealItems: List<MealItem>,
    val water: List<WaterEntry>,
    val measurements: List<MeasurementEntry>,
    val goals: NutritionGoals,
    val settings: NutritionSettings,
    val memory: List<MemoryEntry>,
)
