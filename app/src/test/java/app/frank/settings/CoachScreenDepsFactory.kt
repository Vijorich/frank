package app.frank.settings

import android.content.Context
import app.frank.chatvm.ChatSettings
import app.frank.context.ContextSettings
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.LocalWeeklySummary
import app.frank.nutrition.TestRepos
import app.frank.settings.UiPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual construction of every [CoachScreenDeps] dependency for Robolectric
 * tests; individual stores can be overridden to pre-seed state.
 */
internal fun coachScreenDeps(
    ctx: Context,
    contextSettings: ContextSettings = ContextSettings(ctx),
    chatSettings: ChatSettings = ChatSettings(ctx),
    uiPrefs: UiPrefs = UiPrefs(ctx),
): CoachScreenDeps {
    val nutritionRepo = TestRepos.nutrition()
    return CoachScreenDeps(
        contextSettings = contextSettings,
        healthProfileRepo = HealthProfileRepository(TestStores.health(TestDb.inMemory())),
        nutritionRepo = nutritionRepo,
        localWeeklySummary = LocalWeeklySummary(
            nutritionRepo,
            CoroutineScope(SupervisorJob() + Dispatchers.IO),
        ),
        chatSettings = chatSettings,
        uiPrefs = uiPrefs,
    )
}
