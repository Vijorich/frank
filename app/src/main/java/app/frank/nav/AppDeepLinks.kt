package app.frank.nav

import app.frank.providers.ConnectionsSection

/** Human-readable path to the backup screen. Single source of truth for the backup README and tool texts.
 *  English-only on purpose: it is embedded in digest-pinned tool schemas and result texts,
 *  so it must not follow the UI locale. It duplicates the UI labels of the path
 *  (`R.string.settings_title`, `R.string.backup_title`); `AppDeepLinksTest` guards the drift. */
const val BACKUP_NAV_HINT: String = "Settings \u2192 Data and backup"

object AppDeepLinks {

    sealed interface Target {
        data object Settings : Target
        data object Personas : Target
        data class Connections(val section: ConnectionsSection) : Target
        data object Health : Target
        data object HealthConnect : Target
        data object Nutrition : Target
        data object Water : Target
        data object Meal : Target
        data object Goals : Target
        data object Analytics : Target
        data object Measurements : Target

        data object Weight : Target
        data object Reminders : Target
        data object Backup : Target
        data class ChatList(val draft: String? = null) : Target
    }

    private val SEGMENTS: Map<String, Target> = mapOf(
        "settings" to Target.Settings,
        "personas" to Target.Personas,
        "providers" to Target.Connections(ConnectionsSection.PROVIDERS),
        "models" to Target.Connections(ConnectionsSection.MODELS),
        "health" to Target.Health,
        "healthconnect" to Target.HealthConnect,
        "nutrition" to Target.Nutrition,
        "water" to Target.Water,
        "meal" to Target.Meal,
        "goals" to Target.Goals,
        "analytics" to Target.Analytics,
        "measurements" to Target.Measurements,
        "reminders" to Target.Reminders,
        "backup" to Target.Backup,
        "weight" to Target.Weight,
        "chats" to Target.ChatList(),
    )

    fun resolve(path: String?): Target? =
        SEGMENTS[path?.removePrefix("/")?.takeIf { it.indexOf('/') == -1 && it.isNotEmpty() }]

    fun resolve(uri: android.net.Uri): Target? {
        val target = resolve(uri.path) ?: return null
        val draft = uri.getQueryParameter("draft")?.takeIf { it.isNotBlank() }
        return if (target is Target.ChatList && draft != null) Target.ChatList(draft) else target
    }

    /** True for targets that only exist while AI features are on. */
    fun isAiOnly(target: Target): Boolean = when (target) {
        Target.Personas, is Target.Connections, is Target.ChatList -> true
        else -> false
    }

    fun navigate(navigator: Navigator, target: Target) {
        navigator.land(
            when (target) {
                Target.Settings -> SettingsRoute
                Target.Personas -> PersonasRoute
                is Target.Connections -> when (target.section) {
                    ConnectionsSection.PROVIDERS -> ProvidersListRoute
                    ConnectionsSection.MODELS -> ModelsPickerRoute()
                }

                Target.Health -> HealthRoute
                Target.HealthConnect -> HealthConnectRoute
                Target.Nutrition -> NutritionRoute()
                Target.Water -> NutritionRoute(openAction = NutritionOpenAction.WATER)
                Target.Meal -> NutritionRoute(openAction = NutritionOpenAction.MEAL)
                Target.Goals -> GoalsRoute
                Target.Analytics -> AnalyticsRoute
                Target.Measurements -> MeasurementsRoute()
                Target.Weight -> MeasurementsRoute(autoAdd = true)
                Target.Reminders -> RemindersRoute
                Target.Backup -> BackupRoute
                is Target.ChatList -> {
                    target.draft?.let { app.frank.chat.PendingChatDraft.offer(it) }
                    ChatListRoute
                }
            }
        )
    }

    private val bus = PendingEventFlow<Target>()

    val requests get() = bus.requests

    fun submit(target: Target) = bus.submit(target)

    fun consumePending(): Target? = bus.consumePending()
}
