package app.frank.nutrition

import app.frank.chatvm.DispatchingToolExecutor
import app.frank.health.HealthProfile
import java.io.File

interface WidgetsDisplayPort {
    fun isEnabled(): Boolean
    fun setEnabled(on: Boolean)
}

class NutritionToolExecutor(
    private val repo: NutritionRepository,
    private val widgets: WidgetsDisplayPort,
    private val exportDir: File,
    barcodeLookup: BarcodeLookup = BarcodeLookup(),
    profileProvider: () -> HealthProfile? = { null },
    profileUpdater: ((HealthProfile) -> HealthProfile) -> Unit = LocalNutritionTools.unwiredProfileUpdater,
    private val writeFullExportZip: suspend (File, CharArray) -> app.frank.backup.FullExportStats =
        { _, _ ->
            throw IllegalStateException("export_all_data is not wired: missing writeFullExportZip provider")
        },
    private val reminders: ReminderSettingsPort = LocalNutritionTools.unwiredReminders,
) : DispatchingToolExecutor({ repo.awaitReady() }) {

    override val registry: NutritionToolRegistry by lazy {
        // Named on purpose: this executor's parameter order differs from the
        // registry factory's, and the three lambda types happen to be distinct —
        // positional arguments would only fail at runtime after a signature change.
        LocalNutritionTools.registry(
            repo = repo,
            widgets = widgets,
            exportDir = exportDir,
            barcodeLookup = barcodeLookup,
            profileProvider = profileProvider,
            writeFullExportZip = writeFullExportZip,
            profileUpdater = profileUpdater,
            reminders = reminders,
        )
    }
}
