package app.frank.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

@Immutable
data class NutritionSeries(
    val calories: Color,
    val protein: Color,
    val carbs: Color,
    val fat: Color,
    val fiber: Color,
    val sugar: Color,
    val caffeine: Color,
    val sodium: Color,
    val water: Color,
    /** Trend-line colour for body-metric charts (weight, tape measurements). */
    val body: Color,
    val over: Color,
)

/**
 * Fixed name-matching palette for the data series. The seeds are NOT harmonized toward
 * the active primary anymore: rotating every hue 25% toward a green or red scheme used
 * to collapse the warm half of the family (calories, carbs, sugar, caffeine) into
 * near-identical shades of red. Each series now renders exactly as authored:
 * calories orange (energy), carbs gold (grains), fat violet, fiber green (plants),
 * sugar pink, caffeine coffee brown, sodium teal, water blue. Protein keeps the scheme's
 * [ColorScheme.tertiary] — pure red stays reserved for the "over limit" [NutritionSeries.over]
 * signal, so no resting series can masquerade as an exceeded goal. Light seeds sit near tone 40,
 * dark seeds near tone 80, to stay legible on the respective surfaces.
 *
 * [over] marks an exceeded CEILING only (calories, sugar, caffeine, sodium — see
 * `excessIsProblem`): clearing a minimum goal (protein, carbs, fat, fiber, water) keeps the
 * series colour. Drift away from a goal (weight, measurements, body zones) is `tertiary`.
 */
@Immutable
private data class SeriesSeeds(
    val calories: Color,
    val carbs: Color,
    val fat: Color,
    val fiber: Color,
    val sugar: Color,
    val caffeine: Color,
    val sodium: Color,
    val water: Color,
    val body: Color,
)

private val LightSeriesSeeds = SeriesSeeds(
    calories = Color(0xFFA34A00),
    carbs = Color(0xFF8A7000),
    fat = Color(0xFF7B54A6),
    fiber = Color(0xFF2E7D32),
    sugar = Color(0xFFC2185B),
    caffeine = Color(0xFF6F4E37),
    sodium = Color(0xFF00695C),
    water = Color(0xFF1E6AB8),
    body = Color(0xFF455A64),
)

private val DarkSeriesSeeds = SeriesSeeds(
    calories = Color(0xFFFFB86F),
    carbs = Color(0xFFF5D468),
    fat = Color(0xFFD6BBF7),
    fiber = Color(0xFF8FC97F),
    sugar = Color(0xFFFF8AB0),
    caffeine = Color(0xFFD3B48F),
    sodium = Color(0xFF7FD8CB),
    water = Color(0xFFA5C8F0),
    body = Color(0xFFB0BEC5),
)

@Composable
fun nutritionSeries(): NutritionSeries = run {
    val scheme = MaterialTheme.colorScheme
    remember(scheme) { nutritionSeriesFor(scheme) }
}

/** Non-composable accessor for callers that already hold a [ColorScheme]. */
internal fun nutritionSeriesFor(scheme: ColorScheme): NutritionSeries =
    scheme.nutritionSeries(scheme.surface.luminance() < 0.5f)

private fun ColorScheme.nutritionSeries(dark: Boolean): NutritionSeries {
    val seeds = if (dark) DarkSeriesSeeds else LightSeriesSeeds
    return NutritionSeries(
        calories = seeds.calories,
        protein = tertiary,
        carbs = seeds.carbs,
        fat = seeds.fat,
        fiber = seeds.fiber,
        sugar = seeds.sugar,
        caffeine = seeds.caffeine,
        sodium = seeds.sodium,
        water = seeds.water,
        body = seeds.body,
        over = error,
    )
}
