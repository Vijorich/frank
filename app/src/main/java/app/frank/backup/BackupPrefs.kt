package app.frank.backup

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.frank.SettingsDataStore
import app.frank.setOrRemove
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Automatic-backup policy: Off (default) / Remind / Auto-export, how often, how
 *  many archives to keep in the SAF folder, and where that folder is. The export
 *  password is NOT here — it lives in the keystore-backed vault (see
 *  [BackupSecrets]), never in plain DataStore. */
enum class AutoBackupFailure {
    FOLDER_MISSING,
    PASSWORD_MISSING,
    FOLDER_UNAVAILABLE,
    WRITE_FAILED,
}

data class BackupAutoSettings(
    val mode: Mode = Mode.OFF,
    val weekly: Boolean = false,
    val maxCopies: Int = 3,
    val treeUri: String = "",
    val lastSuccessIso: String = "",
    val lastFailureIso: String = "",
    val lastFailure: AutoBackupFailure? = null,
) {
    enum class Mode { OFF, REMIND, AUTO }

    companion object {
        val ALLOWED_COPIES = listOf(3, 5, 7)
        const val ARCHIVE_PREFIX = "frank-backup-"
        const val ARCHIVE_SUFFIX = ".fbk"

        /** Suffix of the SAF document the archive is copied into before it is
         *  published: `<name>.fbk.partial` never matches [ARCHIVE_SUFFIX], so retention
         *  and any backup picker never see a half-written copy as a backup. */
        const val ARCHIVE_STAGING_SUFFIX = ".partial"

        /** Suffix applied to a staging document the provider refuses to delete, so it
         *  still cannot be mistaken for a backup. */
        const val ARCHIVE_INCOMPLETE_SUFFIX = ".incomplete"

        /** True only for the auto-backup's own in-progress / orphaned SAF documents. */
        fun isStagingDocumentName(name: String): Boolean =
            name.startsWith(ARCHIVE_PREFIX) &&
                (name.endsWith(ARCHIVE_SUFFIX + ARCHIVE_STAGING_SUFFIX) ||
                    name.endsWith(ARCHIVE_SUFFIX + ARCHIVE_INCOMPLETE_SUFFIX))
    }
}

class BackupPrefs(context: Context) {

    private val appContext = context.applicationContext

    private val dataStore =
        SettingsDataStore.of(appContext, FILE_NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val lastWriteFailed: StateFlow<Boolean> = dataStore.lastWriteFailed

    private val seed = dataStore.readBlocking()

    private val _settings = MutableStateFlow(
        BackupAutoSettings(
            mode = seed[keyMode]?.let { parseMode(it) } ?: BackupAutoSettings.Mode.OFF,
            weekly = seed[keyWeekly] ?: false,
            maxCopies = seed[keyMaxCopies]?.takeIf { it in BackupAutoSettings.ALLOWED_COPIES }
                ?: 3,
            treeUri = seed[keyTreeUri] ?: "",
            lastSuccessIso = seed[keyLastSuccess] ?: "",
            lastFailureIso = seed[keyLastFailureIso] ?: "",
            lastFailure = seed[keyLastFailure]?.let(::parseFailure),
        )
    )
    val settings: StateFlow<BackupAutoSettings> = _settings

    fun retryPersist() = dataStore.retryPersist(scope)

    fun setMode(mode: BackupAutoSettings.Mode) = update { it.copy(mode = mode) }

    fun setWeekly(weekly: Boolean) = update { it.copy(weekly = weekly) }

    fun setMaxCopies(copies: Int) {
        if (copies in BackupAutoSettings.ALLOWED_COPIES) update { it.copy(maxCopies = copies) }
    }

    fun setTreeUri(uri: String) = update {
        it.copy(treeUri = uri, lastFailureIso = "", lastFailure = null)
    }

    fun setLastSuccess(iso: String) = update {
        it.copy(lastSuccessIso = iso, lastFailureIso = "", lastFailure = null)
    }

    fun setLastFailure(failure: AutoBackupFailure, iso: String) = update {
        it.copy(lastFailureIso = iso, lastFailure = failure)
    }

    fun clearFailure() = update { it.copy(lastFailureIso = "", lastFailure = null) }

    private fun update(transform: (BackupAutoSettings) -> BackupAutoSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        // One edit for the whole snapshot: a process death never leaves the
        // failure instant without its failure (or vice versa). Blank strings
        // and a failure without an instant read as "absent".
        val failureIso = next.lastFailureIso.takeIf { it.isNotBlank() && next.lastFailure != null }
        dataStore.editAsync(scope) {
            it.setOrRemove(keyMode, next.mode.name)
            it.setOrRemove(keyWeekly, next.weekly)
            it.setOrRemove(keyMaxCopies, next.maxCopies)
            it.setOrRemove(keyTreeUri, next.treeUri.takeIf { uri -> uri.isNotBlank() })
            it.setOrRemove(
                keyLastSuccess,
                next.lastSuccessIso.takeIf { iso -> iso.isNotBlank() },
            )
            it.setOrRemove(keyLastFailureIso, failureIso)
            it.setOrRemove(keyLastFailure, failureIso?.let { next.lastFailure?.name })
        }
    }

    /** Enqueues the WorkManager periodic job for [settings]; no-op for OFF. Kept next
     *  to the prefs so the schedule and its inputs can never drift apart. */
    fun schedule(settings: BackupAutoSettings) {
        if (settings.mode == BackupAutoSettings.Mode.OFF) {
            AutoBackupScheduler.cancel(appContext)
            return
        }
        AutoBackupScheduler.enqueue(appContext, settings.weekly)
    }

    private fun parseMode(raw: String): BackupAutoSettings.Mode? =
        BackupAutoSettings.Mode.entries.firstOrNull { it.name == raw }

    private fun parseFailure(raw: String): AutoBackupFailure? =
        AutoBackupFailure.entries.firstOrNull { it.name == raw }

    companion object {
        private const val FILE_NAME = "backup_auto"

        private val keyMode = stringPreferencesKey("mode")
        private val keyWeekly = booleanPreferencesKey("weekly")
        private val keyMaxCopies = intPreferencesKey("max_copies")
        private val keyTreeUri = stringPreferencesKey("tree_uri")
        private val keyLastSuccess = stringPreferencesKey("last_success_iso")
        private val keyLastFailureIso = stringPreferencesKey("last_failure_iso")
        private val keyLastFailure = stringPreferencesKey("last_failure")
    }
}

/** Decides whether the REMIND worker should surface its notification now: remind mode
 *  on, and the last successful backup older than [remindAfterDays]. Pure, for tests. */
fun shouldRemindBackup(
    mode: BackupAutoSettings.Mode,
    lastSuccessIso: String,
    nowMs: Long,
    remindAfterDays: Long = 7L,
): Boolean {
    if (mode != BackupAutoSettings.Mode.REMIND) return false
    val last = runCatching { java.time.Instant.parse(lastSuccessIso) }.getOrNull()
        ?: return true
    return nowMs - last.toEpochMilli() > remindAfterDays * 24L * 60 * 60 * 1000
}

/** Retention: given the stored archive names (newest identifiable by the timestamp in
 *  the name), which exceed [maxCopies] and must be deleted. Pure, for tests. */
fun pickBackupsToDelete(names: List<String>, maxCopies: Int): List<String> {
    val dated = names
        .mapNotNull { name ->
            if (!name.startsWith(BackupAutoSettings.ARCHIVE_PREFIX) ||
                !name.endsWith(BackupAutoSettings.ARCHIVE_SUFFIX)
            ) {
                return@mapNotNull null
            }
            val stamp = name.removePrefix(BackupAutoSettings.ARCHIVE_PREFIX)
                .removeSuffix(BackupAutoSettings.ARCHIVE_SUFFIX)
            val epoch = runCatching {
                java.time.LocalDateTime.parse(
                    stamp,
                    java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
                ).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.getOrNull() ?: return@mapNotNull null
            stamp to name
        }
        .sortedByDescending { it.first }
        .map { it.second }
    return dated.drop(maxCopies)
}

/**
 * Keystore-backed storage for the auto-backup export password, reusing the same
 * KeyVault the API keys use (AES-256-GCM under an Android Keystore key; an entry
 * whose ciphertext cannot be decrypted is dropped, never surfaced). The vault's
 * slot id names a preference entry, it is not a secret itself.
 */
class BackupSecrets internal constructor(private val vault: app.frank.connections.KeyVault) {

    constructor(context: Context) : this(
        app.frank.connections.KeyVault.factory(context.applicationContext)
    )

    private val _passwordSet = MutableStateFlow(false)

    /** Whether an export password exists, mirrored from the vault. The probe is a
     *  blocking SharedPreferences read (plus a possible Keystore key generation), so
     *  it is resolved off-main — by [AppStartup][app.frank.di.AppStartup]'s IO loader
     *  and again by [refreshPasswordSet] from the screen's own IO scope — and the
     *  screen only ever reads this in-memory mirror. */
    val passwordSet: StateFlow<Boolean> = _passwordSet

    fun passwordOrNull(): String? = vault.get(SLOT_ID)

    /** Re-probes the vault on IO. Suspend so no caller can run the blocking read on the
     *  main thread; [passwordSet] stays at its previous value on failure. */
    suspend fun refreshPasswordSet() = withContext(Dispatchers.IO) {
        _passwordSet.value = vault.get(SLOT_ID) != null
    }

    fun setPassword(password: String) {
        vault.put(SLOT_ID, password)
        _passwordSet.value = true
    }

    fun clear() {
        vault.delete(SLOT_ID)
        _passwordSet.value = false
    }

    private companion object {
        const val SLOT_ID = "backup-auto"
    }
}
