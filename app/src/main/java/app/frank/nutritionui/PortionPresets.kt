package app.frank.nutritionui

/**
 * Grams the portion field accepts as a portion. A preset outside this window
 * could only produce an error state, so it is never offered.
 */
internal const val MIN_PORTION_GRAMS = 1.0
internal const val MAX_PORTION_GRAMS = 10_000.0

/**
 * How many copies of the chosen portion one Add may append. The count expands
 * into that many meal-item rows, so the bound keeps an accidental large entry
 * from burying the draft; 99 still covers any real meal.
 */
internal const val MAX_PORTION_COUNT = 99

/**
 * The grams offered as one-tap portions for a product, in display order: 100 g
 * first (the scale every label is usually read against), then the serving, the
 * package and half a package. De-duplicated by grams, so a 100 g package and the
 * 100 g chip stay one option, and a half package that equals a serving does not
 * appear twice.
 *
 * Non-positive, missing or out-of-window geometry is ignored: OFF occasionally
 * reports a 0 g serving or a bulk package, and a chip the field would reject is
 * a dead end rather than a shortcut.
 */
internal fun portionPresets(
    servingGrams: Double?,
    packageGrams: Double?,
): List<Double> = buildList {
    add(100.0)
    servingGrams?.takeIf { it in MIN_PORTION_GRAMS..MAX_PORTION_GRAMS }?.let(::add)
    packageGrams?.takeIf { it in MIN_PORTION_GRAMS..MAX_PORTION_GRAMS }?.let { pkg ->
        add(pkg)
        // A half below the minimum is not a portion the field accepts either.
        val half = pkg / 2.0
        if (half >= MIN_PORTION_GRAMS) add(half)
    }
}.distinct()
