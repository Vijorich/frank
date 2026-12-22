package app.frank.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.frank.nutrition.MAX_PLAUSIBLE_WEIGHT_G
import app.frank.nutrition.MIN_PLAUSIBLE_WEIGHT_G
import app.frank.nutrition.gramsToDisplay

@Composable
internal fun WeightUnitRuler(
    value: Double,
    onValueChange: (Double) -> Unit,
    unitChoice: String,
    precision: Double,
    tagPrefix: String,
    contentDescription: String? = null,
) {
    val locale = uiLocale()
    RulerPicker(
        value = value,
        onValueChange = onValueChange,
        step = precision,
        minValue = gramsToDisplay(MIN_PLAUSIBLE_WEIGHT_G, unitChoice),
        maxValue = gramsToDisplay(MAX_PLAUSIBLE_WEIGHT_G, unitChoice),
        tagPrefix = tagPrefix,
        modifier = Modifier.fillMaxWidth(),
        editValue = { v -> formatRulerValue(v, precision, locale, pad = true) },
        contentDescription = contentDescription,
    )
}
