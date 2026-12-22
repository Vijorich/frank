package app.frank.nutrition

import app.frank.health.ActivityLevel
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.Sex
import java.time.LocalDate
import kotlin.math.round

/**
 * Science-based daily target suggestions.
 *
 * Equations and reference values:
 *  - BMR: Mifflin-St Jeor (best validated for the general population incl.
 *    obesity — Frankenfield et al., J Am Diet Assoc 2005).
 *  - TDEE: BMR x standard PAL multipliers (1.2/1.375/1.55/1.725/1.9).
 *  - Energy balance: 7700 kcal per kg of body weight change (Wishnofsky);
 *    the weekly pace the user picks maps directly to a daily calorie delta.
 *  - Protein: 1.2-1.6 g/kg total weight in obesity (Obesity Canada/AND),
 *    1.6-2.4 g/kg for lean people in a deficit (ISSN 2017, Helms 2014),
 *    +0.2 g/kg from age 65 (PROT-AGE).
 *  - Fat: 1.0 g/kg body weight (0.9 g/kg LBM in obesity), held inside the AMDR
 *    band of 20-35% of calories and never below max(0.8 g/kg of that basis,
 *    30 g) — lower intakes impair hormone synthesis and fat-soluble vitamin
 *    absorption.
 *  - Carbs: remainder of the calorie budget, floored at the 130 g RDA (IOM)
 *    for brain glucose demand. When the physiological minimums do not fit the
 *    calorie target, CALORIES ARE RAISED to the sum of minimums rather than
 *    silently breaking a macro floor.
 *  - Fiber: 14 g per 1000 kcal (IOM AI), floored at the age/sex AI (38/30 g
 *    men under/over 51, 25/21 g women).
 *  - Sugar limit: WHO <10% of target calories.
 *  - Sodium limit: 2300 mg ceiling (DGA 2020/AHA actionable limit).
 *  - Caffeine limit: 6 mg/kg capped at EFSA's 400 mg.
 */
/** [GoalSuggestions.calculateDetailed] result: the goals plus what the calorie
 *  number can and cannot reflect, so the UI can explain a pace the physiology
 *  overrides instead of silently ignoring it. */
data class GoalSuggestion(
    val goals: NutritionGoals,

    /** Non-null when the physiological calorie floor (the sex floor or the sum
     *  of protein/fat/carb minimums) holds the target above what the requested
     *  weekly pace implies — a more aggressive pace cannot change the goal. */
    val calorieFloorKcal: Double?,

    /** The weekly weight change the final calorie target actually supports
     *  (null when the goal is not a weight goal). */
    val effectiveWeeklyChangeKg: Double?,

    /** The energy-expenditure basis the calorie math actually used: null means
     *  the plain formula; otherwise the value plus which measured sources
     *  moved it off the formula ([TdeeMethod]). */
    val tdeeKcal: Double? = null,
    val tdeeMethod: TdeeMethod? = null,
)

enum class GoalSuggestionInput { WEIGHT, HEIGHT, AGE, SEX, ACTIVITY }

object GoalSuggestions {

    /** Screens for "count macros against total weight" obesity medicine. */
    private const val ADIPOSITY_BF_THRESHOLD_PCT = 30.0
    private const val ADIPOSITY_BMI_THRESHOLD = 30.0
    private const val PROTEIN_ELDERLY_AGE = 65
    private const val FIBER_OLDER_AGE = 51

    private const val CALORIE_FLOOR_FEMALE = 1200.0
    private const val CALORIE_FLOOR_MALE = 1500.0

    private const val PROTEIN_MIN_G = 50.0
    private const val PROTEIN_MAX_PER_KG = 2.5
    private const val PROTEIN_RESULT_MAX_G = 300.0

    private const val FAT_ABSOLUTE_MIN_G = 30.0
    private const val FAT_MIN_PER_KG = 0.8
    private const val FAT_TARGET_PER_KG_WEIGHT = 1.0
    private const val FAT_TARGET_PER_KG_LBM = 0.9
    private const val FAT_MIN_CALORIE_SHARE = 0.20
    private const val FAT_MAX_CALORIE_SHARE = 0.35

    private const val CARBS_MIN_G = 130.0

    private const val SUGAR_CALORIE_SHARE = 0.10
    private const val SUGAR_MIN_G = 25.0
    private const val SUGAR_MAX_G = 125.0

    private const val SODIUM_LIMIT_MG = 2300.0

    private const val CAFFEINE_MG_PER_KG = 6.0
    private const val CAFFEINE_MAX_MG = 400.0

    private const val WATER_ML_PER_KCAL = 1.0
    private const val WATER_MIN_ML = 1500.0
    private const val WATER_MAX_ML = 5000.0

    /** Inputs a personalized suggestion needs. Missing ones are reported by name
     *  instead of being replaced with an invented default. */
    fun missingInputs(
        profile: HealthProfile,
        currentWeightKg: Float?,
        today: LocalDate,
    ): List<GoalSuggestionInput> = buildList {
        if (currentWeightKg == null) add(GoalSuggestionInput.WEIGHT)
        if (profile.heightCm == null) add(GoalSuggestionInput.HEIGHT)
        if (profile.ageAt(today) == null) add(GoalSuggestionInput.AGE)
        if (profile.sex == null || profile.sex == Sex.UNSPECIFIED) add(GoalSuggestionInput.SEX)
        if (profile.activityLevel == null) add(GoalSuggestionInput.ACTIVITY)
    }

    /** Body fat in percent (the measurement store keeps permille). */
    private fun bodyFatPercent(permille: Double?): Double? =
        permille?.takeIf { it.isFinite() && it > 0.0 }?.div(10.0)

    fun calculate(
        profile: HealthProfile,
        currentWeightKg: Float?,
        today: LocalDate,
        targetWeightKg: Float? = null,
        weeklyWeightChangeKg: Double? = null,
        bodyFatPermille: Double? = null,
        expenditure: ExpenditureInput? = null,
    ): NutritionGoals = calculateDetailed(
        profile, currentWeightKg, today, targetWeightKg, weeklyWeightChangeKg, bodyFatPermille,
        expenditure,
    ).goals

    fun calculateDetailed(
        profile: HealthProfile,
        currentWeightKg: Float?,
        today: LocalDate,
        targetWeightKg: Float? = null,
        weeklyWeightChangeKg: Double? = null,
        bodyFatPermille: Double? = null,
        expenditure: ExpenditureInput? = null,
    ): GoalSuggestion {
        if (missingInputs(profile, currentWeightKg, today).isNotEmpty()) {
            return GoalSuggestion(NutritionGoals(), null, null)
        }
        val w = currentWeightKg ?: return GoalSuggestion(NutritionGoals(), null, null)
        val h = profile.heightCm ?: return GoalSuggestion(NutritionGoals(), null, null)
        val age = profile.ageAt(today) ?: return GoalSuggestion(NutritionGoals(), null, null)
        val weight = w.toDouble()
        val height = h.toDouble()
        val bfPct = bodyFatPercent(bodyFatPermille)
        val lbm = bfPct?.let { weight * (1.0 - it / 100.0) }
        val bmi = weight / ((height / 100.0) * (height / 100.0))

        // 1+2. TDEE — the shared formula prior (BMR × PAL) blended with
        //    whatever measured sources (adaptive weight-trend, wearable totals)
        //    the caller could produce. Without measurements the blend IS the formula.
        val blended = EnergyExpenditure.blend(
            formulaTdee(profile, w, today),
            expenditure ?: ExpenditureInput(),
        )
        val tdee = blended?.blendedKcal ?: return GoalSuggestion(NutritionGoals(), null, null)

        // 3. Calorie delta from the weekly pace (7700 kcal/kg; minors capped).
        val pace = weeklyWeightChangeKg ?: when (profile.goalDirection) {
            GoalDirection.LOSE, GoalDirection.GAIN ->
                WeightPace.defaultWeeklyChange(profile.goalDirection)

            else -> 0.0
        }
        val maxPace = WeightPace.maxWeeklyKg(age).toDouble()
        val boundedPace = pace.coerceIn(-maxPace, maxPace)
        val targetCaloriesRaw = tdee + WeightPace.calorieDeltaPerDay(boundedPace)

        // 4. Protein — basis and multipliers per goal/adiposity/age.
        val highAdiposity = isHighAdiposity(bfPct, bmi)
        val protein = proteinTarget(profile.goalDirection, age, weight, highAdiposity)

        // 5. Fat — gram-per-kg target held inside the AMDR band and above the
        //    hormonal-health floor, both on the same mass basis.
        val fatFromLbm = lbm != null && highAdiposity
        val fatBasis = if (fatFromLbm) lbm else weight
        val fat = fatTarget(targetCaloriesRaw, fatBasis, fatFromLbm)

        // 6. Calories: never below the sex floor, never below the sum of
        //    physiological macro minimums (floors win over the round number).
        val sexFloor = when (profile.sex) {
            Sex.MALE -> CALORIE_FLOOR_MALE
            else -> CALORIE_FLOOR_FEMALE
        }
        val macroMinimumKcal = protein * 4 + fat * 9 + CARBS_MIN_G * 4
        val calories = maxOf(targetCaloriesRaw, sexFloor, macroMinimumKcal)

        // 7. Carbs: remainder, at least the 130 g RDA by construction.
        val carbs = ((calories - protein * 4 - fat * 9) / 4.0).coerceAtLeast(CARBS_MIN_G)

        // 8. Fiber: 14 g/1000 kcal with the IOM age/sex AI as the floor.
        val fiber = fiberTarget(calories, age, profile.sex)

        // 9. Sugar (WHO <10% of calories), sodium ceiling, caffeine (EFSA).
        val sugar = (calories * SUGAR_CALORIE_SHARE / 4.0).coerceIn(SUGAR_MIN_G, SUGAR_MAX_G)
        val caffeine = (weight * CAFFEINE_MG_PER_KG).coerceIn(100.0, CAFFEINE_MAX_MG)

        // 10. Water.
        val water = (calories * WATER_ML_PER_KCAL).coerceIn(WATER_MIN_ML, WATER_MAX_ML)

        val targetWeightG =
            if (profile.goalDirection == GoalDirection.LOSE || profile.goalDirection == GoalDirection.GAIN) {
                targetWeightKg?.toDouble()?.let { it * GRAMS_PER_KG }
            } else null

        val isWeightGoal =
            profile.goalDirection == GoalDirection.LOSE || profile.goalDirection == GoalDirection.GAIN
        // The floor diagnostics say what the calorie number can deliver: when the
        // physiological minimums win, a more aggressive pace changes nothing and
        // the calories actually support a milder weekly change than requested.
        val calorieFloorKcal =
            if (targetCaloriesRaw < calories - 0.5) roundTo(calories, 0) else null
        val effectiveWeeklyChangeKg = if (isWeightGoal) {
            roundTo((calories - tdee) * 7.0 / WeightPace.KCAL_PER_KG_PER_WEEK, 3)
        } else null

        return GoalSuggestion(
            goals = NutritionGoals(
                dailyCalories = roundTo(calories, 0),
                dailyProteinG = roundTo(protein, 0),
                dailyCarbsG = roundTo(carbs, 0),
                dailyFatG = roundTo(fat, 0),
                dailyFiberG = roundTo(fiber, 0),
                dailySugarG = roundTo(sugar, 0),
                dailyCaffeineMg = roundTo(caffeine, 0),
                dailySodiumMg = roundTo(SODIUM_LIMIT_MG, 0),
                dailyWaterMl = round(water).toInt(),
                targetWeightG = targetWeightG?.let { round(it) },
                weeklyWeightChangeKg = if (isWeightGoal) {
                    roundTo(boundedPace, 3)
                } else null,
            ),
            calorieFloorKcal = calorieFloorKcal,
            effectiveWeeklyChangeKg = effectiveWeeklyChangeKg,
            tdeeKcal = blended.blendedKcal.let { roundTo(it, 0) },
            tdeeMethod = blended.method,
        )
    }

    /** The formula expenditure (BMR × PAL) on its own — the weak prior the
     *  blend starts from, shared with the get_energy_expenditure tool so the
     *  tool and the goal math can never disagree about the formula. */
    fun formulaTdee(
        profile: HealthProfile,
        currentWeightKg: Float?,
        today: LocalDate,
    ): Double? {
        if (missingInputs(profile, currentWeightKg, today).isNotEmpty()) return null
        val weight = currentWeightKg?.takeIf { it > 0f }?.toDouble() ?: return null
        val height = profile.heightCm?.takeIf { it > 0.0 }?.toDouble() ?: return null
        val age = profile.ageAt(today) ?: return null
        val activity = profile.activityLevel ?: return null
        val bmr = mifflinStJeor(weight, height, age, profile.sex)
        return bmr * activityFactor(activity)
    }

    fun countSet(goals: NutritionGoals): Int {
        var n = 0
        if (goals.dailyCalories != null) n++
        if (goals.dailyProteinG != null) n++
        if (goals.dailyCarbsG != null) n++
        if (goals.dailyFatG != null) n++
        if (goals.dailyWaterMl != null) n++
        return n
    }

    private fun mifflinStJeor(weightKg: Double, heightCm: Double, age: Int, sex: Sex?): Double =
        10.0 * weightKg + 6.25 * heightCm - 5.0 * age + when (sex) {
            Sex.MALE -> 5.0
            Sex.FEMALE -> -161.0
            else -> -78.0
        }

    private fun activityFactor(level: ActivityLevel): Double = when (level) {
        ActivityLevel.SEDENTARY -> 1.2
        ActivityLevel.LIGHTLY_ACTIVE -> 1.375
        ActivityLevel.MODERATELY_ACTIVE -> 1.55
        ActivityLevel.VERY_ACTIVE -> 1.725
        ActivityLevel.EXTRA_ACTIVE -> 1.9
    }

    /** Clinical adiposity screen: measured body fat >= 30%, or BMI >= 30 when
     *  no measurement exists (self-reported body fat is too noisy below that). */
    private fun isHighAdiposity(bfPct: Double?, bmi: Double): Boolean =
        bfPct?.let { it >= ADIPOSITY_BF_THRESHOLD_PCT } ?: (bmi >= ADIPOSITY_BMI_THRESHOLD)

    private fun proteinTarget(
        goalDirection: GoalDirection?,
        age: Int,
        weight: Double,
        highAdiposity: Boolean,
    ): Double {
        val elderlyBonus = if (age >= PROTEIN_ELDERLY_AGE) 0.2 else 0.0
        val multiplierBase = when (goalDirection) {
            GoalDirection.LOSE -> if (highAdiposity) 1.4 else 1.8
            GoalDirection.GAIN -> 1.8
            else -> 1.4
        }
        val multiplier = multiplierBase + elderlyBonus
        return (weight * multiplier.coerceAtMost(PROTEIN_MAX_PER_KG))
            .coerceIn(PROTEIN_MIN_G, PROTEIN_RESULT_MAX_G)
    }

    /** [basisKg] is the mass the gram-per-kg figures are expressed on, and
     *  [fromLbm] says whether it is lean mass (obesity) or total body weight. */
    private fun fatTarget(calories: Double, basisKg: Double, fromLbm: Boolean): Double {
        val perKg = if (fromLbm) FAT_TARGET_PER_KG_LBM else FAT_TARGET_PER_KG_WEIGHT
        val floor = maxOf(
            FAT_MIN_PER_KG * basisKg,
            FAT_ABSOLUTE_MIN_G,
            calories * FAT_MIN_CALORIE_SHARE / 9.0,
        )
        // The floor wins over the 35% ceiling on very low budgets: hormones and
        // vitamin absorption are not negotiable, calories get raised instead.
        val cap = maxOf(floor, calories * FAT_MAX_CALORIE_SHARE / 9.0)
        return (perKg * basisKg).coerceIn(floor, cap)
    }

    private fun fiberTarget(calories: Double, age: Int, sex: Sex?): Double {
        val ai = when (sex) {
            Sex.MALE -> if (age >= FIBER_OLDER_AGE) 30.0 else 38.0
            else -> if (age >= FIBER_OLDER_AGE) 21.0 else 25.0
        }
        return (calories / 1000.0 * 14.0).coerceIn(ai, 60.0)
    }
}
