package app.frank.onboarding

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.goals.GoalFieldsColumn
import app.frank.goals.GoalForm
import app.frank.goals.GoalInputsSection
import app.frank.goals.GoalWeightSection
import app.frank.ui.Dimens
import app.frank.ui.heading

@Composable
internal fun NutritionGoalsStep(
    form: GoalForm,
    onValidChange: (Boolean) -> Unit,
) {
    // Both are synchronous: seeding is idempotent and validity is a pure read of the
    // draft. SideEffect keeps them off the coroutine machinery.
    SideEffect(Unit) { form.seedIfEmpty() }
    SideEffect(
        form.calories,
        form.protein,
        form.carbs,
        form.fat,
        form.water,
        form.hasInvalidFields(),
    ) {
        onValidChange(form.readyToCommit())
    }

    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.space16)
        ) {
            Text(
                stringResource(R.string.onb_goals_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.heading(),
            )
            Spacer(Modifier.height(Dimens.space8))
            Text(
                stringResource(R.string.onb_goals_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Dimens.space16))
            GoalWeightSection(form)
        }
        Spacer(Modifier.height(Dimens.space16))
        GoalFieldsColumn(form)
        GoalInputsSection(form)
    }
}
