package app.frank.chatvm

import app.frank.context.PromptVariables
import app.frank.health.HealthProfile
import app.frank.nutrition.MemoryEntry
import app.frank.nutrition.MemoryPromptComposer
import app.frank.nutrition.NutritionGoals
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

object PromptVariablesFactory {

    fun build(
        profile: HealthProfile,
        currentWeightKg: Float?,
        goals: NutritionGoals,
        memory: List<MemoryEntry>,
        weeklySnapshot: String?,
        widgetsEnabled: Boolean,
        diaryZone: ZoneId?,
    ): PromptVariables {
        val targetWeightKg = goals.targetWeightG?.let { (it / 1000.0).toFloat() }
        val today = diaryZone?.let { runCatching { LocalDate.now(it) }.getOrNull() }
            ?: LocalDate.now()
        val vars = profileVars(
            profile, currentWeightKg, targetWeightKg, goals.weeklyWeightChangeKg, today,
        )
        return vars.copy(
            date = today.toString(),
            timezone = diaryZone?.id ?: "",
            locale = Locale.getDefault().toLanguageTag(),
            memoryBlock = runCatching { MemoryPromptComposer.compose(memory) }.getOrDefault(""),
            weeklySnapshot = weeklySnapshot,
            widgetsStatus = if (widgetsEnabled) {
                "In-chat data widgets are on: some tool results also render an interactive card next to the reply. " +
                    "When a card is present, keep the reply brief; otherwise include the key figures in your reply."
            } else {
                "In-chat data widgets are off: tool results appear as plain text, so include the key figures in the reply itself."
            },
        )
    }
}
