package app.frank.nav

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.NavKey
import app.frank.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.Serializable

@Serializable
data object ChatListRoute : NavKey

@Serializable
data class ChatRoute(val id: String) : NavKey

@Serializable
data object HealthRoute : NavKey

@Serializable
data object MenuPlanRoute : NavKey

@Serializable
data object ShoppingListRoute : NavKey

@Serializable
data object RecipesRoute : NavKey

@Serializable
data object ProfileDetailRoute : NavKey

@Serializable
data object HealthConnectRoute : NavKey


@Serializable
data class RecipeDetailRoute(val id: String) : NavKey

@Serializable
data class MeasurementsRoute(val autoAdd: Boolean = false, val metric: String? = null) : NavKey

@Serializable
data class NutritionRoute(
    val date: String? = null,
    /** One-shot dialog to auto-open on entry: [NutritionOpenAction.WATER] or [NutritionOpenAction.MEAL]. */
    val openAction: String? = null,
) : NavKey

/** [NutritionRoute.openAction] values shared with the notification deep links. */
object NutritionOpenAction {
    const val WATER = "water"
    const val MEAL = "meal"
}

@Serializable
data object DiarySearchRoute : NavKey

@Serializable
data object GoalsRoute : NavKey

@Serializable
data object AnalyticsRoute : NavKey

@Serializable
data object BackupRoute : NavKey

@Serializable
data object RemindersRoute : NavKey

@Serializable
data object ProvidersListRoute : NavKey

@Serializable
data class ModelsPickerRoute(
    /** True when the picker was opened from a chat and picking returns there;
     *  from Settings/deep links the picker stays open on the chosen model. */
    val closeOnPick: Boolean = false,
) : NavKey

/** Picker selection callback: only a chat-opened picker returns on pick. */
internal fun ModelsPickerRoute.onModelPicked(goBack: () -> Unit) {
    if (closeOnPick) goBack()
}

@Serializable
data object AddProviderRoute : NavKey

@Serializable
data class ProviderDetailRoute(val id: String) : NavKey

@Serializable
data object PersonasRoute : NavKey

@Serializable
data class PersonaEditRoute(val id: String?) : NavKey

@Serializable
data object AppearanceRoute : NavKey

@Serializable
data object DiaryDataRoute : NavKey

@Serializable
data object DangerZoneRoute : NavKey

@Serializable
data object CoachMemoryRoute : NavKey

@Serializable
data object CoachRoute : NavKey

@Serializable
data object AboutRoute : NavKey

@Serializable
data object PrivacyPolicyRoute : NavKey

@Serializable
data object TermsRoute : NavKey

@Serializable
data object SettingsRoute : NavKey

@Serializable
data object OnboardingRoute : NavKey

internal data class TopLevelDestination(
    val route: NavKey,
    @StringRes val labelRes: Int,
    @DrawableRes val outlinedIcon: Int = 0,
    @DrawableRes val filledIcon: Int = 0,
)

private val CHAT_DESTINATION = TopLevelDestination(
    route = ChatListRoute,
    labelRes = R.string.chats_title,
    outlinedIcon = R.drawable.chat_outline,
    filledIcon = R.drawable.chat_fill,
)

private val HEALTH_DESTINATION = TopLevelDestination(
    route = HealthRoute,
    labelRes = R.string.health_title,
    // Monitor-heart, not favorite: this tab is the health hub, not bookmarks.
    outlinedIcon = R.drawable.monitor_heart_outline,
    filledIcon = R.drawable.monitor_heart_fill,
)

private val SETTINGS_DESTINATION = TopLevelDestination(
    route = SettingsRoute,
    labelRes = R.string.settings_title,
    outlinedIcon = R.drawable.settings_outline,
    filledIcon = R.drawable.settings_fill,
)

// The Health home owns the diary destination (its hero opens it); the bar stays
// three tabs wide.
internal val TOP_LEVEL_DESTINATIONS =
    listOf(CHAT_DESTINATION, HEALTH_DESTINATION, SETTINGS_DESTINATION)

/** The tab order is the direction the top-level transition travels. */
internal val TOP_LEVEL_ROUTE_ORDER: List<NavKey> =
    TOP_LEVEL_DESTINATIONS.map { it.route }

internal val DEFAULT_TOP_LEVEL_ROUTES: Set<NavKey> = TOP_LEVEL_ROUTE_ORDER.toSet()

/** Re-tap of the active top-level destination. The visible root scrolls back to
 *  its top (M3 navigation bar). Empty outside [AppNav], so previews and screen
 *  tests ignore it. */
internal val LocalTopLevelReselect = staticCompositionLocalOf<Flow<Unit>> { emptyFlow() }
