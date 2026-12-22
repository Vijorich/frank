package app.frank.nutritionui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import app.frank.goals.GoalForm
import app.frank.health.HealthProfileRepository
import app.frank.health.HealthProfileStore
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionStore
import app.frank.ui.FrankTheme
import java.time.LocalDate

@Preview(showBackground = true)
@Composable
private fun GoalsEditorContentPreview() {
    FrankTheme {
        val context = androidx.compose.ui.platform.LocalContext.current
        val db = remember { app.frank.preview.previewDatabase() }
        val form = remember {
            GoalForm(
                NutritionRepository(NutritionStore(db)),
                HealthProfileRepository(HealthProfileStore(db)),
            ) { LocalDate.now() }
        }
        GoalsEditorContent(
            state = GoalsEditorUiState(dirty = true, saveEnabled = true),
            form = form,
        )
    }
}
