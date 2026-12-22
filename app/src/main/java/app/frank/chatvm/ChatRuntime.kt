package app.frank.chatvm

import app.frank.StringsResolver
import app.frank.connections.ConnectionRegistry
import app.frank.context.ContextSettings
import app.frank.health.HealthProfileRepository
import app.frank.household.HouseholdToolExecutor
import app.frank.models.ModelSelection
import app.frank.nutrition.LocalWeeklySummary
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionToolExecutor
import app.frank.personas.PersonaRepository
import app.frank.settings.UiPrefs

data class ChatRuntime(
    val registry: ConnectionRegistry,
    val personaRepo: PersonaRepository,
    val chatSettings: ChatSettings,
    val localWeeklySummary: LocalWeeklySummary,
    val nutritionTools: NutritionToolExecutor,
    val nutritionRepo: NutritionRepository,
    val householdTools: HouseholdToolExecutor,
    val modelSelection: ModelSelection,
    val healthProfileRepo: HealthProfileRepository,
    val contextSettings: ContextSettings,
    val uiPrefs: UiPrefs,
    /** No default on purpose: every turn's user-facing error text goes through this
     *  resolver, so wiring must inject the real one ([app.frank.di.AppGraph.strings]).
     *  A [StringsResolver.placeholder] default would turn a missing provider into
     *  numeric error strings instead of a wiring failure. */
    val strings: StringsResolver,
)
