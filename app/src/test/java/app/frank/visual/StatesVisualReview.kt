package app.frank.visual

import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.frank.householdui.MenuPlanScreen
import app.frank.householdui.MenuPlanScreenDeps
import app.frank.householdui.RecipesScreen
import app.frank.householdui.RecipesScreenDeps
import app.frank.householdui.ShoppingListScreen
import app.frank.householdui.ShoppingListScreenDeps
import app.frank.healthconnect.ChangeTokens
import app.frank.healthconnect.CycleTrackingPort
import app.frank.healthconnect.HealthConnectAvailability
import app.frank.healthconnect.HealthConnectController
import app.frank.healthconnect.HealthConnectPrefsPort
import app.frank.healthconnect.HealthConnectScreen
import app.frank.healthconnect.HealthConnectScreenDeps
import app.frank.healthconnect.HealthConnectSync
import app.frank.healthconnect.HealthConnectTypes
import app.frank.models.ModelsSectionContent
import app.frank.nutritionui.NutritionScreen
import app.frank.nutritionui.NutritionScreenDeps
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The real empty / loading / failure surfaces, captured once each. Only states
 * the shipped UI actually has: models has a validating/failed pair, Health
 * Connect has its sealed availability states, the household panes and the diary
 * have empty placeholders. Screens without a loading state (data arrives with
 * the store read) are deliberately not faked here.
 *
 * Opt-in like the rest of the pack (see [VisualReviewGate]).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class StatesVisualReview {

    @get:Rule
    val rule = createComposeRule()

    // Models

    @Test
    fun `models empty without providers`() {
        rule.setContent {
            ReviewChrome { ModelsSectionContent(unified = persistentListOf()) }
        }
        rule.snap("models_empty")
    }

    @Test
    fun `models validating`() {
        rule.setContent {
            ReviewChrome {
                ModelsSectionContent(
                    unified = persistentListOf(),
                    hasConnections = true,
                    validating = true,
                )
            }
        }
        rule.snap("models_validating")
    }

    @Test
    fun `models failed with retry`() {
        rule.setContent {
            ReviewChrome {
                ModelsSectionContent(
                    unified = persistentListOf(),
                    hasConnections = true,
                    failed = true,
                )
            }
        }
        rule.snap("models_failed")
    }

    // Health Connect availability states. The permission-denied surface comes
    // from the view model: availability AVAILABLE with zero granted permissions.
    private fun hcController(
        availability: HealthConnectAvailability,
        granted: Set<String> = HealthConnectTypes.read,
    ): HealthConnectController =
        object : HealthConnectController {
            override val prefs: HealthConnectPrefsPort = object : HealthConnectPrefsPort {
                override var autoSync: Boolean = true
                override var exportEnabled: Boolean = false
                override var lastSyncIso: String? = null
                override var lastSyncZone: String? = null
                override var lastEnabledMetrics: Set<String>? = null
                override var changeTokens: ChangeTokens? = null
                override var historyImported: Boolean = false
                override var lastExportVerifyIso: String? = null

                override suspend fun readExportLedger(): Map<String, String> = emptyMap()

                override suspend fun writeExportLedger(ledger: Map<String, String>) = Unit
            }

            override val cycle: CycleTrackingPort = object : CycleTrackingPort {
                override var enabled: Boolean = false
                override var periodStartsIso: List<String> = emptyList()
                override var flowLogIso: List<String> = emptyList()
            }

            override fun availability(): HealthConnectAvailability = availability

            override suspend fun grantedPermissions(): Set<String> = granted
            override suspend fun syncNow(): HealthConnectSync.SyncResult =
                HealthConnectSync.SyncResult(imported = 3, updated = 1)

            override fun openInStore() {}
        }

    @Test
    fun `health connect unavailable`() {
        val repo = nutritionRepo()
        seedWeightHistory(repo, days = 6)
        rule.setContent {
            ReviewChrome {
                HealthConnectScreen(
                    onBack = {},
                    onOpenMetric = {},
                    deps = HealthConnectScreenDeps(repo, hcController(HealthConnectAvailability.UNAVAILABLE)),
                )
            }
        }
        rule.snap("healthconnect_unavailable")
    }

    @Test
    fun `health connect without permission`() {
        val repo = nutritionRepo()
        seedWeightHistory(repo, days = 6)
        rule.setContent {
            ReviewChrome {
                HealthConnectScreen(
                    onBack = {},
                    onOpenMetric = {},
                    deps = HealthConnectScreenDeps(
                        repo,
                        hcController(HealthConnectAvailability.AVAILABLE, granted = emptySet()),
                    ),
                )
            }
        }
        rule.snap("healthconnect_no_permission")
    }

    // Empty lists

    @Test
    fun `menu plan empty`() {
        rule.setContent {
            ReviewChrome { MenuPlanScreen(onBack = {}, deps = MenuPlanScreenDeps(householdRepo())) }
        }
        rule.snap("menu_plan_empty")
    }

    @Test
    fun `recipes empty`() {
        rule.setContent {
            ReviewChrome { RecipesScreen(onOpenRecipe = {}, deps = RecipesScreenDeps(householdRepo())) }
        }
        rule.snap("recipes_empty")
    }

    @Test
    fun `shopping list empty`() {
        rule.setContent {
            ReviewChrome { ShoppingListScreen(onBack = {}, deps = ShoppingListScreenDeps(householdRepo())) }
        }
        rule.snap("shopping_empty")
    }

    @Test
    fun `diary empty day`() {
        val repo = nutritionRepo()
        repo.setGoals {
            it.copy(
                dailyCalories = 2100.0,
                dailyProteinG = 140.0,
                dailyCarbsG = 230.0,
                dailyFatG = 70.0,
                dailyWaterMl = 2500,
            )
        }
        rule.setContent {
            ReviewChrome { NutritionScreen(onBack = {}, deps = NutritionScreenDeps(repo)) }
        }
        rule.snap("diary_empty_day")
    }
}
