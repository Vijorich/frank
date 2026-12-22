package app.frank.householdui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import app.frank.household.HouseholdRepository
import app.frank.household.HouseholdStore
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionStore
import app.frank.preview.previewConnectionRegistry
import app.frank.preview.previewDatabase
import app.frank.preview.previewScope
import app.frank.ui.FrankTheme

/** Previews for the four household screens: real stores on the
 *  preview-only database, so the panes render their actual read-model states. */
private fun previewHouseholdRepo(): HouseholdRepository =
    HouseholdRepository(HouseholdStore(previewDatabase(), previewScope()))

private fun previewNutritionRepo(): NutritionRepository =
    NutritionRepository(NutritionStore(previewDatabase(), previewScope()))

@Preview(showBackground = true)
@Composable
private fun MenuPlanScreenPreview() {
    FrankTheme {
        val deps = remember {
            MenuPlanScreenDeps(
                previewHouseholdRepo(),
                nutritionRepo = previewNutritionRepo(),
                zone = { java.time.ZoneId.of("UTC") },
            )
        }
        MenuPlanScreen(deps = deps)
    }
}

@Preview(showBackground = true)
@Composable
private fun ShoppingListScreenPreview() {
    FrankTheme {
        val deps = remember { ShoppingListScreenDeps(previewHouseholdRepo()) }
        ShoppingListScreen(deps = deps)
    }
}

@Preview(showBackground = true)
@Composable
private fun RecipesScreenPreview() {
    FrankTheme {
        val deps = remember { RecipesScreenDeps(previewHouseholdRepo()) }
        RecipesScreen(onOpenRecipe = {}, deps = deps)
    }
}

@Preview(showBackground = true)
@Composable
private fun RecipeDetailScreenPreview() {
    FrankTheme {
        val deps = remember {
            RecipeDetailScreenDeps(
                previewHouseholdRepo(),
                zone = { java.time.ZoneId.of("UTC") },
            )
        }
        RecipeDetailScreen(recipeId = "preview", onBack = {}, deps = deps)
    }
}

@Preview(showBackground = true)
@Composable
private fun CoachMemoryScreenPreview() {
    FrankTheme {
        val deps = remember {
            app.frank.settings.CoachMemoryScreenDeps(previewNutritionRepo())
        }
        app.frank.settings.CoachMemoryScreen(onBack = {}, deps = deps)
    }
}

@Preview(showBackground = true)
@Composable
private fun ConnectionsScreenPreview() {
    FrankTheme {
        val ctx = LocalContext.current
        val deps = remember {
            app.frank.providers.ProvidersScreenDeps(
                previewConnectionRegistry(ctx),
                app.frank.models.ModelSelection(ctx),
            )
        }
        app.frank.providers.ProvidersListScreen(deps = deps)
    }
}
