package app.frank.nutritionui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.nutrition.GRAMS_PER_LB
import app.frank.nutrition.GoalsAdvice
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.unitLabels
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppTextButton
import app.frank.ui.DataPanel
import app.frank.ui.Dimens
import app.frank.ui.heading
import app.frank.ui.uiLocale
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

@Composable
internal fun GoalsAdviceCard(
    advice: GoalsAdvice,
    /** The user's display weight unit (`kg` / `lb`): the change is converted into
     *  it, so the sentence never quotes kilograms to a pound user. */
    weightUnit: String,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when (advice) {
        is GoalsAdvice.Recalibrate -> stringResource(R.string.goals_advice_recalibrate_title)
        is GoalsAdvice.Plateau -> stringResource(R.string.goals_advice_plateau_title)
    }
    val body = when (advice) {
        is GoalsAdvice.Recalibrate -> {
            val labels = unitLabels()
            val change = if (weightUnit == "kg") {
                advice.weightChangeKg
            } else {
                // grams per pound: the stored change is kilograms.
                advice.weightChangeKg * 1000.0 / GRAMS_PER_LB
            }
            // The common case is a loss, so the figure wears the same typographic
            // minus as every other signed delta. The sign follows the rounded
            // one-decimal display value: a change that rounds to zero stays
            // unsigned.
            val shown = BigDecimal.valueOf(change).setScale(1, RoundingMode.HALF_UP)
            val sign = when (shown.signum()) {
                1 -> "+"
                -1 -> "\u2212"
                else -> ""
            }
            stringResource(
                R.string.goals_advice_recalibrate_text,
                sign + formatQuantity(abs(change), uiLocale()),
                labels.weight(weightUnit),
                advice.weeksSinceSet,
            )
        }

        is GoalsAdvice.Plateau ->
            if (advice.suggestedKcalDelta < 0) {
                stringResource(
                    R.string.goals_advice_plateau_text_lose,
                    abs(advice.suggestedKcalDelta)
                )
            } else {
                stringResource(R.string.goals_advice_plateau_text_gain, advice.suggestedKcalDelta)
            }
    }
    val applyLabel = stringResource(
        if (advice is GoalsAdvice.Plateau) R.string.goals_advice_apply_plateau
        else R.string.goals_advice_apply_recalc,
    )
    DataPanel(modifier = Modifier.testTag("goals-advisor-card")) {
        Text(
            title,
            style = MaterialTheme.typography.titleMediumEmphasized,
            modifier = Modifier.heading(),
        )
        Spacer(Modifier.height(Dimens.space4))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Dimens.space8))
        // Dismissive action before the confirming one (dialog order); the card's one
        // goal is applying the advice, so Apply is the only emphasized button. Bare
        // action rows end-align the pair on the shared panel edge.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space8, Alignment.End),
        ) {
            AppTextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("goals-advisor-dismiss")
            ) {
                Text(stringResource(R.string.goals_advice_dismiss))
            }
            AppFilledTonalButton(
                onClick = onApply,
                modifier = Modifier.testTag("goals-advisor-apply")
            ) {
                Text(applyLabel)
            }
        }
    }
}
