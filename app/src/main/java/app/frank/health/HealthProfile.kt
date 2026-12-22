package app.frank.health

import androidx.annotation.StringRes
import androidx.room3.Ignore
import app.frank.R
import app.frank.nutrition.NO_VALUE
import app.frank.nutrition.formatQuantity
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.Period
import java.util.Locale

enum class Sex { MALE, FEMALE, UNSPECIFIED }

/** Menstrual-cycle tracking is a women's feature: a male profile never sees it. */
fun Sex?.allowsCycleTracking(): Boolean = this != Sex.MALE

enum class ActivityLevel { SEDENTARY, LIGHTLY_ACTIVE, MODERATELY_ACTIVE, VERY_ACTIVE, EXTRA_ACTIVE }

enum class GoalDirection { LOSE, MAINTAIN, GAIN }

/** Eating pattern the coach should respect; null means "no restriction stated". */
enum class DietStyle { VEGETARIAN, VEGAN, PESCATARIAN, GLUTEN_FREE, LACTOSE_FREE }

@Serializable
data class HealthProfile(
    val name: String = "",
    val birthDateIso: String? = null,
    val heightCm: Float? = null,
    val sex: Sex? = null,
    val activityLevel: ActivityLevel? = null,
    val goalDirection: GoalDirection? = null,
    val dietStyle: DietStyle? = null,
    val allergies: List<String> = emptyList(),
    val diseases: List<String> = emptyList(),
    val likedFoods: List<String> = emptyList(),
    val dislikedFoods: List<String> = emptyList(),
) {
    // Computed helper, not a column: Room 3.1 maps non-constructor properties by
    // default, so explicitly ignore it.
    @Ignore
    val isEmpty: Boolean
        get() = name.isBlank() && birthDateIso == null && heightCm == null &&
            sex == null && activityLevel == null && goalDirection == null &&
            dietStyle == null && allergies.isEmpty() && diseases.isEmpty() &&
            likedFoods.isEmpty() && dislikedFoods.isEmpty()

    /** Age in whole years at [today] (the diary zone's current date). Null when no
     *  valid birth date is stored; implausible dates read as unset rather than
     *  poisoning Mifflin-St Jeor and the age-based tiers downstream. */
    fun ageAt(today: LocalDate): Int? {
        val birth = birthDate(birthDateIso) ?: return null
        if (birth >= today) return null
        return Period.between(birth, today).years.takeIf { it in 1..MAX_PLAUSIBLE_AGE }
    }
}

/** Parses a stored birth date; unparseable input reads as unset. */
fun birthDate(iso: String?): LocalDate? =
    iso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** One of the profile's free-text lists: its editor label, the field it reads
 *  and the copy that replaces it. [profileListFields] renders them in order, so
 *  one editor wiring serves all four. */
internal class ProfileListField(
    @StringRes val labelRes: Int,
    val select: (HealthProfile) -> List<String>,
    val update: (HealthProfile, List<String>) -> HealthProfile,
)

/** The profile lists in display order. */
internal val profileListFields: List<ProfileListField> = listOf(
    ProfileListField(
        R.string.profile_allergies,
        select = { it.allergies },
        update = { profile, items -> profile.copy(allergies = items) },
    ),
    ProfileListField(
        R.string.profile_diseases,
        select = { it.diseases },
        update = { profile, items -> profile.copy(diseases = items) },
    ),
    ProfileListField(
        R.string.profile_liked_foods,
        select = { it.likedFoods },
        update = { profile, items -> profile.copy(likedFoods = items) },
    ),
    ProfileListField(
        R.string.profile_disliked_foods,
        select = { it.dislikedFoods },
        update = { profile, items -> profile.copy(dislikedFoods = items) },
    ),
)

fun HealthProfile.withGoal(goal: GoalDirection?): HealthProfile = copy(goalDirection = goal)

fun bmiOf(heightCm: Float, weightKg: Float): Float =
    weightKg / ((heightCm / 100f) * (heightCm / 100f))

/** Input clamps: past this age Mifflin-St Jeor and the age-based protein/fiber
 *  tiers produce nonsense, and the name is injected into every composed coach
 *  prompt, so unbounded text bloats each request. */
const val MAX_PLAUSIBLE_AGE = 120
const val MAX_NAME_LENGTH = 60

/** Profile list bounds: enough for any real allergy/condition set, small enough to
 *  keep the composed PROFILE context block tight. Shared by the UI editor and the
 *  coach tool so one path cannot grow past the other. */
const val MAX_PROFILE_LIST = 50
const val MAX_PROFILE_ITEM = 100

/**
 * Display text for a one-or-two-decimal figure: profile values, paces and
 * ranges. Rounds to at most two places, drops trailing zeros and follows
 * [locale]'s separator. The default is [Locale.US] so text that is not UI copy
 * (coach prompts, tool results, field seeds parsed back with `.`) stays ASCII
 * and deterministic; composables pass `app.frank.ui.uiLocale()`.
 *
 * A non-finite value prints [NO_VALUE]: `NaN` and `Infinity` are not figures the
 * user can read.
 */
fun formatDecimal(v: Float, locale: Locale = Locale.US): String {
    if (!v.isFinite()) return NO_VALUE
    return formatQuantity(v.toDouble(), locale, decimals = 2)
}

/**
 * Machine-facing variant of [formatDecimal] for text a model or a parser reads: a
 * non-finite value keeps its explicit token (`NaN`, `Infinity`), because tool text must
 * say what it got. The "no value" placeholder is UI copy and must not leak into it.
 */
fun formatDecimalMachine(v: Float): String =
    if (!v.isFinite()) v.toString() else formatQuantity(v.toDouble(), Locale.US, decimals = 2)
