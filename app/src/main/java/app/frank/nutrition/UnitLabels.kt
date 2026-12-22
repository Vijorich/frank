package app.frank.nutrition

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.frank.R

/**
 * Every unit label the formatting layer can print, resolved once at the call
 * site instead of guessed from a [java.util.Locale] inside the formatter.
 *
 * Compose callers use [unitLabels]; non-Compose callers (PDF export, tool
 * surfaces) resolve the same labels from a [Context]. [English] is the stable
 * non-UI surface: coach tools and prompt text stay in one language rather than
 * following the device locale.
 */
data class UnitLabels(
    val kg: String,
    val lb: String,
    val cm: String,
    val inch: String,
    val minutes: String,
    val hours: String,
    val kcal: String,
    val bpm: String,
    val milliseconds: String,
    val vo2: String,
    val mmolL: String,
    val mmhg: String,
    val brpm: String,
    val km: String,
    val celsius: String,
) {
    fun weight(unit: String): String = if (unit == "lb") lb else kg

    fun length(unit: String): String = if (unit == "in") inch else cm

    companion object {
        val English = UnitLabels(
            kg = "kg",
            lb = "lb",
            cm = "cm",
            inch = "in",
            minutes = "min",
            hours = "h",
            kcal = "kcal",
            bpm = "bpm",
            milliseconds = "ms",
            vo2 = "ml/kg/min",
            mmolL = "mmol/L",
            mmhg = "mmHg",
            brpm = "brpm",
            km = "km",
            celsius = "°C",
        )
    }
}

/** Labels for a composable: re-resolved per composition, so a locale change
 *  recomposes every consumer with the new strings. */
@Composable
fun unitLabels(): UnitLabels = UnitLabels(
    kg = stringResource(R.string.unit_kg),
    lb = stringResource(R.string.unit_lb),
    cm = stringResource(R.string.unit_cm),
    inch = stringResource(R.string.unit_in),
    minutes = stringResource(R.string.unit_min),
    hours = stringResource(R.string.unit_hour),
    kcal = stringResource(R.string.unit_kcal),
    bpm = stringResource(R.string.unit_bpm),
    milliseconds = stringResource(R.string.unit_ms),
    vo2 = stringResource(R.string.unit_vo2),
    mmolL = stringResource(R.string.unit_mmol),
    mmhg = stringResource(R.string.unit_mmhg),
    brpm = stringResource(R.string.unit_brpm),
    km = stringResource(R.string.unit_km),
    celsius = stringResource(R.string.unit_celsius),
)

/** Labels for non-Compose call sites (PDF export, prompt builders): resolve once
 *  from the Context and pass the value through. */
fun unitLabels(context: Context): UnitLabels = UnitLabels(
    kg = context.getString(R.string.unit_kg),
    lb = context.getString(R.string.unit_lb),
    cm = context.getString(R.string.unit_cm),
    inch = context.getString(R.string.unit_in),
    minutes = context.getString(R.string.unit_min),
    hours = context.getString(R.string.unit_hour),
    kcal = context.getString(R.string.unit_kcal),
    bpm = context.getString(R.string.unit_bpm),
    milliseconds = context.getString(R.string.unit_ms),
    vo2 = context.getString(R.string.unit_vo2),
    mmolL = context.getString(R.string.unit_mmol),
    mmhg = context.getString(R.string.unit_mmhg),
    brpm = context.getString(R.string.unit_brpm),
    km = context.getString(R.string.unit_km),
    celsius = context.getString(R.string.unit_celsius),
)
