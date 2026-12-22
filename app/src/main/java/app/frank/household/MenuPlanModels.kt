package app.frank.household

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Ignore
import androidx.room3.Index
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate

internal fun isDayKey(value: String): Boolean =
    value.length == 10 && runCatching { LocalDate.parse(value) }.isSuccess

@Serializable
enum class MealSlot {
    @SerialName("breakfast")
    BREAKFAST,

    @SerialName("lunch")
    LUNCH,

    @SerialName("dinner")
    DINNER,

    @SerialName("snack")
    SNACK,
}

val MenuSlotOrder: List<MealSlot> =
    listOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER, MealSlot.SNACK)

val MealSlot.mealType: String get() = name.lowercase()

@Serializable
enum class MenuPlanSlotStatus {
    @SerialName("planned")
    PLANNED,

    @SerialName("completed")
    COMPLETED,

    /** The planned meal was deliberately not eaten/made; it is not shopped for. */
    @SerialName("skipped")
    SKIPPED,
}

/**
 * One dish or product planned for a meal. The stable [id] is the identity: a slot
 * may hold several entries (ordered by [position]), and changing/moving/completing
 * an entry never rewrites another entry's diary link. [quantity] is the planned
 * eating amount: recipe servings for a recipe, or the amount in [unit] for a
 * product. Recipe shopping needs scale from [recipe.servings] by this quantity.
 *
 * The new fields keep defaults so backups written by older releases deserialize;
 * [BackupRestorer] fills blank ids and migrates legacy single-slot rows.
 */
@Serializable
@Entity(
    tableName = "menu_plan_slots",
    primaryKeys = ["id"],
    indices = [
        Index("date"),
        Index("date", "slot"),
        Index("recipeId"),
        Index("productId"),
    ],
    foreignKeys = [
        // SET NULL is the intended semantics: deleting a recipe/product leaves the
        // entry itself in place and only its reference dangles (the UI renders that
        // with the removed-item fallback). CASCADE would delete the row behind the
        // in-memory model's back.
        ForeignKey(
            entity = Recipe::class,
            parentColumns = ["id"],
            childColumns = ["recipeId"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = Product::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
)
data class MenuPlanSlot(
    val date: String,
    val slot: MealSlot,
    val recipeId: String? = null,
    val productId: String? = null,
    val quantity: Double = 1.0,
    val unit: String? = null,
    val status: MenuPlanSlotStatus = MenuPlanSlotStatus.PLANNED,
    val updatedAtIso: String,
    /** Stable entry id. Blank only for data decoded from older backups; the
     *  repository/restorer assigns one before it reaches the store. */
    val id: String = "",
    val position: Int = 0,
    val note: String? = null,
    val loggedMealId: String? = null,
    val completedAtIso: String? = null,
    /** Incremented when content/status changes an entry back to planned, so a
     *  fresh logging attempt gets a fresh diary source id. */
    val logSequence: Int = 0,
) {
    // Computed helpers, not columns: Room 3.1 maps non-constructor properties by
    // default, so explicitly ignore them.
    @Ignore
    val isCompleted: Boolean get() = status == MenuPlanSlotStatus.COMPLETED

    @Ignore
    val isSkipped: Boolean get() = status == MenuPlanSlotStatus.SKIPPED

    @Ignore
    val isPlanned: Boolean get() = status == MenuPlanSlotStatus.PLANNED
}
