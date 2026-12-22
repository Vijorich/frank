package app.frank.backup

import app.frank.chat.ChatFile
import app.frank.chatvm.ChatSettingsSnapshot
import app.frank.context.ContextSettingsSnapshot
import app.frank.health.HealthProfile
import app.frank.household.MenuPlanSlot
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.household.ShoppingItem
import app.frank.models.ModelRef
import app.frank.notify.ReminderSettings
import app.frank.nutrition.NutritionBackup
import app.frank.personas.Persona
import app.frank.ui.AppLanguage
import app.frank.settings.UiPrefsSnapshot
import kotlinx.serialization.Serializable

const val FULL_BACKUP_ENTRY = "full-backup.json"

@Serializable
data class HouseholdBackup(
    val products: List<Product> = emptyList(),
    val shoppingItems: List<ShoppingItem> = emptyList(),
    val recipes: List<Recipe> = emptyList(),
    val menuPlan: List<MenuPlanSlot> = emptyList(),
)

@Serializable
data class AppSettingsBackup(
    val reminders: ReminderSettings = ReminderSettings(),
    val ui: UiPrefsSnapshot = UiPrefsSnapshot(),
    val context: ContextSettingsSnapshot = ContextSettingsSnapshot(),
    /** Full chat personalization snapshot. Null in archives written before this field
     *  existed: those archives only carry [systemPromptEnabled], so restoring one
     *  resets the device's other chat personalization fields to their defaults. An
     *  older app restoring a new archive ignores this unknown field (the codec uses
     *  ignoreUnknownKeys) and reads [systemPromptEnabled] instead. */
    val chat: ChatSettingsSnapshot? = null,
    /** Legacy flag kept for older app versions; always exported alongside [chat]. */
    val systemPromptEnabled: Boolean = true,
    /** Selected persona id for new chats. Null in legacy archives: restore falls back
     *  to the restored default persona. */
    val personaSelection: String? = null,
    /** The user's chosen model; null means the export had no model selected —
     *  restore clears the local selection, it never keeps it. */
    val modelSelection: ModelRef? = null,
    /** Health Connect auto-sync flag (always replaced on restore). */
    val healthConnectAutoSync: Boolean = true,
    /** Health Connect export-to-HC toggle (always replaced on restore). */
    val healthConnectExport: Boolean = false,
    /** Per-app language: stored by the OS (13+) / appcompat (12L-), not UiPrefs —
     *  hence a dedicated field. Replaced unconditionally on restore like every
     *  other setting. */
    val appLanguage: String = AppLanguage.SYSTEM,
    /** Wizard completion flag, so a restore onto a fresh install does not re-run
     *  onboarding (whose weight step would then replace the restored weight
     *  history with a single entry). Restore is one-way: a false here never
     *  un-completes the local wizard. */
    val onboardingDone: Boolean = false,
)

/**
 * The machine-readable “export everything” snapshot: every local domain in one document.
 * Written against repository/store state (never files) so storage reworks only have to
 * change the sources, not the format.
 */
@Serializable
data class FullBackup(
    val version: Int = CURRENT_VERSION,
    val exportedAtIso: String,
    val nutrition: NutritionBackup,
    val healthProfile: HealthProfile? = null,
    val personas: List<Persona> = emptyList(),
    val household: HouseholdBackup? = null,
    val chats: List<ChatFile> = emptyList(),
    val settings: AppSettingsBackup? = null,
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}
