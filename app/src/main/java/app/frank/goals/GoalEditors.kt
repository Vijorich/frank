package app.frank.goals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.frank.R
import app.frank.health.GoalDirection
import app.frank.health.formatDecimal
import app.frank.health.goalLabelRes
import app.frank.nutrition.WeightPace
import app.frank.ui.DropdownSelector
import app.frank.ui.FrankTextStyles
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import kotlin.math.roundToInt

/** Goal-direction dropdown and the weekly-pace slider — the goal-domain editors
 *  consumed by [GoalWeightSection]. They write through the caller's callbacks;
 *  persistence lives in the Goals flow. */
@Composable
internal fun GoalEditor(
    selected: GoalDirection?,
    onSelect: (GoalDirection?) -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = TextFieldDefaults.roundedShape,
) {
    DropdownSelector(
        options = GoalDirection.entries.map { it to stringResource(goalLabelRes(it)) }
            .toImmutableList(),
        selected = selected,
        onSelect = onSelect,
        modifier = modifier.fillMaxWidth(),
        label = stringResource(R.string.profile_goal),
        noneLabel = stringResource(R.string.profile_not_set),
        shape = shape,
    )
}

@Composable
internal fun WeightPaceEditor(
    magnitudeKg: Float,
    onMagnitudeChange: (Float) -> Unit,
    maxKg: Float = WeightPace.MAX_WEEKLY_KG,
) {
    val clamped = magnitudeKg.coerceIn(WeightPace.MIN_WEEKLY_KG, maxKg)
    // The pace reads in the app language's separator, like every other display number.
    val locale = uiLocale()
    Column(Modifier.fillMaxWidth()) {
        // Keyed on the range: switching goal direction can change maxKg mid-screen.
        val trackRange = WeightPace.MIN_WEEKLY_KG..maxKg
        val sliderState =
            remember(trackRange) { SliderState(value = clamped, trackRange = trackRange) }
        SideEffect(clamped) { if (sliderState.value != clamped) sliderState.value = clamped }
        val label = stringResource(R.string.profile_goal_pace)
        Slider(
            state = sliderState,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = label },
            onValueChange = { v ->
                // Quarter-step quantization: the thumb follows the snapped value.
                val snapped = (v * 20).roundToInt() / 20f
                sliderState.value = snapped
                onMagnitudeChange(snapped)
            },
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.profile_goal_pace_slower),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(
                    R.string.profile_goal_pace_value,
                    formatDecimal(clamped, locale),
                    stringResource(R.string.unit_kg),
                ),
                // Live number: tabular digits so dragging never jitters horizontally.
                style = FrankTextStyles.tabular(MaterialTheme.typography.labelLarge),
            )
            Text(
                stringResource(R.string.profile_goal_pace_faster),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
