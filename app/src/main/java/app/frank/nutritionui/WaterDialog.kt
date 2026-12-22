@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.nutritionui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import app.frank.R
import app.frank.nutrition.NutritionRepository
import app.frank.ui.AppAdaptiveSheet
import app.frank.ui.AppButton
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.Dimens
import app.frank.ui.ErrorInline
import app.frank.ui.FlexibleSelector
import app.frank.ui.FrankTextStyles
import app.frank.ui.heading
import app.frank.ui.WavyTrack
import app.frank.ui.nutritionSeries
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import app.frank.nutrition.logManualWater
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.time.ZoneId

@Composable
internal fun WaterDialog(
    repo: NutritionRepository,
    zone: ZoneId,
    date: String,
    dayWaterMl: Int,
    goalMl: Int?,
    onDismiss: () -> Unit,
) {
    val presets = persistentListOf(250, 500, 750)
    val valueState = rememberSaveable(saver = TextFieldState.Saver) {
        TextFieldState(presets.first().toString())
    }
    val value = valueState.text.toString()
    val parsed = value.toIntOrNull()?.takeIf { it in 1..100_000 }
    var saveError by remember { mutableStateOf(false) }
    // A bottom sheet, matching the breakdown sheet the sibling FAB action opens —
    // water is a compact quick action, not a fullscreen form like the meal dialog.
    AppAdaptiveSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                // Keep the Add row reachable while the amount field's keyboard is up:
                // the padding must lift the viewport, not pad scrollable space, so it
                // sits before verticalScroll.
                .imePadding()
                .verticalScroll(rememberScrollState())
                .testTag("waterSheet")
                .padding(horizontal = Dimens.space24)
                .padding(bottom = Dimens.space16),
        ) {
            Text(
                stringResource(R.string.nutrition_add_water),
                // titleMedium like every other sheet header (BreakdownSheet et al.);
                // the one-line constraint is what TitleOneLineTest models.
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heading(),
            )
            Spacer(Modifier.height(Dimens.space16))
            WaterDialogBody(
                state = valueState,
                dayWaterMl = dayWaterMl,
                goalMl = goalMl,
                presets = presets,
            )
            Spacer(Modifier.height(Dimens.space16))
            if (saveError) {
                ErrorInline(message = stringResource(R.string.nutrition_save_failed))
                Spacer(Modifier.height(Dimens.space8))
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                AppButton(
                    onClick = {
                        val ok = parsed?.let { amount ->
                            runCatching { logManualWater(repo, zone, date, amount) }.isSuccess
                        } ?: false
                        if (ok) onDismiss() else saveError = true
                    },
                    enabled = parsed != null,
                    modifier = Modifier.testTag("waterSheetAdd"),
                ) { Text(stringResource(R.string.action_add)) }
            }
        }
    }
}

@Composable
internal fun WaterDialogBody(
    state: TextFieldState,
    dayWaterMl: Int,
    goalMl: Int?,
    presets: ImmutableList<Int>,
) {
    val value = state.text.toString()
    val parsed = value.toIntOrNull()?.takeIf { it in 1..100_000 }
    val invalid = value.isNotBlank() && parsed == null
    val goal = goalMl?.takeIf { it > 0 }
    val projected = dayWaterMl + (parsed ?: 0)
    val projectedText = if (goal != null) {
        projected.toString()
    } else {
        stringResource(R.string.water_projected_bare, projected)
    }
    val goalWithUnit = goal?.let { stringResource(R.string.value_ml, it.toString()) }
    val goalText = goalWithUnit
    val spokenValue = goalWithUnit?.let {
        stringResource(R.string.nutrition_goal_spoken, it)
    }?.let { "$projectedText $it" } ?: projectedText
    // The sheet's outer column already scrolls; an inner scrollable would nest
    // scroll gestures and swallow keyboard-inset padding for the Add row below.
    Column {
        Row(
            Modifier.semantics(mergeDescendants = true) {
                contentDescription = spokenValue
            },
        ) {
            Text(
                projectedText,
                style = FrankTextStyles.rowValue(MaterialTheme.typography),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.alignByBaseline(),
            )
            if (goalText != null) {
                Spacer(Modifier.width(Dimens.space8))
                Text(
                    goalText,
                    style = FrankTextStyles.tabular(MaterialTheme.typography.bodyMedium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        Spacer(Modifier.height(Dimens.space4))
        WavyTrack(
            targetProgress = if (goal != null) projected.toFloat() / goal else 0f,
            color = nutritionSeries().water,
            // Hydration is a minimum: a projection past the goal is success and
            // keeps the track colour — error is for exceeded ceilings only (§3.1).
            isOver = false,
            // Typed and preset edits are direct input: keep the projection under the caret.
            animate = false,
        )
        Spacer(Modifier.height(Dimens.space8))
        FlexibleSelector(
            options = presets.map { it to it.toString() }.toImmutableList(),
            selected = parsed?.takeIf { it in presets },
            onSelect = { q -> state.setTextAndPlaceCursorAtEnd(q.toString()) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Dimens.space8))
        AppTextField(
            state = state,
            label = stringResource(R.string.water_amount_label),
            suffix = { Text(stringResource(R.string.unit_ml)) },
            isError = invalid,
            supportingText = if (invalid) stringResource(R.string.water_amount_error) else null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("waterAmountField"),
        )
    }
}

