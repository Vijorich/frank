package app.frank.backup

import app.frank.connections.KeyVault
import app.frank.connections.ProviderStore
import app.frank.health.HealthProfile
import app.frank.nutrition.NutritionBackup
import kotlinx.coroutines.flow.first
import java.time.Instant

/**
 * The danger zone's "start over" action: every domain back to its defaults and
 * the wizard gate open again, so the app returns to onboarding on the next
 * frame ([MainActivity] re-composes on `OnboardingPrefs.isDone`).
 *
 * The wholesale wipe deliberately rides the backup-restore machinery instead of
 * growing a second per-store clear API: [restoreFullBackup] already owns the
 * hard parts — the single Room transaction over every table, the writer
 * quiescing, the crash-anchored photo swaps, the settings tail and the store
 * adoption. A "reset" is exactly a restore of an empty snapshot with default
 * settings, so the two can never drift.
 *
 * [wipeProviders] additionally disconnects every provider and deletes its key
 * from the vault — the literal "from scratch" variant; without it the keys
 * survive so re-running onboarding can skip the provider step.
 */
class AppResetter(
    private val sources: FullBackupSources,
    private val providerStore: ProviderStore,
    private val vault: KeyVault,
    private val backupSecrets: BackupSecrets,
) {

    suspend fun reset(wipeProviders: Boolean) {
        // ParsedFullBackup with no staged photos: the empty photo maps make the
        // restore swap in empty corpora, exactly what a wipe wants.
        restoreFullBackup(
            ParsedFullBackup(backup = defaultBackup(Instant.now().toString())),
            sources,
        )
        if (wipeProviders) {
            // Key first, row second: a crash between the two leaves a keyless
            // connection the providers screen already renders as broken, which
            // is recoverable by re-entering the key; the reverse order could
            // leave a key for a connection that no longer exists.
            providerStore.providers.first().forEach { conn ->
                vault.delete(conn.id)
                providerStore.remove(conn.id)
            }
        }
        // The restore's onboarding seam is one-way (a backup never un-completes
        // the wizard), so the reset flips the gate itself — last, once every
        // domain has actually landed on its defaults.
        sources.resetOnboardingDone()
        // The stored auto-backup password protected data that is now gone: it
        // leaves the keystore with it, so the next backup asks fresh.
        backupSecrets.clear()
    }

    /** Every domain empty, every setting at its default. Nulls the restore
     *  normalizes into defaults are left null on purpose — the normalization is
     *  the single source of what "default" means. */
    private fun defaultBackup(exportedAtIso: String): FullBackup = FullBackup(
        exportedAtIso = exportedAtIso,
        nutrition = NutritionBackup(),
        // The profile row is only rewritten when the backup carries one; an absent
        // profile would leave the user's old row behind, so the reset writes the
        // empty profile explicitly.
        healthProfile = HealthProfile(),
        personas = emptyList(),
        household = HouseholdBackup(),
        chats = emptyList(),
        settings = AppSettingsBackup(),
    )
}
