package app.frank.settings

import androidx.compose.runtime.compositionLocalOf

/**
 * The user's date-format setting ([app.frank.nutrition.NutritionFormats.DATE_FORMAT_KEYS]) or
 * null for the locale default. Provided once at the app root so surfaces outside the nutrition
 * module — chat timestamps, household day labels — render dates the same way the diary does
 * instead of hardcoding their own patterns.
 */
val LocalDateFormat = compositionLocalOf<String?> { null }
