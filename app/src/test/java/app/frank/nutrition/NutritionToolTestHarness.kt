package app.frank.nutrition

import app.frank.chatvm.ToolResultData
import app.frank.health.HealthProfile
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import java.io.File

/** Shared fixture for the nutrition tool-executor tests. Water tracking stays
 *  ON by default so the existing water/report expectations keep holding; the
 *  opt-in tests build the repo with it off. */
internal fun nutritionRepoForTest(waterTrackingEnabled: Boolean = true): NutritionRepository =
    TestRepos.nutrition().apply {
        updateSettings { it.copy(waterTrackingEnabled = waterTrackingEnabled) }
    }

internal fun nutritionExecutorForTest(
    repo: NutritionRepository,
    exportDir: File,
    widgets: WidgetsDisplayPort = NoWidgets,
    profileProvider: () -> HealthProfile? = { null },
    profileUpdater: ((HealthProfile) -> HealthProfile) -> Unit = LocalNutritionTools.unwiredProfileUpdater,
): NutritionToolExecutor = NutritionToolExecutor(
    repo = repo,
    widgets = widgets,
    exportDir = exportDir,
    profileProvider = profileProvider,
    profileUpdater = profileUpdater,
)

internal suspend fun runNutritionTool(
    exec: NutritionToolExecutor,
    name: String,
    args: String = "{}",
): ToolResultData = exec.execute(ToolCall(id = "t1", function = FunctionCall(name, args)))

internal object NoWidgets : WidgetsDisplayPort {
    override fun isEnabled(): Boolean = false
    override fun setEnabled(on: Boolean) {}
}
