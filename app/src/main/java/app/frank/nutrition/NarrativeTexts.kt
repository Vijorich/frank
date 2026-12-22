package app.frank.nutrition

import android.content.Context
import app.frank.R

// Data class so surfaces can retarget single templates (the water-free
// breakfast-effect wording in computeMealPatterns) without rebuilding the rest.
data class NarrativeTexts(
    val noData: () -> String = { "No data in range." },

    val nutrientName: (String) -> String = { it },

    val mealTypeName: (String) -> String = { it },

    val metricName: (MetricKind) -> String = { MeasurementCatalog.spec(it).englishName },

    val weightUnit: (String) -> String = { it },

    val lengthUnit: (String) -> String = { it },

    // Unit tokens the shared narrative builders append to a figure ([computeWeeklyDigest]
    // and [computeTrends] print calories, grams, milligrams and millilitres). The
    // builders compose the spacing themselves, as they do for [weightUnit]: a leading
    // space before a multi-letter unit, none before the bare `g`.
    val kcalUnit: () -> String = { "kcal" },
    val gramUnit: () -> String = { "g" },
    val milligramUnit: () -> String = { "mg" },
    val milliliterUnit: () -> String = { "ml" },

    val statPartialSuffix: (Int) -> String = { n -> "/$n days with data" },
    val statAllSuffix: (Int) -> String = { n -> "/$n" },
    val statNoDataAvg: (Int) -> String = { n -> "${n}d avg: no data" },
    val statAvgLine: (Int, String, String) -> String = { n, value, note -> "  ${n}d avg: $value$note" },
    val statNotePartial: (Int, Int) -> String = { d, w -> " ($d of $w days with data)" },
    val statNoteFull: (Int, Int) -> String = { l, w -> " (calendar-day average; $l of $w days logged)" },
    val statLimit: (String, String) -> String = { v, u -> "  Limit: $v$u" },
    val statDaysOver: (Int, String) -> String = { n, s -> "  Days over limit: $n$s" },
    val statTarget: (String, String) -> String = { v, u -> "  Target: $v$u" },
    val statDaysOnTarget: (Int, String) -> String = { n, s -> "  Days within ±10% of target: $n$s" },
    val statStdDev: (String, String, String) -> String = { sd, u, cv -> "  Std dev: $sd$u (CV $cv%)" },

    val trendsHeader: (String, String, Int) -> String = { f, t, d -> "Trends · $f to $t ($d days)" },
    val loggingTitle: () -> String = { "Logging activity:" },
    val daysWithLog: (Int, Int, String) -> String = { n, t, p -> "  Days with any log: $n/$t ($p%)" },
    val streakCurrent: (Int) -> String = { n -> "  Current logging streak: $n days" },
    val streakLongest: (Int) -> String = { n -> "  Longest logging streak: $n days" },
    val extremesTitle: () -> String = { "Extremes (by calories):" },
    val wordTarget: () -> String = { "target" },
    val wordLowest: () -> String = { "lowest" },
    val closestLine: (String, String, String, String) -> String = { w, d, kcal, p ->
        "  Closest to $w: $d · $kcal kcal, ${p}g P"
    },
    val furthestLine: (String, String, String) -> String = { d, kcal, p ->
        "  Furthest / highest: $d · $kcal kcal, ${p}g P"
    },
    val dowTitle: () -> String = { "Day-of-week calorie averages:" },
    val dowEmpty: (String) -> String = { name -> "  $name: no data" },
    val dowAvg: (String, String) -> String = { name, kcal -> "  $name: $kcal kcal avg" },

    val weightNone: (String, String) -> String = { f, t -> "No weight logged between $f and $t." },
    val weightHeader: (String, String, Int) -> String = { f, t, n -> "Weight trend · $f to $t · logged days: $n" },
    val weightLatest: (String, String) -> String = { w, d -> "Latest: $w (on $d)" },
    val weightChange: (String, String, String) -> String = { delta, w, d -> "Change over range: $delta (from $w on $d)" },
    val movingTitle: () -> String = { "Moving averages (smoothed):" },
    val movingLine: (Int, String) -> String = { n, w -> "  ${n}-day: $w" },
    val rangeTitle: () -> String = { "Range:" },
    val minLine: (String, String) -> String = { w, d -> "  Min: $w (on $d)" },
    val maxLine: (String, String) -> String = { w, d -> "  Max: $w (on $d)" },
    val atTarget: (String) -> String = { w -> "At target ($w)." },
    val dirLose: () -> String = { "to lose" },
    val dirGain: () -> String = { "to gain" },
    val goalDistance: (String, String, String, String) -> String = { rem, u, dir, target ->
        "$rem $u $dir to reach target of $target"
    },
    val goalSection: (String) -> String = { line -> "Goal:\n  $line" },
    val goalTip: () -> String = { "(Tip: set a target weight with set_nutrition_goals to track progress toward a goal.)" },

    val patternsHeader: (String, String, Int, Int) -> String = { f, t, l, total ->
        "Patterns · $f to $t ($l of $total days logged)"
    },
    val presenceTitle: () -> String = { "Meal-type presence (logged days):" },
    val presenceLine: (String, Int, Int, String) -> String = { type, n, total, p ->
        "  $type: $n/$total days ($p%)"
    },
    val breakfastTitle: () -> String = { "Breakfast effect:" },
    val daysWithBreakfast: (Int, String, String, String) -> String = { n, kcal, p, water ->
        "  Days with breakfast: $n · $kcal kcal, ${p}g P, $water ml water"
    },
    val daysWithoutBreakfast: (Int, String, String, String) -> String = { n, kcal, p, water ->
        "  Days without breakfast: $n · $kcal kcal, ${p}g P, $water ml water"
    },
    /** The water-free variants [computeMealPatterns] swaps in while water tracking
     *  is off: a missing value is not a zero, so the line drops the water figure
     *  instead of reading "0 ml". */
    val daysWithBreakfastNoWater: (Int, String, String) -> String = { n, kcal, p ->
        "  Days with breakfast: $n · $kcal kcal, ${p}g P"
    },
    val daysWithoutBreakfastNoWater: (Int, String, String) -> String = { n, kcal, p ->
        "  Days without breakfast: $n · $kcal kcal, ${p}g P"
    },
    val breakfastDelta: (String) -> String = { kcal -> "  Delta: $kcal kcal" },
    val bigLunchTitle: () -> String = { "High-calorie-lunch days (lunch ≥ 900 kcal):" },
    val frequencyLine: (Int, Int) -> String = { n, t -> "  Frequency: $n/$t days" },
    val bigLunchAvg: (String) -> String = { kcal -> "  Avg daily total on big-lunch days: $kcal kcal" },
    val normalLunchAvg: (String) -> String = { kcal -> "  Avg daily total on normal-lunch days: $kcal kcal" },
    val lateDinnerTitle: () -> String = { "Late-dinner effect (dinner ≥ 20:00 local):" },
    val lateDinnerDays: (Int, String, String) -> String = { n, kcal, p -> "  Late-dinner days: $n · avg $kcal kcal, ${p}g P" },
    val earlyDinnerDays: (Int, String, String) -> String = { n, kcal, p -> "  Early-dinner days: $n · avg $kcal kcal, ${p}g P" },
    val weekendTitle: () -> String = { "Weekend vs weekday:" },
    val weekdayAvg: (String, String) -> String = { kcal, p -> "  Weekday avg: $kcal kcal, ${p}g P" },
    val weekendAvg: (String, String) -> String = { kcal, p -> "  Weekend avg: $kcal kcal, ${p}g P" },
    val outliersTitle: () -> String = { "Outlier days (>2σ from avg):" },
    val outlierLine: (String, String, String) -> String = { d, kcal, delta -> "  $d: $kcal kcal ($delta vs avg)" },

    val digestNoData: () -> String = { "No data in the past week." },
    val digestHeader: (String, String) -> String = { f, t -> "Weekly digest · $f to $t" },
    val digestLogged: (Int, Int, Int) -> String = { l, total, meals -> "Logged $l/$total days, $meals meals total." },
    val digestAvgsTitleFull: () -> String = { "Daily averages:" },
    val digestAvgsTitlePartial: (Int, Int) -> String = { l, total ->
        "Daily averages (per calendar day; $l of $total days logged):"
    },
    val digestNotePartial: (Int, Int) -> String = { d, t -> " · over $d of $t days with data" },
    val digestStatPlain: (String, String, String) -> String = { label, v, note -> "  $label: $v$note" },
    val digestZeroLimit: (String, String, String, String, String) -> String = { label, v, limit, verdict, note ->
        "  $label: $v / $limit limit ($verdict)$note"
    },
    val digestTargetLine: (String, String, String, String, String) -> String = { label, v, target, pct, note ->
        "  $label: $v / $target ($pct%)$note"
    },
    val digestOver: (String) -> String = { v -> "$v over" },
    val digestClear: () -> String = { "clear" },
    val bestDay: (String, String, String) -> String = { d, kcal, p -> "Best day: $d ($kcal kcal, ${p}g P)" },
    val worstDay: (String, String, String) -> String = { d, kcal, p -> "Roughest day: $d ($kcal kcal, ${p}g P)" },
    val digestTip: () -> String = { "(Tip: set your goals to get target-based coaching in future digests.)" },

    val bodyTitle: () -> String = { "Body metrics:" },
    val bodyLine: (String, String, String) -> String = { name, value, date ->
        "  $name: $value (logged $date)"
    },
) {
    companion object {
        val English: NarrativeTexts = NarrativeTexts()

        fun fromResources(context: Context): NarrativeTexts = NarrativeTexts(
            noData = { context.getString(R.string.narr_no_data) },
            nutrientName = { key ->
                when (key) {
                    "Calories" -> context.getString(R.string.nutrition_calories)
                    "Protein" -> context.getString(R.string.nutrition_protein)
                    "Carbs" -> context.getString(R.string.nutrition_carbs)
                    "Fat" -> context.getString(R.string.nutrition_fat)
                    "Fiber" -> context.getString(R.string.nutrition_fiber)
                    "Sugar" -> context.getString(R.string.nutrition_sugar)
                    "Caffeine" -> context.getString(R.string.nutrition_caffeine)
                    "Water" -> context.getString(R.string.nutrition_water)
                    "Sodium" -> context.getString(R.string.nutrition_sodium)
                    else -> key
                }
            },
            mealTypeName = { key ->
                when (key) {
                    "breakfast" -> context.getString(R.string.meal_type_breakfast)
                    "lunch" -> context.getString(R.string.meal_type_lunch)
                    "dinner" -> context.getString(R.string.meal_type_dinner)
                    "snack" -> context.getString(R.string.meal_type_snack)
                    else -> key
                }
            },
            statPartialSuffix = { n -> context.getString(R.string.narr_stat_partial_suffix, n) },
            statAllSuffix = { n -> "/$n" },
            statNoDataAvg = { n -> context.getString(R.string.narr_stat_no_data_avg, n) },
            statAvgLine = { n, value, note ->
                context.getString(
                    R.string.narr_stat_avg_line,
                    n,
                    value,
                    note
                )
            },
            statNotePartial = { d, w -> context.getString(R.string.narr_stat_note_partial, d, w) },
            statNoteFull = { l, w -> context.getString(R.string.narr_stat_note_full, l, w) },
            statLimit = { v, u -> context.getString(R.string.narr_stat_limit, v, u) },
            statDaysOver = { n, s -> context.getString(R.string.narr_stat_days_over, n, s) },
            statTarget = { v, u -> context.getString(R.string.narr_stat_target, v, u) },
            statDaysOnTarget = { n, s ->
                context.getString(
                    R.string.narr_stat_days_on_target,
                    n,
                    s
                )
            },
            statStdDev = { sd, u, cv -> context.getString(R.string.narr_std_dev, sd, u, cv) },
            trendsHeader = { f, t, d -> context.getString(R.string.narr_trends_header, f, t, d) },
            loggingTitle = { context.getString(R.string.narr_logging_title) },
            daysWithLog = { n, t, p -> context.getString(R.string.narr_days_with_log, n, t, p) },
            streakCurrent = { n -> context.getString(R.string.narr_streak_current, n) },
            streakLongest = { n -> context.getString(R.string.narr_streak_longest, n) },
            extremesTitle = { context.getString(R.string.narr_extremes_title) },
            wordTarget = { context.getString(R.string.narr_word_target) },
            wordLowest = { context.getString(R.string.narr_word_lowest) },
            closestLine = { w, d, kcal, p ->
                context.getString(
                    R.string.narr_closest_line,
                    w,
                    d,
                    kcal,
                    p
                )
            },
            furthestLine = { d, kcal, p ->
                context.getString(
                    R.string.narr_furthest_line,
                    d,
                    kcal,
                    p
                )
            },
            dowTitle = { context.getString(R.string.narr_dow_title) },
            dowEmpty = { name -> context.getString(R.string.narr_dow_empty, name) },
            dowAvg = { name, kcal -> context.getString(R.string.narr_dow_avg, name, kcal) },
            weightNone = { f, t -> context.getString(R.string.narr_weight_none, f, t) },
            weightHeader = { f, t, n -> context.getString(R.string.narr_weight_header, f, t, n) },
            weightLatest = { w, d -> context.getString(R.string.narr_weight_latest, w, d) },
            weightChange = { delta, w, d ->
                context.getString(
                    R.string.narr_weight_change,
                    delta,
                    w,
                    d
                )
            },
            movingTitle = { context.getString(R.string.narr_moving_title) },
            movingLine = { n, w -> context.getString(R.string.narr_moving_line, n, w) },
            rangeTitle = { context.getString(R.string.narr_range_title) },
            minLine = { w, d -> context.getString(R.string.narr_min_line, w, d) },
            maxLine = { w, d -> context.getString(R.string.narr_max_line, w, d) },
            atTarget = { w -> context.getString(R.string.narr_at_target, w) },
            dirLose = { context.getString(R.string.narr_dir_lose) },
            dirGain = { context.getString(R.string.narr_dir_gain) },
            goalDistance = { rem, u, dir, target ->
                context.getString(R.string.narr_goal_distance, rem, u, dir, target)
            },
            goalSection = { line -> context.getString(R.string.narr_goal_section, line) },
            goalTip = { context.getString(R.string.narr_goal_tip) },
            patternsHeader = { f, t, l, total ->
                context.getString(
                    R.string.narr_patterns_header,
                    f,
                    t,
                    l,
                    total
                )
            },
            presenceTitle = { context.getString(R.string.narr_presence_title) },
            presenceLine = { type, n, total, p ->
                context.getString(
                    R.string.narr_presence_line,
                    type,
                    n,
                    total,
                    p
                )
            },
            breakfastTitle = { context.getString(R.string.narr_breakfast_title) },
            daysWithBreakfast = { n, kcal, p, water ->
                context.getString(R.string.narr_days_with_breakfast, n, kcal, p, water)
            },
            daysWithoutBreakfast = { n, kcal, p, water ->
                context.getString(R.string.narr_days_without_breakfast, n, kcal, p, water)
            },
            daysWithBreakfastNoWater = { n, kcal, p ->
                context.getString(R.string.narr_days_with_breakfast_no_water, n, kcal, p)
            },
            daysWithoutBreakfastNoWater = { n, kcal, p ->
                context.getString(R.string.narr_days_without_breakfast_no_water, n, kcal, p)
            },
            breakfastDelta = { kcal -> context.getString(R.string.narr_breakfast_delta, kcal) },
            bigLunchTitle = { context.getString(R.string.narr_big_lunch_title) },
            frequencyLine = { n, t -> context.getString(R.string.narr_frequency_line, n, t) },
            bigLunchAvg = { kcal -> context.getString(R.string.narr_big_lunch_avg, kcal) },
            normalLunchAvg = { kcal -> context.getString(R.string.narr_normal_lunch_avg, kcal) },
            lateDinnerTitle = { context.getString(R.string.narr_late_dinner_title) },
            lateDinnerDays = { n, kcal, p ->
                context.getString(
                    R.string.narr_late_dinner_days,
                    n,
                    kcal,
                    p
                )
            },
            earlyDinnerDays = { n, kcal, p ->
                context.getString(
                    R.string.narr_early_dinner_days,
                    n,
                    kcal,
                    p
                )
            },
            weekendTitle = { context.getString(R.string.narr_weekend_title) },
            weekdayAvg = { kcal, p -> context.getString(R.string.narr_weekday_avg, kcal, p) },
            weekendAvg = { kcal, p -> context.getString(R.string.narr_weekend_avg, kcal, p) },
            outliersTitle = { context.getString(R.string.narr_outliers_title) },
            outlierLine = { d, kcal, delta ->
                context.getString(
                    R.string.narr_outlier_line,
                    d,
                    kcal,
                    delta
                )
            },
            digestNoData = { context.getString(R.string.narr_digest_no_data) },
            digestHeader = { f, t -> context.getString(R.string.narr_digest_header, f, t) },
            digestLogged = { l, total, meals ->
                context.getString(
                    R.string.narr_digest_logged,
                    l,
                    total,
                    meals
                )
            },
            digestAvgsTitleFull = { context.getString(R.string.narr_digest_avgs_full) },
            digestAvgsTitlePartial = { l, total ->
                context.getString(
                    R.string.narr_digest_avgs_partial,
                    l,
                    total
                )
            },
            digestNotePartial = { d, t ->
                context.getString(
                    R.string.narr_digest_note_partial,
                    d,
                    t
                )
            },
            digestStatPlain = { label, v, note ->
                context.getString(
                    R.string.narr_digest_stat_plain,
                    label,
                    v,
                    note
                )
            },
            digestZeroLimit = { label, v, limit, verdict, note ->
                context.getString(R.string.narr_digest_zero_limit, label, v, limit, verdict, note)
            },
            digestTargetLine = { label, v, target, pct, note ->
                context.getString(
                    R.string.narr_digest_target_line,
                    label,
                    v,
                    target,
                    pct,
                    note
                )
            },
            digestOver = { v -> context.getString(R.string.narr_digest_over, v) },
            digestClear = { context.getString(R.string.narr_digest_clear) },
            bestDay = { d, kcal, p -> context.getString(R.string.narr_best_day, d, kcal, p) },
            worstDay = { d, kcal, p -> context.getString(R.string.narr_worst_day, d, kcal, p) },
            digestTip = { context.getString(R.string.narr_digest_tip) },
            metricName = { kind -> context.getString(MeasurementCatalog.spec(kind).labelRes) },
            weightUnit = { u -> context.getString(if (u == "lb") R.string.unit_lb else R.string.unit_kg) },
            lengthUnit = { u -> context.getString(if (u == "in") R.string.unit_in else R.string.unit_cm) },
            kcalUnit = { context.getString(R.string.unit_kcal) },
            gramUnit = { context.getString(R.string.unit_g) },
            milligramUnit = { context.getString(R.string.unit_mg) },
            milliliterUnit = { context.getString(R.string.unit_ml) },
            bodyTitle = { context.getString(R.string.narr_body_title) },
            bodyLine = { name, value, date ->
                "  " + context.getString(R.string.narr_body_line, name, value, date)
            },
        )
    }
}

