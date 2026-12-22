package app.frank.nutrition.off

import app.frank.nutrition.FoodResult
import app.frank.nutrition.nf1
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln

/**
 * Search-a-licious relevance alone is a poor product ranker: the live
 * `q=nutella` top hit can be an unrelated pistachio sweet. We fetch a wider
 * candidate page (25-100 rows), then re-rank locally by combining the textual
 * score, an exact name/brand match, popularity (`unique_scans_n`) and data
 * completeness. Obsolete/no-nutrition rows are filtered before this runs.
 */
internal object FoodSearchRanker {

    /**
     * Ranks the candidate pool. Collapsing happens per caller
     * ([collapseIdentical]), not here, because the same ranked page is cached and
     * served to the search screen (which wants one row per distinguishable
     * product) and to the coach's `search_food` (whose text names the package
     * size, the remaining nutrients, the allergens and the barcode, so two records
     * that look alike on screen are still two variants to the model).
     */
    fun rank(foods: List<FoodResult>, scores: List<Double?>, query: String): List<FoodResult> {
        val tokens = normalize(query).split(' ').filter { it.isNotBlank() }
        return foods.zip(scores)
            .mapIndexed { index, (food, score) -> Ranked(food, score(food, score, tokens), index) }
            .sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.index })
            .map { it.food }
    }

    /** One row per distinguishable product, in ranking order. */
    fun collapseIdentical(rows: List<FoodResult>): List<FoodResult> =
        rows.distinctBy(::visibleIdentity)

    /**
     * Two rows that print the same text are one choice. Open Food Facts carries a
     * record per package size and per contribution, so `q=nutella` returned four
     * rows that all read "Nutella · Ferrero / 539 kcal · P 6.3 · C 57.5 · F 30.9":
     * the records differ only by the package size the row deliberately no longer
     * shows, and the user had no way to pick between them. The top-ranked row
     * survives (the list is already ranked, and popularity is only one of its
     * terms).
     *
     * The key is the row's own text, not the record: name, brand, energy, the
     * macro ladder and the basis, at the precision the row prints. A record that
     * differs in a printed figure stays a separate row. The packshot is
     * deliberately not part of the key: it is informational, not a way to tell two
     * products apart, so a record that lacks one does not earn a row of its own.
     */
    private fun visibleIdentity(food: FoodResult): String = listOf(
        normalize(food.name),
        normalize(food.brand.orEmpty()),
        // The figures at the precision the row prints them, so a source value with
        // a binary tail collapses onto the row that shows it.
        printed(food.calories),
        printed(food.proteinG),
        printed(food.carbsG),
        printed(food.fatG),
        basisKey(food.basisGrams),
    ).joinToString("|")

    /**
     * The basis token the row prints. `foodRowSupportingText` folds it into the
     * energy token only for a real per-serving basis and treats a basis within
     * 0.01 of 100 g as per-100 g, so the key decides it the same way instead of
     * rounding a 100.02 g serving onto the "100" a per-100 g row omits.
     */
    private fun basisKey(basisGrams: Double): String =
        if (basisGrams <= 0.0 || abs(basisGrams - PER_100_GRAMS) <= BASIS_EPSILON) {
            "per100"
        } else {
            printed(basisGrams)
        }

    /** One printed figure: [nf1] is the same half-up, trailing-zero-dropped
     *  rounding the row's `formatQuantity` uses, so the key cannot drift from it. */
    private fun printed(value: Double?): String = value?.let(::nf1) ?: "-"

    private fun score(food: FoodResult, textScore: Double?, tokens: List<String>): Double {
        val name = normalize(food.name)
        val text = normalize(food.name + " " + (food.brand ?: ""))
        val matched = if (tokens.isEmpty()) 0.0 else tokens.count { text.contains(it) }.toDouble() / tokens.size
        // An exact product-name match is what separates the real "Nutella" from
        // an unrelated product whose brand taxonomy mentions Nutella.
        val exact = if (tokens.isNotEmpty() && tokens.all { name.contains(it) }) 4.0 else 0.0
        val popularity = ln(1.0 + (food.uniqueScansN ?: 0))
        val completeness = (food.completeness ?: 0.0).coerceIn(0.0, 1.0)
        val qualityPenalty = if (food.dataQualityTags.isNotEmpty()) 0.35 else 0.0
        return ln(1.0 + (textScore ?: 0.0)) +
            matched * 2.5 +
            exact +
            popularity * 0.7 +
            completeness * 0.75 -
            qualityPenalty
    }

    private fun normalize(raw: String): String =
        raw.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    /** The row's per-100 g basis: `FoodSearchScreen` treats `|basis - 100| <= 0.01`
     *  as per-100 g, and a non-positive basis as 100 g. */
    private const val PER_100_GRAMS = 100.0
    private const val BASIS_EPSILON = 0.01

    private data class Ranked(val food: FoodResult, val score: Double, val index: Int)
}
