package app.frank.nutrition

import app.frank.backup.FullBackup
import app.frank.backup.FullBackupSources
import app.frank.backup.ParsedFullBackup
import app.frank.backup.restoreFullBackup

/** Restores a nutrition-only snapshot through the full-backup path, as an export round-trip delivers it. */
internal suspend fun restoreNutritionBackup(sources: FullBackupSources, backup: NutritionBackup) {
    restoreFullBackup(
        ParsedFullBackup(
            backup = FullBackup(exportedAtIso = "2026-01-01T00:00:00Z", nutrition = backup),
        ),
        sources,
    )
}
