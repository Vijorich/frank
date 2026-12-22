package app.frank.healthconnect

import app.frank.health.HealthProfileRepository
import app.frank.health.allowsCycleTracking
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MeasurementInput
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.WaterEntry
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.enabledMetricKinds
import app.frank.nutrition.isPlausibleWeightGrams
import app.frank.nutrition.parseInstantOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class HealthConnectSync(
    private val source: HealthConnectSource,
    private val repo: NutritionRepository,
    private val profileRepo: HealthProfileRepository?,
    private val prefs: HealthConnectPrefsPort,
    private val cycle: CycleTrackingPort? = null,
    private val now: () -> Instant = Instant::now,
) {
    data class SyncResult(
        val imported: Int = 0,
        val updated: Int = 0,
        val removed: Int = 0,
        val exported: Int = 0,

        /** False = the pass did not fully complete (a read, the change
         *  consumption or the export failed somewhere). Watermarks, tokens
         *  and the deep-import flag must not advance; the next trigger
         *  replays idempotently. */
        val complete: Boolean = true,
    ) {
        val changed: Boolean get() = imported > 0 || updated > 0 || removed > 0 || exported > 0
        operator fun plus(other: SyncResult) = SyncResult(
            imported = imported + other.imported,
            updated = updated + other.updated,
            removed = removed + other.removed,
            exported = exported + other.exported,
            complete = complete && other.complete,
        )
    }

    /** Deletes every imported entry through [remove] and resets the pass state
     *  (tokens, watermarks, one-time history read) under the same mutex [sync]
     *  holds: an in-flight pass can neither overwrite the cleared tokens nor
     *  re-insert rows after the delete. The next sync is then a full
     *  authoritative window pass. */
    suspend fun removeImportedEntries(remove: suspend () -> Unit) {
        mutex.withLock {
            remove()
            prefs.resetImportState()
        }
    }

    private val mutex = Mutex()

    /** One import pass. [grantedRead] is the set of granted Health Connect read
     *  permissions; record types without permission are neither read nor
     *  written. A never-configured metric list (fresh install) turns ON every
     *  granted metric kind on the first sync — the permission sheet IS the
     *  opt-in, and a metric left off could never import the data a wearable
     *  writes later. Once the picker has been touched it is the source of
     *  truth: disabled kinds are skipped, never re-enabled behind the user's
     *  back.
     *
     *  Passes come in two shapes. A FULL pass re-reads the whole window
     *  authoritatively — upserting present values, pruning absent ones — and
     *  runs when no changes token exists yet, after a diary-zone or
     *  picker-scope change, or when a group's token expired or failed: it is
     *  the officially recommended "read and dedupe" recovery. Otherwise the
     *  FAST pass consumes the three change-token groups (day aggregates,
     *  point samples, hydration) and re-reads only the days each group
     *  touched, plus today, which keeps accumulating. Per-group tokens
     *  advance only after that group fully applied; the pass watermarks
     *  advance only when everything completed — a partial pass replays
     *  idempotently next trigger. Quota/service failures surface as
     *  [IllegalStateException] and abort the pass without advancing
     *  anything. */
    suspend fun sync(
        grantedRead: Set<String> = HealthConnectTypes.allRead,
        days: Int = HEALTH_CONNECT_SYNC_DAYS,
    ): SyncResult = mutex.withLock {
        require(days in 1..365) { "days must be in 1..365: $days" }
        repo.awaitReady()
        val zone = repo.zone()
        val today = now().atZone(zone).toLocalDate()
        val dayList = (days - 1 downTo 0).map { today.minusDays(it.toLong()) }
        val since = dayList.first().atStartOfDay(zone).toInstant()
        val windowEnd = dayList.last().plusDays(1).atStartOfDay(zone).toInstant()

        // A null enabledMetrics means the user never touched the picker: the
        // first sync after the permission grant turns on every metric kind the
        // user gave read access to — the permission sheet is the opt-in, so a
        // wearable cannot flood the journal with series the user did not agree
        // to. Metrics without data still turn on: they import the moment the
        // data appears. Once configured, the picker is the source of truth and
        // disabled kinds are skipped instead of being re-enabled behind the
        // user's back.
        val seedDefaults = repo.settings.value.enabledMetrics == null
        val enabled = repo.settings.value.enabledMetricKinds()
        val importedKinds =
            if (seedDefaults) HealthConnectTypes.day.keys + HealthConnectTypes.samples.keys
            else enabled
        val seeded = mutableSetOf<MetricKind>()
        val dayMetrics = HealthConnectTypes.day.keys
            .filter { HealthConnectTypes.day.getValue(it) in grantedRead }
            .filter { it in importedKinds }
        val sampleMetrics = HealthConnectTypes.samples.keys
            .filter { HealthConnectTypes.samples.getValue(it) in grantedRead }
            .filter { it in importedKinds }
        if (seedDefaults) {
            for (metric in dayMetrics + sampleMetrics) {
                if (metric !in enabled && metric !in seeded) {
                    repo.setMetricEnabled(metric, true)
                    seeded += metric
                }
            }
        }

        // Idempotency-key indexes built once per sync: a per-record linear scan
        // of the whole measurement list made the import
        // O(days×metrics×rows).
        val measurementsByKey = HashMap<String, MeasurementEntry>()
        for (m in repo.measurements.value) measurementsByKey.putIfAbsent(m.idempotencyKey, m)
        val weightsByKey = HashMap<String, WeightEntry>()
        for (w in repo.weight.value) weightsByKey.putIfAbsent(w.idempotencyKey, w)

        // The fast path is only valid against an unchanged scope: a
        // diary-zone move re-buckets the per-day keys, a picker change must
        // backfill the window for metrics that just turned on, and turning
        // water tracking back on must recover the external water that
        // accumulated while the hydration group was skipped — all force one
        // full authoritative pass. So does a deep import deeper than the
        // rolling window (days > HEALTH_CONNECT_SYNC_DAYS): it is by
        // definition an authoritative read, or the fast path would silently
        // apply nothing while the caller records the deep import as done.
        // A deep import clamped back to the rolling window — no history
        // permission — intentionally replays the fast path instead.
        val scopeMetrics = (dayMetrics + sampleMetrics).map { it.name.lowercase() }.toSet()
        // The water-tracking flag rides in the same scope signature: while
        // tracking is off the hydration group is deliberately skipped and
        // its token advances, so re-enabling must force the full re-read.
        // The marker also guarantees the signature is never empty, so the
        // persisted watermark can never read back as "never configured"
        // after a process restart.
        val scopeSignature = scopeMetrics +
            setOf(if (repo.settings.value.waterTrackingEnabled) "water:tracked" else "water:untracked")
        val scopeChanged = prefs.lastEnabledMetrics != null &&
            (prefs.lastEnabledMetrics != scopeSignature || prefs.lastSyncZone != zone.id)
        val tokens = prefs.changeTokens
        val fullPass = tokens == null || scopeChanged || days > HEALTH_CONNECT_SYNC_DAYS

        var result = SyncResult()
        if (fullPass) {
            // Bootstrap the tokens BEFORE the reads: a token from T only
            // replays changes recorded after T, so reads-first would leave a
            // gap between the read completing and the token existing that
            // neither covers. The change data of a bootstrap is empty; had
            // it not been, the overlap with the authoritative read would
            // replay idempotently on the idempotency keys.
            val bootstrapped = source.consumeChanges(null, zone, grantedRead)
            val window = windowPass(
                dayList, zone, dayMetrics.toSet(), sampleMetrics.toSet(),
                since, windowEnd, measurementsByKey, weightsByKey, grantedRead,
            )
            result += window.total

            if (bootstrapped != null) {
                prefs.changeTokens = tokens.advance(
                    bootstrapped.tokens,
                    window.day.complete,
                    window.samples.complete,
                    window.hydration.complete,
                )
            } else {
                result += SyncResult(complete = false)
            }
        } else {
            // tokens is non-null here by construction of fullPass.
            val changes = source.consumeChanges(tokens, zone, grantedRead)
            if (changes == null) {
                // The consumption failed outright: fall back to the
                // authoritative window read but persist no tokens — the old
                // ones replay (idempotently) next pass.
                result += windowPass(
                    dayList, zone, dayMetrics.toSet(), sampleMetrics.toSet(),
                    since, windowEnd, measurementsByKey, weightsByKey, grantedRead,
                ).total
                result += SyncResult(complete = false)
            } else {
                // SAMPLES: deletions carry ids and apply directly; a resync
                // re-reads the window authoritatively (with pruning). The
                // change stream carries every granted type, so the picker's
                // enabled set filters what actually imports.
                val samplesResult =
                    if (changes.samplesResync) {
                        samplesWindowPass(
                            since, windowEnd, sampleMetrics.toSet(), weightsByKey, measurementsByKey
                        )
                    } else {
                        applySamples(
                            changes.samples.filter { it.metric in sampleMetrics },
                            changes.sampleDeletions,
                            weightsByKey,
                            measurementsByKey,
                        )
                    }
                result += samplesResult

                // DAY: upserts name the days they touched (plus today, which
                // keeps accumulating); typeless deletions and token expiry
                // degrade the group to a full window re-read. Affected days
                // outside the rolling window still re-read — a day aggregate
                // is self-contained, so reconciling a deep-history edit is
                // just as correct as reconciling today.
                val dayResult =
                    if (changes.dayResync) {
                        dayWindowPass(dayList, zone, dayMetrics.toSet(), measurementsByKey)
                    } else {
                        val target = (changes.dayDays + today).sorted()
                        dayWindowPass(target, zone, dayMetrics.toSet(), measurementsByKey)
                    }
                result += dayResult

                // HYDRATION: same shape, per-day sums.
                val hydrationResult =
                    if (changes.hydrationResync) {
                        hydrationPass(dayList, zone, grantedRead)
                    } else {
                        val target = (changes.hydrationDays + today).sorted()
                        hydrationPass(target, zone, grantedRead)
                    }
                result += hydrationResult

                // Tokens advance per group, only on that group's success — a
                // failed group replays its old token next pass.
                prefs.changeTokens = tokens.advance(
                    changes.tokens,
                    dayResult.complete,
                    samplesResult.complete,
                    hydrationResult.complete,
                )
            }
        }

        // Opportunistic one-time profile seed; its failure neither blocks the
        // pass nor removes anything.
        val height = importHeight(grantedRead)
        refreshCycle(grantedRead)

        if (result.complete) {
            prefs.lastSyncIso = now().toString()
            prefs.lastSyncZone = zone.id
            prefs.lastEnabledMetrics = scopeSignature
        }
        result + SyncResult(imported = height)
    }

    /** One authoritative window pass: the day aggregates, the point samples
     *  and the hydration group, in that order, each keeping its own result so
     *  the token rule can advance the groups independently. [total] is what
     *  the pass contributes to the sync result. */
    private class WindowPass(
        val day: SyncResult,
        val samples: SyncResult,
        val hydration: SyncResult,
    ) {
        val total: SyncResult = day + samples + hydration
    }

    /** The three authoritative passes, run in the one order the groups are
     *  consumed in. */
    private suspend fun windowPass(
        dayList: List<LocalDate>,
        zone: ZoneId,
        dayMetrics: Set<MetricKind>,
        sampleMetrics: Set<MetricKind>,
        since: Instant,
        windowEnd: Instant,
        measurementsByKey: HashMap<String, MeasurementEntry>,
        weightsByKey: HashMap<String, WeightEntry>,
        grantedRead: Set<String>,
    ): WindowPass = WindowPass(
        day = dayWindowPass(dayList, zone, dayMetrics, measurementsByKey),
        samples = samplesWindowPass(
            since, windowEnd, sampleMetrics, weightsByKey, measurementsByKey,
        ),
        hydration = hydrationPass(dayList, zone, grantedRead),
    )

    /** Per-group token advance: a group whose pass fully completed takes
     *  [next]'s token, every other group keeps this run's token — its old one
     *  replays idempotently next pass. A null receiver has no group token to
     *  keep, so such a group stays null. */
    private fun ChangeTokens?.advance(
        next: ChangeTokens,
        day: Boolean,
        samples: Boolean,
        hydration: Boolean,
    ): ChangeTokens = ChangeTokens(
        day = if (day) next.day else this?.day,
        samples = if (samples) next.samples else this?.samples,
        hydration = if (hydration) next.hydration else this?.hydration,
    )

    /** Authoritative day read over [days]: upserts present values, prunes
     *  absent ones wherever the read is known-good. [SyncResult.complete] is
     *  false when any requested day or metric failed — the DAY token must
     *  then not advance.
     *
     *  The rows a pass decides on are collected and written in one batch each:
     *  a 365-day x 15-metric deep import would otherwise re-filter, re-sort and
     *  re-project the whole journal once per row. */
    private suspend fun dayWindowPass(
        days: List<LocalDate>,
        zone: ZoneId,
        dayMetrics: Set<MetricKind>,
        measurementsByKey: HashMap<String, MeasurementEntry>,
    ): SyncResult {
        if (days.isEmpty() || dayMetrics.isEmpty()) return SyncResult()
        val read = source.readDayActivity(days, zone, dayMetrics)
        val inserts = mutableListOf<MeasurementInput>()
        val sweepDeletes = linkedSetOf<String>()
        val pruneDeletes = linkedSetOf<String>()
        var updated = 0
        for (day in days) {
            val key = day.toString()
            val activity = read.days[key] ?: DayActivity()
            val dayOk = key !in read.failedDays
            for (metric in dayMetrics) {
                val value = metricValue(metric, activity)
                when (
                    upsertMetric(
                        metric, value, day, zone, measurementsByKey, inserts, sweepDeletes,
                    )
                ) {
                    // New rows are counted from the flushed batch.
                    Upsert.IMPORTED -> Unit
                    Upsert.UPDATED -> updated++
                    Upsert.NONE -> Unit
                }
                // Absent on a known-good read: the last source record for
                // this bucket is gone — prune the stale import. Never on a
                // failed read ("absent" only means "could not read") and
                // never for out-of-range values (the upsert skipped garbage;
                // the stored entry stays).
                if (value == null && dayOk && metric !in read.failedMetrics) {
                    measurementsByKey.remove(metricKeyPrefix(metric) + key)
                        ?.let { pruneDeletes += it.id }
                }
            }
        }
        // The zone sweep re-attributes rather than prunes, so it never counts
        // as removed; the two batches are separate store writes (one per kind,
        // never one per row) and both are empty on an ordinary pass.
        repo.deleteMeasurements(sweepDeletes)
        val removed = repo.deleteMeasurements(pruneDeletes)
        val imported = flushInserts(inserts, measurementsByKey)
        val complete =
            days.none { it.toString() in read.failedDays } && read.failedMetrics.isEmpty()
        return SyncResult(imported, updated, removed, complete = complete)
    }

    /** One store write for a pass's collected measurement inserts; registers the
     *  written entries in the pass index and returns how many were new. */
    private fun flushInserts(
        inserts: List<MeasurementInput>,
        measurementsByKey: HashMap<String, MeasurementEntry>,
    ): Int {
        if (inserts.isEmpty()) return 0
        val logged = repo.logMeasurements(inserts)
        for (entry in logged) measurementsByKey[entry.entry.idempotencyKey] = entry.entry
        return logged.count { !it.deduplicated }
    }

    /** Authoritative point-sample read since [since]: upserts everything
     *  returned and prunes local in-window imports whose record no longer
     *  exists upstream. Out-of-window deep-import history is never touched. */
    private suspend fun samplesWindowPass(
        since: Instant,
        windowEnd: Instant,
        sampleMetrics: Set<MetricKind>,
        weightsByKey: HashMap<String, WeightEntry>,
        measurementsByKey: HashMap<String, MeasurementEntry>,
    ): SyncResult {
        if (sampleMetrics.isEmpty()) return SyncResult()
        val samples = source.readBodySamples(since, sampleMetrics) ?: return SyncResult(complete = false)
        val inserts = mutableListOf<MeasurementInput>()
        var imported = 0
        var updated = 0
        for (sample in samples.sortedBy { it.timeIso }) {
            when (sample.metric) {
                // Weight has its own entry table; every other record-id-keyed
                // sample (body fat, glucose, blood pressure, oxygen,
                // breathing, temperature) lands in the measurements journal
                // through the same catalog-validated upsert.
                MetricKind.WEIGHT -> when (upsertWeight(sample, weightsByKey)) {
                    Upsert.IMPORTED -> imported++
                    Upsert.UPDATED -> updated++
                    Upsert.NONE -> Unit
                }

                else -> when (upsertSample(sample, measurementsByKey, inserts)) {
                    // New rows are counted from the flushed batch.
                    Upsert.IMPORTED -> Unit
                    Upsert.UPDATED -> updated++
                    Upsert.NONE -> Unit
                }
            }
        }
        imported += flushInserts(inserts, measurementsByKey)
        // Absence prune: the returned ids are the whole readable universe for
        // the window; a local import that still sits inside the window but
        // was not returned has been deleted upstream.
        val liveByMetric = samples.groupBy { it.metric }
            .mapValues { (_, list) -> list.map { it.recordId }.toSet() }
        val measurementDeletes = linkedSetOf<String>()
        val weightDeletes = linkedSetOf<String>()
        for (metric in sampleMetrics) {
            val live = liveByMetric[metric].orEmpty()
            if (metric == MetricKind.WEIGHT) {
                for (w in repo.weight.value) {
                    if (!w.idempotencyKey.startsWith(WEIGHT_KEY_PREFIX)) continue
                    if (w.idempotencyKey.removePrefix(WEIGHT_KEY_PREFIX) in live) continue
                    val at = parseInstantOrNull(w.loggedAtIso) ?: continue
                    if (at < since || at >= windowEnd) continue
                    weightDeletes += w.id
                }
            } else {
                val prefix = metricKeyPrefix(metric)
                for (m in repo.measurements.value) {
                    if (!m.idempotencyKey.startsWith(prefix)) continue
                    if (m.idempotencyKey.removePrefix(prefix) in live) continue
                    val at = parseInstantOrNull(m.loggedAtIso) ?: continue
                    if (at < since || at >= windowEnd) continue
                    measurementDeletes += m.id
                }
            }
        }
        val removed = repo.deleteWeights(weightDeletes) + repo.deleteMeasurements(measurementDeletes)
        return SyncResult(imported = imported, updated = updated, removed = removed)
    }

    /** Fast-path SAMPLES application straight from the change stream: pure
     *  local writes against the idempotency keys, so the group completes
     *  whenever its upserts and deletions ran. */
    private suspend fun applySamples(
        upserts: List<BodySample>,
        deletions: Set<String>,
        weightsByKey: HashMap<String, WeightEntry>,
        measurementsByKey: HashMap<String, MeasurementEntry>,
    ): SyncResult {
        val inserts = mutableListOf<MeasurementInput>()
        var imported = 0
        var updated = 0
        for (sample in upserts.sortedBy { it.timeIso }) {
            when (sample.metric) {
                MetricKind.WEIGHT -> when (upsertWeight(sample, weightsByKey)) {
                    Upsert.IMPORTED -> imported++
                    Upsert.UPDATED -> updated++
                    Upsert.NONE -> Unit
                }

                else -> when (upsertSample(sample, measurementsByKey, inserts)) {
                    // New rows are counted from the flushed batch.
                    Upsert.IMPORTED -> Unit
                    Upsert.UPDATED -> updated++
                    Upsert.NONE -> Unit
                }
            }
        }
        // Flush the upserts before resolving the deletions: a record that is
        // upserted and deleted inside one page must still end up deleted, and
        // the pass index is what resolves the ids.
        imported += flushInserts(inserts, measurementsByKey)
        val measurementDeletes = linkedSetOf<String>()
        val weightDeletes = linkedSetOf<String>()
        for (recordId in deletions) {
            // Every non-weight sample kind keys its entry by the same HC record
            // id, so one deletion removes the whole reading (a blood-pressure
            // pair goes with both of its numbers).
            weightsByKey[WEIGHT_KEY_PREFIX + recordId]?.let { weightDeletes += it.id }
            for (metric in HealthConnectTypes.samples.keys) {
                if (metric == MetricKind.WEIGHT) continue
                measurementsByKey[hcSampleKey(metric, recordId)]
                    ?.let { measurementDeletes += it.id }
            }
        }
        val removed = repo.deleteWeights(weightDeletes) + repo.deleteMeasurements(measurementDeletes)
        return SyncResult(imported = imported, updated = updated, removed = removed)
    }

    /** Height is a one-time profile seed: it fills an empty profile but never
     *  overwrites a value the user set themselves. */
    private suspend fun importHeight(grantedRead: Set<String>): Int {
        if (HealthConnectTypes.HEIGHT !in grantedRead) return 0
        val profile = profileRepo ?: return 0
        if (profile.profile.value.heightCm != null) return 0
        val cm = source.readLatestHeightCm() ?: return 0
        if (cm < 100.0 || cm > 220.0) return 0
        profile.update { it.copy(heightCm = cm.toFloat()) }
        return 1
    }

    /** External water drunk in other apps lands in Frank's water log as ONE
     *  entry per day (idempotency-keyed by the date), refreshed in place each
     *  authoritative read. Days whose external sources disappear lose their
     *  entry again; a failed read changes nothing but fails the group, so its
     *  token does not advance. While water tracking is off the group is
     *  deliberately skipped and its token advances — the pass scope signature
     *  (which carries the tracking flag) then forces one full re-read when
     *  tracking comes back on, recovering the water that accumulated in the
     *  meantime. */
    private suspend fun hydrationPass(
        dayList: List<LocalDate>,
        zone: ZoneId,
        grantedRead: Set<String>,
    ): SyncResult {
        if (HealthConnectTypes.HYDRATION_READ !in grantedRead) return SyncResult()
        if (dayList.isEmpty()) return SyncResult()
        // Water tracking off: hydration is not a visible surface, so nothing is
        // imported or reconciled. Stored entries stay and resume syncing once
        // tracking is back on.
        if (!repo.settings.value.waterTrackingEnabled) return SyncResult()
        val external = source.readHydrationMl(dayList, zone) ?: return SyncResult(complete = false)
        if (external.isEmpty() && repo.water.value.none { it.idempotencyKey.startsWith(HYDRATION_KEY_PREFIX) }) {
            return SyncResult()
        }
        val existingByKey = HashMap<String, WaterEntry>()
        for (entry in repo.water.value) existingByKey.putIfAbsent(entry.idempotencyKey, entry)
        var imported = 0
        var updated = 0
        val deletes = linkedSetOf<String>()
        for (day in dayList) {
            val ml = (external[day.toString()] ?: 0L).coerceIn(0L, MAX_HYDRATION_ML_PER_DAY)
            val key = HYDRATION_KEY_PREFIX + day
            val existing = existingByKey[key]
            if (ml <= 0L) {
                existing?.let { deletes += it.id }
                continue
            }
            // Same timezone reconciliation as day metrics: after a zone change
            // the idempotency key names the new local day, so an unchanged
            // amount whose stamp still sits in the old day's window is
            // rewritten into this day's window instead of bucketing wrong.
            val windowStart = day.atStartOfDay(zone).toInstant()
            val windowEnd = day.plusDays(1).atStartOfDay(zone).toInstant()
            val staleStamp = existing?.loggedAtIso
                ?.let { parseInstantOrNull(it) }
                ?.let { it < windowStart || it >= windowEnd } != false
            if (existing == null) {
                repo.logWater(ml.toInt(), hydrationIso(day, zone), key)
                imported++
            } else if (existing.amountMl != ml.toInt() || staleStamp) {
                // The key IS the day, so a refreshed total (or a stamp left in
                // the previous day's window) updates that same logical entry in
                // place instead of a delete-and-relog pair.
                repo.updateWater(existing.id, ml.toInt(), hydrationIso(day, zone))
                updated++
            }
        }
        // Days whose external sources disappeared lose their entry in one batch.
        val removed = repo.deleteWater(deletes)
        return SyncResult(imported = imported, updated = updated, removed = removed)
    }

    private fun hydrationIso(day: LocalDate, zone: ZoneId): String =
        day.atTime(23, 59).atZone(zone).toInstant().toString()

    /** Refreshes the opt-in cycle context from Health Connect. A menstruation
     *  permission that is missing while the toggle is on acts as an opt-out:
     *  the stored starts are erased and the toggle turns off — the dates stay
     *  in Health Connect, so re-granting and re-toggling restores them. A
     *  failed read keeps the stored starts — one binder hiccup must not wipe a
     *  year of history. Flow entries are kept on a shorter window (context,
     *  not archive) and a missing flow permission or a failed read keeps what
     *  is stored. */
    internal suspend fun refreshCycle(grantedRead: Set<String>) {
        val port = cycle ?: return
        if (!port.enabled) return
        // Cycle context is only for non-male profiles: switching the profile to
        // male opts out and erases the stored cycle data on the next pass.
        if (!profileRepo?.profile?.value?.sex.allowsCycleTracking()) {
            port.enabled = false
            return
        }
        if (HealthConnectTypes.MENSTRUATION_READ !in grantedRead) {
            port.periodStartsIso = emptyList()
            port.flowLogIso = emptyList()
            port.enabled = false
            return
        }
        port.periodStartsIso = source.readPeriodStarts(
            now() - Duration.ofDays(CYCLE_LOOKBACK_DAYS),
            repo.zone(),
        )?.distinct()?.sorted() ?: return
        // Flow shares the menstruation read permission: the opt-in covers both
        // record types, and a failed read keeps what is stored.
        source.readMenstrualFlow(
            now() - Duration.ofDays(CYCLE_FLOW_LOOKBACK_DAYS),
            repo.zone(),
        )?.let { port.flowLogIso = it.distinct().sorted() }
    }

    /** The day's value for [metric], read through the table that also builds the
     *  aggregate request ([dayAggregates]) — a requested metric always has a
     *  way back. */
    private fun metricValue(metric: MetricKind, day: DayActivity): Double? =
        dayAggregatesByMetric[metric]?.value(day)

    private enum class Upsert { IMPORTED, UPDATED, NONE }

    private fun upsertWeight(
        sample: BodySample,
        weightsByKey: MutableMap<String, WeightEntry>
    ): Upsert {
        if (!isPlausibleWeightGrams(sample.value)) {
            Timber.w("Health Connect weight %s g skipped: implausible", sample.value)
            return Upsert.NONE
        }
        val key = WEIGHT_KEY_PREFIX + sample.recordId
        val existing = weightsByKey[key]
        return if (existing == null) {
            weightsByKey[key] = repo.logWeight(sample.value, sample.timeIso, key).entry
            Upsert.IMPORTED
        } else if (existing.weightG != sample.value || existing.loggedAtIso != sample.timeIso) {
            // A timestamp-only edit upstream must land too: the record id is
            // stable but its time moved.
            repo.updateWeight(existing.id, sample.value, sample.timeIso)?.let { weightsByKey[key] = it }
            Upsert.UPDATED
        } else {
            Upsert.NONE
        }
    }

    private fun upsertSample(
        sample: BodySample,
        measurementsByKey: MutableMap<String, MeasurementEntry>,
        inserts: MutableList<MeasurementInput>,
    ): Upsert {
        val spec = MeasurementCatalog.spec(sample.metric)
        if (!spec.isValidValue(sample.value)) {
            Timber.w("Health Connect %s %s skipped: out of range", sample.metric, sample.value)
            return Upsert.NONE
        }
        val key = hcSampleKey(sample.metric, sample.recordId)
        val existing = measurementsByKey[key]
        return if (existing == null) {
            inserts += MeasurementInput(sample.metric, sample.value, sample.timeIso, key)
            Upsert.IMPORTED
        } else if (existing.value != sample.value || existing.loggedAtIso != sample.timeIso) {
            repo.updateMeasurement(existing.id, sample.value, sample.timeIso)?.let { measurementsByKey[key] = it }
            Upsert.UPDATED
        } else {
            Upsert.NONE
        }
    }

    private fun upsertMetric(
        metric: MetricKind,
        value: Double?,
        day: LocalDate,
        zone: ZoneId,
        measurementsByKey: MutableMap<String, MeasurementEntry>,
        inserts: MutableList<MeasurementInput>,
        sweepDeletes: MutableSet<String>,
    ): Upsert {
        if (value == null) return Upsert.NONE
        val spec = MeasurementCatalog.spec(metric)
        if (!spec.isValidValue(value)) {
            Timber.w("Health Connect %s %s skipped: out of range", metric, value)
            return Upsert.NONE
        }
        val keyPrefix = metricKeyPrefix(metric)
        val key = keyPrefix + day
        val iso = day.atTime(23, 59).atZone(zone).toInstant().toString()
        // Activity metrics are aggregated per local day with no stable record id, so
        // after a timezone change the same HC data lands on an adjacent date. Replace
        // prior imports that fall inside this day's absolute window instead of
        // stacking a second copy beside the old attribution.
        val windowStart = day.atStartOfDay(zone).toInstant()
        val windowEnd = day.plusDays(1).atStartOfDay(zone).toInstant()
        repo.measurements.value
            .filter { m ->
                m.idempotencyKey.startsWith(keyPrefix) && m.idempotencyKey != key &&
                    parseInstantOrNull(m.loggedAtIso)?.let { it >= windowStart && it < windowEnd } == true
            }
            .forEach { sweepDeletes += it.id }
        val existing = measurementsByKey[key]
        if (existing == null) {
            inserts += MeasurementInput(metric, value, iso, key)
            return Upsert.IMPORTED
        }
        // A zone move can leave this day's key stamped with an instant that
        // now falls in an ADJACENT day's window — updating only the value
        // would leave it there, and that day's sweep above would delete it,
        // losing the bucket entirely. Re-stamp into this day's window.
        val staleStamp = parseInstantOrNull(existing.loggedAtIso)
            ?.let { it < windowStart || it >= windowEnd } != false
        return if (existing.value == value && !staleStamp) {
            Upsert.NONE
        } else {
            repo.updateMeasurement(existing.id, value, iso)?.let { measurementsByKey[key] = it }
            Upsert.UPDATED
        }
    }
}

private const val HYDRATION_KEY_PREFIX = "hc:water:"

/** Resets every piece of sync state after removing imported entries: auto-sync
 *  off (so the removed data stays gone) and no tokens/watermarks/history latch
 *  (so the next manual sync re-imports authoritatively). */
internal fun HealthConnectPrefsPort.resetImportState() {
    autoSync = false
    changeTokens = null
    lastSyncIso = null
    lastSyncZone = null
    lastEnabledMetrics = null
    historyImported = false
}

/** Idempotency-key prefix of [metric]'s imported entries: day aggregates key
 *  by the local day, record samples by the HC record id. */
private fun metricKeyPrefix(metric: MetricKind): String =
    METRIC_KEY_PREFIX + metric.name.lowercase() + ":"

private fun hcSampleKey(metric: MetricKind, recordId: String): String =
    metricKeyPrefix(metric) + recordId

private const val METRIC_KEY_PREFIX = "hc:"
private const val WEIGHT_KEY_PREFIX = "hc:weight:"

/** True when the entry was imported from Health Connect (both the metric-day
 *  aggregates and the record-keyed body samples). */
fun isHealthConnectEntry(idempotencyKey: String): Boolean =
    idempotencyKey.startsWith(METRIC_KEY_PREFIX)
