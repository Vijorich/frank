package app.frank.healthconnect

import app.frank.nutrition.Meal
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.parseInstantOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant

/** Ledger values are "stamp|version"; stamps may themselves contain '|' (meal
 *  field lists), so the version is the suffix after the LAST separator. A
 *  value whose suffix is not numeric predates versioning and reads as 0. */
private const val LEDGER_VERSION_SEP = "|"

private fun parseLedgerEntry(value: String): Pair<String, Long> {
    val sep = value.lastIndexOf(LEDGER_VERSION_SEP)
    if (sep < 0) return value to 0L
    val version = value.substring(sep + LEDGER_VERSION_SEP.length).toLongOrNull()
        ?: return value to 0L
    return value.substring(0, sep) to version
}

/** How often the export verifies its own records still exist in Health
 *  Connect: a user-side deletion (or a whole cleared store) is invisible to
 *  the stamp-based delta and only this read can re-publish it. */
private val EXPORT_VERIFY_EVERY = Duration.ofDays(7)

/** One local entry the export wants in Health Connect: its client record id,
 *  a stamp that changes whenever the exported content changes, the version to
 *  upsert with, and the built sink record. */
private class ExportDelta<T>(val id: String, val stamp: String, val version: Long, val record: T)

/** Pushes Frank's own entries (weight, water, body fat, meals) into Health
 *  Connect. A persisted "stamp|version" per client record id makes every sync
 *  a delta: upserts carry only new or changed entries (Health Connect's
 *  insertRecords upserts on clientRecordId when the version is higher), ids
 *  present in the ledger but gone locally are deleted, and a weekly
 *  own-record verification re-publishes entries whose Health Connect record
 *  vanished while the local content lives on.
 *
 *  The whole exchange is serialized on [mutex] and the ledger write is
 *  acknowledged before the lock releases, so a manual sync overlapping an
 *  auto-sync can never derive two versions from the same ledger state. */
class HealthConnectExport(
    private val sink: HealthConnectSink,
    private val repo: NutritionRepository,
    private val prefs: HealthConnectPrefsPort,
    private val now: () -> Instant = Instant::now,
) {
    private val mutex = Mutex()

    /** One export pass outcome: [written] records pushed; [complete] is false
     *  when any exchange failed (transient) — the ledger stays unstamped for
     *  that family and retries at a higher version. A disabled export or a
     *  missing write permission is NOT a failure: nothing was attempted. */
    data class ExportOutcome(val written: Int, val complete: Boolean)

    /** Returns the outcome of the exchange; 0 written when the export toggle
     *  is off, write permission is missing, or everything was already up to
     *  date. Rethrows quota/service [IllegalStateException]s so the caller
     *  backs off instead of treating the failure as an idle export. */
    suspend fun run(grantedWrite: Set<String>, enabled: Boolean): ExportOutcome = mutex.withLock {
        if (!enabled || !HealthConnectTypes.write.all { it in grantedWrite }) {
            return ExportOutcome(0, complete = true)
        }
        repo.awaitReady()
        val since = now() - Duration.ofDays(HEALTH_CONNECT_EXPORT_DAYS)
        val oldLedger = prefs.readExportLedger()
        val newLedger = HashMap(oldLedger)
        val stale = mutableListOf<String>()
        var exported = 0
        var complete = true

        // The effective diary zone stamps every record: a zone move changes
        // how other apps display an unchanged instant, so it must repush.
        val zoneId = repo.zone().id

        // Version discipline: Health Connect upserts on clientRecordId only
        // when the incoming version is HIGHER than the stored one — an
        // equal or lower version inserts a duplicate. Every push carries a
        // strictly increasing version derived from the last one this app
        // issued, never the wall clock alone: a rolled-back clock must not
        // regress the sequence.
        val nowMillis = now().toEpochMilli()
        fun nextVersion(id: String): Long =
            maxOf(nowMillis, parseLedgerEntry(oldLedger[id] ?: "").second + 1)

        // Weekly verification: records deleted on the Health Connect side
        // (individually, or a whole cleared store) never change the stamps,
        // so only this own-record read can notice and re-publish them. A
        // failed read (null) retries on a later run; ids whose local entry
        // is gone fall through to the stale-delete path below.
        val forcedIds = mutableSetOf<String>()
        var verifiedThisRun = false
        val lastVerify = prefs.lastExportVerifyIso?.let { parseInstantOrNull(it) }
        if (lastVerify == null || Duration.between(lastVerify, now()) >= EXPORT_VERIFY_EVERY) {
            val own = sink.ownExportedIds()
            if (own != null) {
                verifiedThisRun = true
                forcedIds += oldLedger.keys.filter { id ->
                    val present = when {
                        id.startsWith(EXPORT_WEIGHT_PREFIX) -> id in own.weights
                        id.startsWith(EXPORT_WATER_PREFIX) -> id in own.water
                        id.startsWith(EXPORT_BODY_FAT_PREFIX) -> id in own.bodyFat
                        id.startsWith(EXPORT_MEAL_PREFIX) -> id in own.meals
                        else -> true
                    }
                    !present
                }
            }
        }

        // One family exchange, folding its outcome into the pass totals: a
        // failed upsert marks the whole pass incomplete while the successful
        // families keep their ledger stamps.
        suspend fun <T> push(
            prefix: String,
            deltas: List<ExportDelta<T>>,
            liveIds: Set<String>,
            upsert: suspend (List<T>) -> Boolean,
        ) {
            val (written, ok) =
                exchange(prefix, deltas, forcedIds, liveIds, oldLedger, newLedger, stale, upsert)
            exported += written
            complete = complete && ok
        }

        // Imported "hc:weight:" entries belong to other apps' records — pushing
        // them back would re-export external samples under Frank's data origin
        // and import them again next sync as a duplicate chain.
        val frankWeights = repo.weight.value.filter { !isHealthConnectEntry(it.idempotencyKey) }
        val weights = frankWeights
            .filter { parseInstantOrNull(it.loggedAtIso)?.isAfter(since) == true }
            .map { w ->
                val id = EXPORT_WEIGHT_PREFIX + w.id
                val version = nextVersion(id)
                ExportDelta(
                    id,
                    "${w.weightG}|${w.loggedAtIso}|$zoneId",
                    version,
                    ExportWeight(id, w.weightG, w.loggedAtIso, version),
                )
            }
        push(EXPORT_WEIGHT_PREFIX, weights, frankWeights.map { it.id }.toSet(), sink::upsertWeight)

        // Imported "hc:water:" entries belong to other apps' records — pushing
        // them back would duplicate every external millilitre under Frank's
        // data origin for all other Health Connect readers.
        val frankWater = repo.water.value.filter { !isHealthConnectEntry(it.idempotencyKey) }
        val water = frankWater
            .filter { parseInstantOrNull(it.loggedAtIso)?.isAfter(since) == true }
            .map { w ->
                val id = EXPORT_WATER_PREFIX + w.id
                val version = nextVersion(id)
                ExportDelta(
                    id,
                    "${w.amountMl}|${w.loggedAtIso}|$zoneId",
                    version,
                    ExportWater(id, w.amountMl, w.loggedAtIso, version),
                )
            }
        push(EXPORT_WATER_PREFIX, water, frankWater.map { it.id }.toSet(), sink::upsertWater)

        // Body fat exports from the measurements journal (it is a tracked
        // metric, not a weight entry). Imported "hc:body_fat:" entries are
        // other apps' records — the origin guard keeps the export loop-free.
        val frankBodyFat = repo.measurements.value
            .filter { it.metric == MetricKind.BODY_FAT && !isHealthConnectEntry(it.idempotencyKey) }
        val bodyFat = frankBodyFat
            .filter { parseInstantOrNull(it.loggedAtIso)?.isAfter(since) == true }
            .map { m ->
                val id = EXPORT_BODY_FAT_PREFIX + m.id
                val version = nextVersion(id)
                ExportDelta(
                    id,
                    "${m.value}|${m.loggedAtIso}|$zoneId",
                    version,
                    ExportBodyFat(id, m.value, m.loggedAtIso, version),
                )
            }
        push(EXPORT_BODY_FAT_PREFIX, bodyFat, frankBodyFat.map { it.id }.toSet(), sink::upsertBodyFat)

        // Stamps cover every exported field at full precision (name and meal
        // type included) plus the zone — anything less misses edits.
        val meals = repo.meals.value
            .filter { parseInstantOrNull(it.loggedAtIso)?.isAfter(since) == true }
            .map { m ->
                val id = EXPORT_MEAL_PREFIX + m.id
                val version = nextVersion(id)
                ExportDelta(id, mealStamp(m, zoneId), version, toExportMeal(id, version, m))
            }
        push(EXPORT_MEAL_PREFIX, meals, repo.meals.value.map { it.id }.toSet(), sink::upsertMeals)

        if (stale.isNotEmpty()) {
            if (sink.delete(stale)) {
                stale.forEach { newLedger.remove(it) }
            } else {
                // Transient delete failure: the stale ids stay in the ledger
                // and retry next run — the pass did not complete.
                complete = false
            }
        }
        // The verification watermark advances only when the verification did
        // its job: nothing was missing, or every forced re-publish actually
        // landed. A failed forced push must retry on the VERY NEXT run — the
        // ledger stamp cannot notice a remotely deleted record on its own,
        // so a week's delay here means a week of missing data. A quota abort
        // never reaches this line at all.
        if (verifiedThisRun && (forcedIds.isEmpty() || complete)) {
            prefs.lastExportVerifyIso = now().toString()
        }
        // Acknowledged write: the PrefsPort contract requires the persisted
        // ledger to be durable before this returns, so the next serialized
        // run derives versions from fresh state.
        prefs.writeExportLedger(newLedger)
        return ExportOutcome(exported, complete)
    }

    /** Upserts the new-or-changed (or verification-forced) deltas, records
     *  their "stamp|version" on success, and collects ledger ids whose local
     *  entry was deleted. Entries that merely slid out of the export window
     *  keep their record and stamp — "old" is not "deleted", so [liveIds] is
     *  checked instead of the delta list. */
    private suspend fun <T> exchange(
        prefix: String,
        deltas: List<ExportDelta<T>>,
        forcedIds: Set<String>,
        liveIds: Set<String>,
        oldLedger: Map<String, String>,
        newLedger: MutableMap<String, String>,
        stale: MutableList<String>,
        upsert: suspend (List<T>) -> Boolean,
    ): Pair<Int, Boolean> {
        stale += oldLedger.keys.filter { id ->
            id.startsWith(prefix) && id.removePrefix(prefix) !in liveIds
        }
        val changed = deltas.filter { delta ->
            parseLedgerEntry(oldLedger[delta.id] ?: "").first != delta.stamp || delta.id in forcedIds
        }
        if (changed.isEmpty()) return 0 to true
        if (!upsert(changed.map { it.record })) return 0 to false
        changed.forEach { delta ->
            newLedger[delta.id] = delta.stamp + LEDGER_VERSION_SEP + delta.version
        }
        return changed.size to true
    }

    private fun toExportMeal(id: String, version: Long, m: Meal) = ExportMeal(
        clientRecordId = id,
        name = m.description,
        mealType = m.mealType,
        kcal = m.calories,
        proteinG = m.proteinG,
        carbsG = m.carbsG,
        fatG = m.fatG,
        fiberG = m.fiberG,
        sugarG = m.sugarG,
        caffeineMg = m.caffeineMg,
        sodiumMg = m.sodiumMg,
        timeIso = m.loggedAtIso,
        clientRecordVersion = version,
    )

    private fun mealStamp(m: Meal, zoneId: String): String =
        listOf(m.calories, m.proteinG, m.carbsG, m.fatG, m.fiberG, m.sugarG, m.caffeineMg, m.sodiumMg)
            .joinToString(",") { it?.toString() ?: "-" } +
            "|" + m.mealType + "|" + m.description + "|" + m.loggedAtIso + "|" + zoneId
}
