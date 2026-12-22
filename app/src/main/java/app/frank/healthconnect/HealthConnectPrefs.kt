package app.frank.healthconnect

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.frank.SettingsDataStore
import app.frank.mirrored
import app.frank.mirroredNullable
import app.frank.nutrition.CycleContext
import app.frank.setOrRemove
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow

/**
 * Backed by a Preferences DataStore ("health_connect_prefs"). The HealthConnectPrefsPort
 * requires non-suspend property access, so values are mirrored in fields seeded by a
 * one-time blocking initial read (acceptable for this tiny settings file); setters
 * persist asynchronously. Only the export ledger (potentially thousands of ids) is
 * read on demand — and its WRITE is acknowledged (editNow), because the export's
 * serialized transaction must not release before the ledger is durable.
 *
 * The changes tokens are three independent keys; ChangeTokens(null, null, null)
 * reads back as "no tokens", which is exactly the intended bootstrap state.
 */
class HealthConnectPrefs(context: Context) :
    HealthConnectPrefsPort, CycleTrackingPort, CycleContext {
    private val dataStore = SettingsDataStore.of(context.applicationContext, FILE_NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    override val lastWriteFailed: StateFlow<Boolean> = dataStore.lastWriteFailed
    private val initial = dataStore.readBlocking()

    override fun retryPersist() = dataStore.retryPersist(scope)

    override var autoSync: Boolean by mirrored(
        dataStore, scope, keyAutoSync, initial[keyAutoSync] ?: true,
    )

    override var exportEnabled: Boolean by mirrored(
        dataStore, scope, keyExport, initial[keyExport] ?: false,
    )

    override var lastSyncIso: String? by mirroredNullable(
        dataStore, scope, keyLastSync, initial[keyLastSync],
    )

    override var lastSyncZone: String? by mirroredNullable(
        dataStore, scope, keyLastZone, initial[keyLastZone],
    )

    /** Empty reads as absent: a scope signature of "nothing enabled" is the
     *  default state, not a value to keep on disk. */
    override var lastEnabledMetrics: Set<String>? by mirroredNullable(
        dataStore, scope, keyEnabledMetrics, initial[keyEnabledMetrics],
        encode = { it?.takeIf { metrics -> metrics.isNotEmpty() }?.toSet() },
    )

    /** The three change-token groups are independent keys, written together in
     *  one edit so a process death never leaves a half-advanced token set.
     *  Absent = the group bootstraps on the next pass. */
    @Volatile
    private var tokenDayValue: String? = initial[keyTokenDay]

    @Volatile
    private var tokenSamplesValue: String? = initial[keyTokenSamples]

    @Volatile
    private var tokenHydrationValue: String? = initial[keyTokenHydration]

    override var changeTokens: ChangeTokens?
        get() {
            val day = tokenDayValue
            val samples = tokenSamplesValue
            val hydration = tokenHydrationValue
            return if (day == null && samples == null && hydration == null) null
            else ChangeTokens(day, samples, hydration)
        }
        set(value) {
            val day = value?.day
            val samples = value?.samples
            val hydration = value?.hydration
            tokenDayValue = day
            tokenSamplesValue = samples
            tokenHydrationValue = hydration
            dataStore.editAsync(scope) {
                it.setOrRemove(keyTokenDay, day)
                it.setOrRemove(keyTokenSamples, samples)
                it.setOrRemove(keyTokenHydration, hydration)
            }
        }

    override var historyImported: Boolean by mirrored(
        dataStore, scope, keyHistoryImported, initial[keyHistoryImported] ?: false,
    )

    override var lastExportVerifyIso: String? by mirroredNullable(
        dataStore, scope, keyLastVerify, initial[keyLastVerify],
    )

    private var cycleEnabled: Boolean by mirrored(
        dataStore, scope, keyCycleEnabled, initial[keyCycleEnabled] ?: false,
    )

    override var enabled: Boolean
        get() = cycleEnabled
        set(value) {
            cycleEnabled = value
            if (!value) {
                periodStartsIso = emptyList()
                flowLogIso = emptyList()
            }
        }

    @Volatile
    private var cycleStartsValue: List<String> =
        initial[keyCycleStarts]?.sorted() ?: emptyList()

    @Volatile
    private var cycleFlowValue: List<String> =
        initial[keyCycleFlow]?.sorted() ?: emptyList()

    override var periodStartsIso: List<String>
        get() = cycleStartsValue
        set(value) {
            cycleStartsValue = value.sorted()
            dataStore.put(scope, keyCycleStarts, value.takeIf { it.isNotEmpty() }?.toSet())
        }

    override var flowLogIso: List<String>
        get() = cycleFlowValue
        set(value) {
            cycleFlowValue = value.sorted()
            dataStore.put(scope, keyCycleFlow, value.takeIf { it.isNotEmpty() }?.toSet())
        }

    /** Read-only view of the stored period starts for the coach's insight line. */
    override fun periodStarts(): List<String> = cycleStartsValue

    /** Read-only view of the stored flow log for the coach's insight line. */
    override fun flowLog(): List<String> = cycleFlowValue

    override suspend fun readExportLedger(): Map<String, String> {
        val raw = dataStore.read()[keyLedger].orEmpty()
        return buildMap {
            for (line in raw) {
                val sep = line.lastIndexOf(LEDGER_SEP)
                if (sep <= 0) continue
                put(line.substring(0, sep), line.substring(sep + LEDGER_SEP.length))
            }
        }
    }

    override suspend fun writeExportLedger(ledger: Map<String, String>) {
        // Acknowledged write: the export's serialized transaction must not
        // release before the new ledger is durable — a fire-and-forget write
        // would let the next run derive record versions from stale state.
        dataStore.editNow {
            if (ledger.isEmpty()) {
                it.remove(keyLedger)
            } else {
                it[keyLedger] =
                    ledger.entries.map { (id, stamp) -> id + LEDGER_SEP + stamp }.toSet()
            }
        }
    }

    private companion object {
        private const val FILE_NAME = "health_connect_prefs"

        /** Splits a client record id from its "stamp|version" value; neither
         *  side can contain a control character. */
        private const val LEDGER_SEP = "\u001F"
        private val keyAutoSync = booleanPreferencesKey("auto_sync")
        private val keyExport = booleanPreferencesKey("export_enabled")
        private val keyLastSync = stringPreferencesKey("last_sync")
        private val keyLastZone = stringPreferencesKey("last_sync_zone")
        private val keyEnabledMetrics = stringSetPreferencesKey("last_enabled_metrics")
        private val keyTokenDay = stringPreferencesKey("change_token_day")
        private val keyTokenSamples = stringPreferencesKey("change_token_samples")
        private val keyTokenHydration = stringPreferencesKey("change_token_hydration")
        private val keyHistoryImported = booleanPreferencesKey("history_imported")
        private val keyLastVerify = stringPreferencesKey("last_export_verify")
        private val keyLedger = stringSetPreferencesKey("export_ledger")
        private val keyCycleEnabled = booleanPreferencesKey("cycle_tracking_enabled")
        private val keyCycleStarts = stringSetPreferencesKey("cycle_period_starts")
        private val keyCycleFlow = stringSetPreferencesKey("cycle_flow_log")
    }
}
