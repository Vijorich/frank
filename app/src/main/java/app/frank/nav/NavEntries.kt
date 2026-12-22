package app.frank.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import app.frank.R
import app.frank.chat.ChatListScreen
import app.frank.chat.ChatScreen
import app.frank.health.HealthScreen
import app.frank.health.ProfileDetailScreen
import app.frank.healthconnect.HealthConnectScreen
import app.frank.householdui.MenuPlanScreen
import app.frank.householdui.RecipeDetailScreen
import app.frank.householdui.RecipesScreen
import app.frank.householdui.ShoppingListScreen
import app.frank.notify.RemindersScreen
import app.frank.nutritionui.AnalyticsScreen
import app.frank.nutritionui.BackupScreen
import app.frank.nutritionui.DiarySearchScreen
import app.frank.nutritionui.GoalsEditorScreen
import app.frank.nutritionui.MeasurementsScreen
import app.frank.nutritionui.NutritionScreen
import app.frank.onboarding.OnboardingScreen
import app.frank.personas.PersonaEditScreen
import app.frank.personas.PersonasScreen
import app.frank.providers.AddProviderScreen
import app.frank.providers.ModelsPickerScreen
import app.frank.providers.ProviderDetailScreen
import app.frank.providers.ProvidersListScreen
import app.frank.settings.AboutScreen
import app.frank.settings.AppearanceScreen
import app.frank.settings.CoachMemoryScreen
import app.frank.settings.CoachScreen
import app.frank.settings.DangerZoneScreen
import app.frank.settings.DiaryDataScreen
import app.frank.settings.LegalDocument
import app.frank.settings.LegalScreen
import app.frank.settings.SettingsScreen
import app.frank.ui.Dimens
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private const val CHAT_SCENE_KEY = "chats"
private const val PROVIDERS_SCENE_KEY = "providers"
private const val PERSONAS_SCENE_KEY = "personas"

@Composable
private fun AppNavDeps.aiFeaturesEnabled(): Boolean {
    val prefs = uiPrefs ?: return true
    val enabled by prefs.aiFeaturesEnabled.collectAsStateWithLifecycle()
    return enabled
}

/** The app's single entry table: every route key maps to its screen and callbacks. */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
internal fun appEntryProvider(
    deps: AppNavDeps,
    navigatorState: State<Navigator>,
    navigationState: NavigationState,
): (NavKey) -> NavEntry<NavKey> = entryProvider {
    // The 520dp list pane fits full chat titles beside the inline time and
    // overflow action; the detail pane keeps the remaining width at 1280dp.
    entry<ChatListRoute>(
        metadata = ListDetailSceneStrategy.listPane(
            sceneKey = CHAT_SCENE_KEY,
            detailPlaceholder = { PanePlaceholder(stringResource(R.string.listdetail_pick_chat), R.drawable.chat_fill) },
        ) + ListDetailSceneStrategy.preferredPaneSize(width = 520.dp) + TAB_ROOT_METADATA
    ) {
        ChatListScreen(
            onOpenChat = { navigatorState.value.navigate(ChatRoute(it)) },
            selectedChatId = (navigationState.currentKey as? ChatRoute)?.id,
        )
    }
    entry<ChatRoute>(metadata = ListDetailSceneStrategy.detailPane(sceneKey = CHAT_SCENE_KEY)) { key ->
        ChatScreen(
            chatId = key.id,
            deps = deps.chatScreenDeps,
            // The popped route is already off the back stack while its pane stays
            // composed through the exit transition: the empty-chat cleanup the pop
            // triggers must not read as "deleted elsewhere" and pop a second time.
            routeOnStack = {
                navigationState.backStacks.values.any { s ->
                    s.any { it is ChatRoute && it.id == key.id }
                }
            },
            onBack = { navigatorState.value.goBack() },
            onOpenProviders = { navigatorState.value.navigate(ProvidersListRoute) },
            onOpenModels = { navigatorState.value.navigate(ModelsPickerRoute(closeOnPick = true)) },
            onOpenPersonas = { navigatorState.value.navigate(PersonasRoute) },
            onOpenProfile = { navigatorState.value.navigate(ProfileDetailRoute) },
            onOpenGoals = { navigatorState.value.navigate(GoalsRoute) },
            onOpenMemory = { navigatorState.value.navigate(CoachMemoryRoute) },
            onOpenDiary = { date -> navigatorState.value.navigate(NutritionRoute(date)) },
            onOpenAnalytics = { navigatorState.value.navigate(AnalyticsRoute) },
            onOpenShoppingList = { navigatorState.value.navigate(ShoppingListRoute) },
            onOpenMeasurements = { navigatorState.value.navigate(MeasurementsRoute()) },
        )
    }
    entry<MenuPlanRoute> {
        MenuPlanScreen(
            onBack = { navigatorState.value.goBack() },
            pendingPlanUndo = navigationState.pendingPlanUndo.value,
            onPlanUndoShown = { navigationState.pendingPlanUndo.value = null },
        )
    }
    entry<ShoppingListRoute> {
        ShoppingListScreen(
            onBack = { navigatorState.value.goBack() },
        )
    }
    entry<RecipesRoute> {
        RecipesScreen(
            onBack = { navigatorState.value.goBack() },
            onOpenRecipe = { navigatorState.value.navigate(RecipeDetailRoute(it)) },
            pendingRecipeUndo = navigationState.pendingRecipeUndo.value,
            onRecipeUndoShown = { navigationState.pendingRecipeUndo.value = null },
        )
    }
    entry<HealthRoute>(metadata = TAB_ROOT_METADATA + ENERGY_HERO_ROUTE_METADATA) {
        HealthScreen(
            onOpenProfile = { navigatorState.value.navigate(ProfileDetailRoute) },
            onOpenGoals = { navigatorState.value.navigate(GoalsRoute) },
            onOpenMeasurements = { navigatorState.value.navigate(MeasurementsRoute()) },
            onOpenNutrition = { navigatorState.value.navigate(NutritionRoute()) },
            onOpenAnalytics = { navigatorState.value.navigate(AnalyticsRoute) },
            onOpenMenuPlan = { navigatorState.value.navigate(MenuPlanRoute) },
            onOpenShoppingList = { navigatorState.value.navigate(ShoppingListRoute) },
            onOpenRecipes = { navigatorState.value.navigate(RecipesRoute) },
            onOpenHealthConnect = { navigatorState.value.navigate(HealthConnectRoute) },
        )
    }
    entry<ProfileDetailRoute> {
        ProfileDetailScreen(
            onBack = { navigatorState.value.goBack() },
            onOpenGoals = { navigatorState.value.navigate(GoalsRoute) },
        )
    }
    entry<HealthConnectRoute> {
        HealthConnectScreen(
            onBack = { navigatorState.value.goBack() },
            onOpenMetric = { kind -> navigatorState.value.navigate(MeasurementsRoute(metric = kind.name)) },
        )
    }
    entry<RecipeDetailRoute> { key ->
        RecipeDetailScreen(
            recipeId = key.id,
            onBack = { navigatorState.value.goBack() },
            onPlanned = { marks ->
                // This screen pops right away and its snackbar host with it: park the
                // undo for the destination pane, where the planned slot is visible.
                navigationState.pendingPlanUndo.value = marks
                if (navigationState.currentKey == key) navigatorState.value.goBack()
                navigatorState.value.navigate(MenuPlanRoute)
            },
            onDeleted = { deleted ->
                // Same hand-off for deletes: the undo snackbar must outlive this
                // screen, so the recipes list (where the row vanished) hosts it.
                navigationState.pendingRecipeUndo.value = deleted
                if (navigationState.currentKey == key) navigatorState.value.goBack()
            },
        )
    }
    entry<MeasurementsRoute> { key ->
        MeasurementsScreen(
            onBack = { navigatorState.value.goBack() },
            autoAdd = key.autoAdd,
            initialMetric = key.metric?.let {
                runCatching {
                    app.frank.nutrition.MetricKind.valueOf(
                        it
                    )
                }.getOrNull()
            },
        )
    }
    entry<NutritionRoute>(metadata = ENERGY_HERO_ROUTE_METADATA) { key ->
        val aiEnabled = deps.aiFeaturesEnabled()
        NutritionScreen(
            // The diary is never a tab root: a date-scoped deep link or a push
            // from Health always has somewhere to go back to.
            onBack = { navigatorState.value.goBack() },
            onOpenDiarySearch = { navigatorState.value.navigate(DiarySearchRoute) },
            // The meal dialog's "estimate by photo" hand-off: the draft (with the
            // photo) rides the same one-shot bridge a reminder deep link uses, and
            // landing on the chat list lets it claim the request and create the chat.
            // Hidden when AI features are off: the chat cannot be reached.
            onEstimateByPhoto = if (aiEnabled) {
                { draft, photoUri, photoTempPath ->
                    app.frank.chat.PendingChatDraft.offer(
                        draft,
                        app.frank.chat.PendingChatPhoto(photoUri, photoTempPath),
                    )
                    navigatorState.value.land(ChatListRoute)
                }
            } else {
                null
            },
            initialDate = key.date,
            initialOpenAction = key.openAction,
        )
    }
    entry<DiarySearchRoute> {
        DiarySearchScreen(
            onBack = { navigatorState.value.goBack() },
            onOpenDate = { date -> navigatorState.value.navigate(NutritionRoute(date)) },
        )
    }
    entry<GoalsRoute> { GoalsEditorScreen(onBack = { navigatorState.value.goBack() }) }
    entry<AnalyticsRoute> {
        AnalyticsScreen(
            onBack = { navigatorState.value.goBack() },
            onOpenDiary = { navigatorState.value.navigate(NutritionRoute()) },
        )
    }
    entry<BackupRoute> { BackupScreen(onBack = { navigatorState.value.goBack() }) }
    entry<ProvidersListRoute>(
        metadata = ListDetailSceneStrategy.listPane(
            sceneKey = PROVIDERS_SCENE_KEY,
            detailPlaceholder = { PanePlaceholder(stringResource(R.string.listdetail_pick_connection), R.drawable.memory) },
        )
    ) {
        ProvidersListScreen(
            onBack = { navigatorState.value.goBack() },
            onOpenDetail = { navigatorState.value.navigate(ProviderDetailRoute(it)) },
            onAddProvider = { navigatorState.value.navigate(AddProviderRoute) },
            selectedProviderId = (navigationState.currentKey as? ProviderDetailRoute)?.id,
        )
    }
    entry<ProviderDetailRoute>(
        metadata = ListDetailSceneStrategy.detailPane(sceneKey = PROVIDERS_SCENE_KEY)
    ) { key ->
        ProviderDetailScreen(id = key.id, onBack = { navigatorState.value.goBack() })
    }
    entry<AddProviderRoute> { AddProviderScreen(onBack = { navigatorState.value.goBack() }) }
    entry<ModelsPickerRoute> { route ->
        ModelsPickerScreen(
            onBack = { navigatorState.value.goBack() },
            onPicked = { route.onModelPicked { navigatorState.value.goBack() } },
            onAddConnection = { navigatorState.value.navigate(AddProviderRoute) },
        )
    }
    entry<PersonasRoute>(
        metadata = ListDetailSceneStrategy.listPane(
            sceneKey = PERSONAS_SCENE_KEY,
            detailPlaceholder = { PanePlaceholder(stringResource(R.string.listdetail_pick_persona), R.drawable.person) },
        )
    ) {
        PersonasScreen(
            onAddPersona = { navigatorState.value.navigate(PersonaEditRoute(null)) },
            onEditPersona = { navigatorState.value.navigate(PersonaEditRoute(it)) },
            onBack = { navigatorState.value.goBack() },
            editingPersonaId = (navigationState.currentKey as? PersonaEditRoute)?.id,
        )
    }
    entry<PersonaEditRoute>(
        metadata = ListDetailSceneStrategy.detailPane(sceneKey = PERSONAS_SCENE_KEY)
    ) { key ->
        PersonaEditScreen(personaId = key.id, onBack = { navigatorState.value.goBack() })
    }
    entry<AppearanceRoute> { AppearanceScreen(onBack = { navigatorState.value.goBack() }) }
    entry<CoachRoute> {
        CoachScreen(
            onBack = { navigatorState.value.goBack() },
            onOpenPersonas = { navigatorState.value.navigate(PersonasRoute) },
            onOpenCoachMemory = { navigatorState.value.navigate(CoachMemoryRoute) },
        )
    }
    entry<CoachMemoryRoute> { CoachMemoryScreen(onBack = { navigatorState.value.goBack() }) }
    entry<AboutRoute> {
        AboutScreen(
            onBack = { navigatorState.value.goBack() },
            onOpenPrivacy = { navigatorState.value.navigate(PrivacyPolicyRoute) },
            onOpenTerms = { navigatorState.value.navigate(TermsRoute) },
        )
    }
    entry<PrivacyPolicyRoute> {
        LegalScreen(LegalDocument.PRIVACY, onBack = { navigatorState.value.goBack() })
    }
    entry<TermsRoute> {
        LegalScreen(LegalDocument.TERMS, onBack = { navigatorState.value.goBack() })
    }
    entry<DiaryDataRoute> {
        DiaryDataScreen(
            onBack = { navigatorState.value.goBack() },
        )
    }
    entry<DangerZoneRoute> {
        DangerZoneScreen(
            onBack = { navigatorState.value.goBack() },
            aiFeaturesEnabled = deps.aiFeaturesEnabled(),
        )
    }
    entry<RemindersRoute> {
        RemindersScreen(
            onBack = { navigatorState.value.goBack() },
            aiFeaturesEnabled = deps.aiFeaturesEnabled(),
        )
    }
    entry<SettingsRoute>(metadata = TAB_ROOT_METADATA) {
        val aiEnabled = deps.aiFeaturesEnabled()
        SettingsScreen(
            onOpenAppearance = { navigatorState.value.navigate(AppearanceRoute) },
            onOpenCoach = { navigatorState.value.navigate(CoachRoute) },
            onOpenProviders = { navigatorState.value.navigate(ProvidersListRoute) },
            onOpenModels = { navigatorState.value.navigate(ModelsPickerRoute()) },
            onOpenDiaryData = { navigatorState.value.navigate(DiaryDataRoute) },
            onOpenBackup = { navigatorState.value.navigate(BackupRoute) },
            onOpenReminders = { navigatorState.value.navigate(RemindersRoute) },
            onOpenDangerZone = { navigatorState.value.navigate(DangerZoneRoute) },
            onOpenHealthConnect = { navigatorState.value.navigate(HealthConnectRoute) },
            onOpenAbout = { navigatorState.value.navigate(AboutRoute) },
            aiFeaturesEnabled = aiEnabled,
            onSetAiFeaturesEnabled = { enabled ->
                deps.onSetAiFeaturesEnabled?.invoke(enabled)
                    ?: deps.uiPrefs?.setAiFeaturesEnabled(enabled)
            },
        )
    }
    entry<OnboardingRoute>(metadata = ONBOARDING_METADATA) {
        OnboardingScreen(onDone = { navigatorState.value.completeOnboarding() })
    }
}

@Composable
private fun PanePlaceholder(text: String, iconRes: Int) {
    // The icon must signify the scene it marks: a chat bubble over "Select an AI
    // connection" signals the wrong destination (an icon that mis-signifies is
    // worse than none).
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                ImageVector.vectorResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(Dimens.progressIndicatorSize),
            )
            Spacer(Modifier.height(Dimens.space8))
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = Dimens.space16),
            )
        }
    }
}
