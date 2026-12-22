package app.frank.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import app.frank.health.HealthProfileRepository
import app.frank.health.HealthProfileStore
import app.frank.models.ModelSelection
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionStore
import app.frank.preview.previewConnectionRegistry
import app.frank.providers.AddProviderViewModel
import app.frank.providers.ProvidersScreenDeps
import app.frank.settings.UiPrefs
import app.frank.ui.FrankTheme

@Preview(showBackground = true)
@Composable
private fun OnboardingScreenPreview() {
    FrankTheme {
        val context = LocalContext.current
        val db = remember { app.frank.preview.previewDatabase() }
        // The wizard's provider step reuses the settings form: wire its deps here
        // too, so the preview never reaches for the process graph.
        val providerDeps = remember {
            ProvidersScreenDeps(
                registry = previewConnectionRegistry(context),
                modelSelection = ModelSelection(context),
            )
        }
        val deps = remember {
            OnboardingScreenDeps(
                registry = providerDeps.registry,
                modelSelection = providerDeps.modelSelection,
                healthProfileRepo = HealthProfileRepository(HealthProfileStore(db)),
                nutritionRepo = NutritionRepository(NutritionStore(db)),
                uiPrefs = UiPrefs.get(context),
                exit = { _ -> },
            )
        }
        OnboardingScreen(
            onDone = {},
            deps = deps,
            providerVm = remember { AddProviderViewModel(providerDeps) },
        )
    }
}
