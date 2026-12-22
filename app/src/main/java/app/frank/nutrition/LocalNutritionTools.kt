package app.frank.nutrition

import app.frank.backup.FullExportStats
import app.frank.health.HealthProfile
import app.frank.notify.ReminderSettings
import java.io.File

object LocalNutritionTools {

    /** The one "not wired" behavior shared by every layer accepting a
     *  profileUpdater: the wording has a single source, and a layer without the
     *  default cannot orphan its own copy of the literal. */
    val unwiredProfileUpdater: ((HealthProfile) -> HealthProfile) -> Unit = {
        throw IllegalStateException("update_health_profile is not wired: missing profileUpdater provider")
    }

    /** Def-only harnesses (the schema pinning test) build the registry without a
     *  reminder store; a call through this default fails loudly instead of
     *  reporting default reminders as the user's. */
    val unwiredReminders: ReminderSettingsPort = object : ReminderSettingsPort {
        override fun current(): ReminderSettings =
            throw IllegalStateException("get_reminders is not wired: missing ReminderSettingsPort provider")

        override fun save(next: ReminderSettings): ReminderSettings =
            throw IllegalStateException("set_reminders is not wired: missing ReminderSettingsPort provider")
    }

    /** The coach-facing surface, in the order the model sees it. The order is part
     *  of the design (day-to-day writes, then body, then analysis, then imports and
     *  meals), so groups stay one concatenation each and their internal lists are
     *  ordered in their own files: measurement writes/reads, then the nutrition
     *  report, day recap, goal progress and goal write. */
    fun registry(
        repo: NutritionRepository,
        widgets: WidgetsDisplayPort,
        exportDir: File,
        barcodeLookup: BarcodeLookup,
        profileProvider: () -> HealthProfile? = { null },
        writeFullExportZip: suspend (File, CharArray) -> FullExportStats,
        // Required: a throwing default would turn a missing wiring into a runtime
        // failure of a tool still advertised to the model; a missing argument is
        // a compile error instead.
        profileUpdater: ((HealthProfile) -> HealthProfile) -> Unit,
        reminders: ReminderSettingsPort = unwiredReminders,
    ): NutritionToolRegistry = NutritionToolRegistry(
        SettingsTools(repo, widgets).tools +
            ReminderTools(repo, widgets, reminders).tools +
            MemoryTools(repo, widgets).tools +
            WaterTools(repo, widgets).tools +
            WeightTools(repo, widgets).tools +
            MeasurementTools(repo, widgets, profileProvider, profileUpdater).tools +
            AnalyticsTools(repo, widgets).tools +
            ImportExportTools(repo, widgets, exportDir, barcodeLookup, writeFullExportZip).tools +
            MealsTools(repo, widgets).tools +
            InsightTools(repo, widgets, profileProvider).tools,
    )
}
