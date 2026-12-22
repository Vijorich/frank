package app.frank.nutrition

import app.frank.health.Sex
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class Zone(val low: Double, val high: Double)

enum class ZoneStatus { BELOW, IN, ABOVE, FAR_ABOVE }

enum class ZoneReadout { BMI, WHTR, WHR, BODY_FAT, VISCERAL, SLEEP }

data class ZoneStrip(
    val readout: ZoneReadout,
    val axisMin: Double,
    val axisMax: Double,
    val zone: Zone,
    val current: Double,
    val status: ZoneStatus,
    val indexValue: Double?,
    val fatBand: BodyIndexes.FatBand? = null,
)

object BodyIndexes {

    const val WHTR_TARGET_LOW = 0.4
    const val WHTR_TARGET_HIGH = 0.5
    const val WHTR_WELL_ABOVE = 0.6

    const val WHR_MAX_MALE = 0.90
    const val WHR_MAX_FEMALE = 0.85

    const val BMI_NORMAL_LOW = 18.5
    const val BMI_NORMAL_HIGH = 24.9

    enum class FatBand { ESSENTIAL_FAT, ATHLETES, FITNESS, ACCEPTABLE, OBESITY }

    enum class FrameType { ASTHENIC, NORMOSTHENIC, HYPERSTHENIC }

    const val FRAME_MALE_SMALL_MM = 175.0
    const val FRAME_MALE_LARGE_MM = 200.0
    const val FRAME_FEMALE_SMALL_MM = 155.0
    const val FRAME_FEMALE_LARGE_MM = 175.0

    private const val FAT_ESSENTIAL_START_M = 60.0
    private const val FAT_FITNESS_START_M = 140.0
    private const val FAT_AVERAGE_START_M = 180.0
    private const val FAT_HIGH_START_M = 250.0
    private const val FAT_ESSENTIAL_START_F = 140.0
    private const val FAT_FITNESS_START_F = 210.0
    private const val FAT_AVERAGE_START_F = 250.0
    private const val FAT_HIGH_START_F = 320.0

    fun whtr(waistMm: Double?, heightMm: Double?): Double? {
        if (waistMm == null || heightMm == null) return null
        if (waistMm <= 0.0 || heightMm <= 0.0) return null
        return (waistMm / heightMm).takeIf { it.isFinite() }
    }

    fun whtrBand(ratio: Double?): WhtrBand? = when {
        ratio == null || !ratio.isFinite() -> null
        ratio < WHTR_TARGET_LOW -> WhtrBand.BELOW_TARGET
        ratio < WHTR_TARGET_HIGH -> WhtrBand.TARGET
        ratio < WHTR_WELL_ABOVE -> WhtrBand.ABOVE_TARGET
        else -> WhtrBand.WELL_ABOVE
    }

    enum class WhtrBand { BELOW_TARGET, TARGET, ABOVE_TARGET, WELL_ABOVE }

    fun whtrStatus(ratio: Double?): ZoneStatus? = when (whtrBand(ratio)) {
        WhtrBand.BELOW_TARGET -> ZoneStatus.BELOW
        WhtrBand.TARGET -> ZoneStatus.IN
        WhtrBand.ABOVE_TARGET -> ZoneStatus.ABOVE
        WhtrBand.WELL_ABOVE -> ZoneStatus.FAR_ABOVE
        null -> null
    }

    fun whr(waistMm: Double?, hipMm: Double?): Double? {
        if (waistMm == null || hipMm == null) return null
        if (waistMm <= 0.0 || hipMm <= 0.0) return null
        return (waistMm / hipMm).takeIf { it.isFinite() }
    }

    fun whrThreshold(sex: Sex?): Double? = when (sex) {
        Sex.MALE -> WHR_MAX_MALE
        Sex.FEMALE -> WHR_MAX_FEMALE
        else -> null
    }

    fun whrStatus(ratio: Double?, sex: Sex?): ZoneStatus? {
        val max = whrThreshold(sex) ?: return null
        if (ratio == null || !ratio.isFinite()) return null
        return if (ratio < max) ZoneStatus.IN else ZoneStatus.ABOVE
    }

    fun hipZone(waistMm: Double?, sex: Sex?, axisMaxMm: Double): Zone? {
        val threshold = whrThreshold(sex) ?: return null
        val waist = waistMm?.takeIf { it > 0.0 && it.isFinite() } ?: return null
        val low = waist / threshold
        if (!low.isFinite() || low > axisMaxMm) return null
        return Zone(low, axisMaxMm)
    }

    fun bodyFatBand(permille: Double?, sex: Sex?): FatBand? {
        val value = permille?.takeIf { it.isFinite() } ?: return null
        return when (sex) {
            Sex.MALE -> when {
                value < FAT_ESSENTIAL_START_M -> FatBand.ESSENTIAL_FAT
                value < FAT_FITNESS_START_M -> FatBand.ATHLETES
                value < FAT_AVERAGE_START_M -> FatBand.FITNESS
                value < FAT_HIGH_START_M -> FatBand.ACCEPTABLE
                else -> FatBand.OBESITY
            }

            Sex.FEMALE -> when {
                value < FAT_ESSENTIAL_START_F -> FatBand.ESSENTIAL_FAT
                value < FAT_FITNESS_START_F -> FatBand.ATHLETES
                value < FAT_AVERAGE_START_F -> FatBand.FITNESS
                value < FAT_HIGH_START_F -> FatBand.ACCEPTABLE
                else -> FatBand.OBESITY
            }

            else -> null
        }
    }

    fun bodyFatZone(sex: Sex?, axisMinPermille: Double): Zone? {
        val high = when (sex) {
            Sex.MALE -> FAT_HIGH_START_M
            Sex.FEMALE -> FAT_HIGH_START_F
            else -> return null
        }
        return Zone(axisMinPermille, high)
    }

    fun frameType(wristMm: Double?, sex: Sex?): FrameType? {
        val value = wristMm?.takeIf { it.isFinite() } ?: return null
        val (small, large) = when (sex) {
            Sex.MALE -> FRAME_MALE_SMALL_MM to FRAME_MALE_LARGE_MM
            Sex.FEMALE -> FRAME_FEMALE_SMALL_MM to FRAME_FEMALE_LARGE_MM
            else -> return null
        }
        return when {
            value < small -> FrameType.ASTHENIC
            value <= large -> FrameType.NORMOSTHENIC
            else -> FrameType.HYPERSTHENIC
        }
    }

    /** Smart-scale visceral-fat level bands (1–59 vendor scale; 1–9 is the typical
     *  healthy band, 10–14 elevated, 15+ high — the exact threshold varies by
     *  vendor, so the trend matters more than the absolute). */
    const val VISCERAL_HEALTHY_MAX = 9.0
    const val VISCERAL_ELEVATED_MAX = 14.0

    /** Adults need 7 h or more regularly (AASM/SRS 2015 consensus). */
    const val SLEEP_NORMAL_LOW_MINUTES = 420.0

    /** The risk curve is U-shaped: it rises again above 9 h (JACC 2019). */
    const val SLEEP_NORMAL_HIGH_MINUTES = 540.0

    enum class VisceralBand { HEALTHY, ELEVATED, HIGH }

    fun visceralBand(level: Double?): VisceralBand? = when {
        level == null || !level.isFinite() -> null
        level <= VISCERAL_HEALTHY_MAX -> VisceralBand.HEALTHY
        level <= VISCERAL_ELEVATED_MAX -> VisceralBand.ELEVATED
        else -> VisceralBand.HIGH
    }

    /** Cardiorespiratory fitness categories for absolute VO2 max
     *  (ml/kg/min), ACSM's Guidelines for Exercise Testing and Prescription
     *  age/sex tables. Age clamps into the 20–29 / 30–39 / 40–49 / 50–59 / 60+
     *  bands (unknown age falls back to 30, the goal-math default); UNSPECIFIED
     *  sex has no table. */
    enum class Vo2Band { POOR, FAIR, GOOD, EXCELLENT, SUPERIOR }

    private val VO2_MALE = listOf(
        // poor-below, fair-below, good-below, excellent-below per age band
        listOf(33.0, 36.5, 42.5, 47.5), // 20-29
        listOf(31.5, 35.5, 41.0, 45.0), // 30-39
        listOf(30.2, 33.6, 39.0, 43.8), // 40-49
        listOf(28.2, 31.4, 35.5, 39.0), // 50-59
        listOf(25.0, 28.3, 32.5, 35.5), // 60+
    )

    private val VO2_FEMALE = listOf(
        listOf(27.0, 31.0, 37.0, 41.5), // 20-29
        listOf(25.0, 28.9, 33.9, 38.0), // 30-39
        listOf(23.0, 26.1, 31.1, 34.6), // 40-49
        listOf(21.0, 24.4, 28.4, 32.3), // 50-59
        listOf(18.5, 21.6, 25.5, 28.3), // 60+
    )

    fun vo2Band(vo2MlKgMin: Double?, sex: Sex?, age: Int?): Vo2Band? {
        val value = vo2MlKgMin?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        val table = when (sex) {
            Sex.MALE -> VO2_MALE
            Sex.FEMALE -> VO2_FEMALE
            else -> return null
        }
        val a = age ?: 30
        val band = when {
            a < 30 -> 0
            a < 40 -> 1
            a < 50 -> 2
            a < 60 -> 3
            else -> 4
        }
        val bounds = table[band]
        return when {
            value < bounds[0] -> Vo2Band.POOR
            value < bounds[1] -> Vo2Band.FAIR
            value < bounds[2] -> Vo2Band.GOOD
            value < bounds[3] -> Vo2Band.EXCELLENT
            else -> Vo2Band.SUPERIOR
        }
    }

    /** Relative Fat Mass (Woolcott & Bergman 2018, validated against DXA,
     *  outperforms BMI as a fatness screen): 64 − 20 × height/waist for men,
     *  76 − 20 × height/waist for women. Inputs in the same length unit;
     *  implausible outputs (outside 2–70%) are dropped, like the Navy gate. */
    fun rfmPercent(heightMm: Double?, waistMm: Double?, sex: Sex?): Double? {
        if (heightMm == null || waistMm == null || sex == null) return null
        if (sex != Sex.MALE && sex != Sex.FEMALE) return null
        if (heightMm <= 0.0 || waistMm <= 0.0) return null
        val base = if (sex == Sex.MALE) 64.0 else 76.0
        return (base - 20.0 * (heightMm / waistMm))
            .takeIf { it.isFinite() && it in 2.0..70.0 }
    }

    /** US Navy circumference method (Hodgdon & Beckett 1984, ±3–4% vs
     *  hydrostatic weighing) in centimetres. Men need neck + waist; women need
     *  neck + waist + hip. Returns body fat percent. */
    fun navyBodyFatPercent(
        sex: Sex?,
        heightMm: Double?,
        neckMm: Double?,
        waistMm: Double?,
        hipMm: Double?,
    ): Double? {
        if (sex == null || heightMm == null || neckMm == null || waistMm == null) return null
        if (heightMm <= 0.0 || neckMm <= 0.0 || waistMm <= 0.0) return null
        val heightCm = heightMm / 10.0
        val neckCm = neckMm / 10.0
        val waistCm = waistMm / 10.0
        val pct = when (sex) {
            Sex.MALE -> {
                val diff = waistCm - neckCm
                if (diff <= 0.0) return null
                495.0 / (1.0324 - 0.19077 * log10(diff) + 0.15456 * log10(heightCm)) - 450.0
            }

            Sex.FEMALE -> {
                val hipCm = hipMm?.takeIf { it > 0.0 }?.div(10.0) ?: return null
                val sum = waistCm + hipCm - neckCm
                if (sum <= 0.0) return null
                495.0 / (1.29579 - 0.35004 * log10(sum) + 0.22100 * log10(heightCm)) - 450.0
            }

            else -> return null
        }
        return pct.takeIf { it.isFinite() && it in 2.0..70.0 }
    }

    fun bmiZoneGrams(heightCm: Double?): Zone? {
        val h = heightCm?.takeIf { it > 0.0 && it.isFinite() } ?: return null
        val meters2 = (h / 100.0).pow(2)
        return Zone(
            BMI_NORMAL_LOW * meters2 * GRAMS_PER_KG,
            BMI_NORMAL_HIGH * meters2 * GRAMS_PER_KG
        )
    }

    fun waistStrip(heightCm: Double?, latestMm: Double?, recentMm: List<Double>): ZoneStrip? {
        val heightMm = heightCm?.takeIf { it > 0.0 }?.times(10.0) ?: return null
        val current = latestMm ?: return null
        val zone = Zone(WHTR_TARGET_LOW * heightMm, WHTR_TARGET_HIGH * heightMm)
        val ratio = whtr(current, heightMm) ?: return null
        val axis = axisOf(zone, current, recentMm)
        return ZoneStrip(
            readout = ZoneReadout.WHTR,
            axisMin = axis.first,
            axisMax = axis.second,
            zone = zone,
            current = current,
            status = whtrStatus(ratio) ?: ZoneStatus.IN,
            indexValue = ratio,
        )
    }

    fun hipStrip(
        waistMm: Double?,
        sex: Sex?,
        latestMm: Double?,
        recentMm: List<Double>,
        axisMaxMm: Double
    ): ZoneStrip? {
        val zone = hipZone(waistMm, sex, axisMaxMm) ?: return null
        val current = latestMm ?: return null
        val axis = axisOf(zone, current, recentMm)
        return ZoneStrip(
            readout = ZoneReadout.WHR,
            axisMin = axis.first,
            axisMax = axisMaxMm,
            zone = zone,
            current = current,
            status = if (current > zone.low) ZoneStatus.IN else ZoneStatus.BELOW,
            indexValue = whr(waistMm, current),
        )
    }

    fun bodyFatStrip(
        sex: Sex?,
        latestPermille: Double?,
        recentPermille: List<Double>,
        axisMinPermille: Double
    ): ZoneStrip? {
        val zone = bodyFatZone(sex, axisMinPermille) ?: return null
        val current = latestPermille ?: return null
        val band = bodyFatBand(current, sex) ?: return null
        val axis = axisOf(zone, current, recentPermille)
        return ZoneStrip(
            readout = ZoneReadout.BODY_FAT,
            axisMin = axisMinPermille,
            axisMax = axis.second,
            zone = zone,
            current = current,
            status = if (band == FatBand.OBESITY) ZoneStatus.ABOVE else ZoneStatus.IN,
            indexValue = null,
            fatBand = band,
        )
    }

    fun visceralStrip(
        latestLevel: Double?,
        recentLevels: List<Double>
    ): ZoneStrip? {
        val current = latestLevel?.takeIf { it.isFinite() } ?: return null
        val zone = Zone(1.0, VISCERAL_HEALTHY_MAX)
        val axis = axisOf(zone, current, recentLevels)
        return ZoneStrip(
            readout = ZoneReadout.VISCERAL,
            axisMin = axis.first,
            axisMax = axis.second,
            zone = zone,
            current = current,
            status = when (visceralBand(current)) {
                VisceralBand.HEALTHY -> ZoneStatus.IN
                VisceralBand.ELEVATED -> ZoneStatus.ABOVE
                VisceralBand.HIGH -> ZoneStatus.FAR_ABOVE
                null -> ZoneStatus.IN
            },
            indexValue = null,
        )
    }

    /** Sleep is judged against a fixed band, not a fitted axis: the 7–9 h norm
     * keeps its place on the ruler night after night, so shifts are readable
     * at a glance. The axis stops at 12 h — rarer long nights pin to the right
     * edge and the written status carries the value. */
    fun sleepStrip(latestMinutes: Double?): ZoneStrip? {
        val current = latestMinutes?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        return ZoneStrip(
            readout = ZoneReadout.SLEEP,
            axisMin = 0.0,
            axisMax = 720.0,
            zone = Zone(SLEEP_NORMAL_LOW_MINUTES, SLEEP_NORMAL_HIGH_MINUTES),
            current = current,
            status = when {
                current < SLEEP_NORMAL_LOW_MINUTES -> ZoneStatus.BELOW
                current <= SLEEP_NORMAL_HIGH_MINUTES -> ZoneStatus.IN
                else -> ZoneStatus.ABOVE
            },
            indexValue = null,
        )
    }

    fun weightStrip(
        heightCm: Double?,
        latestGrams: Double?,
        recentGrams: List<Double>
    ): ZoneStrip? {
        val zone = bmiZoneGrams(heightCm) ?: return null
        val current = latestGrams ?: return null
        val bmi = WeightStats.bmi(current, heightCm)
        val axis = axisOf(zone, current, recentGrams)
        return ZoneStrip(
            readout = ZoneReadout.BMI,
            axisMin = axis.first,
            axisMax = axis.second,
            zone = zone,
            current = current,
            status = when (bmi?.let { WeightStats.bmiCategory(it) }) {
                WeightStats.BmiCategory.UNDER -> ZoneStatus.BELOW
                WeightStats.BmiCategory.NORMAL -> ZoneStatus.IN
                else -> ZoneStatus.ABOVE
            },
            indexValue = bmi,
        )
    }

    private fun axisOf(zone: Zone, current: Double, points: List<Double>): Pair<Double, Double> {
        val lo = min(zone.low, min(current, points.minOrNull() ?: current))
        val hi = max(zone.high, max(current, points.maxOrNull() ?: current))
        val pad = (hi - lo).coerceAtLeast(1.0) * 0.1
        return lo - pad to hi + pad
    }
}
