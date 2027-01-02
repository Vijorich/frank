package app.frank.notify

import android.content.Context
import androidx.datastore.preferences.core.stringPreferencesKey
import app.frank.SettingsDataStore
import app.frank.nutrition.isValidTimeZone
import app.frank.nutrition.resolveZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

@Serializable
data class MealReminder(
    val type: String,
    val hour: Int,
    val minute: Int,
) {
    val isSnack: Boolean get() = type == TYPE_SNACK

    companion object {
        const val TYPE_BREAKFAST = "breakfast"
        const val TYPE_LUNCH = "lunch"
        const val TYPE_DINNER = "dinner"
        const val TYPE_SNACK = "snack"

        val KNOWN_TYPES: Set<String> = setOf(TYPE_BREAKFAST, TYPE_LUNCH, TYPE_DINNER, TYPE_SNACK)

        val DEFAULTS: List<MealReminder> = listOf(
            MealReminder(TYPE_BREAKFAST, 8, 0),
            MealReminder(TYPE_LUNCH, 13, 0),
            MealReminder(TYPE_DINNER, 19, 0),
        )

        const val MAX_TIMES = 20
    }
}

/** A dated, one-off commitment ("remind me to take my vitamins tomorrow at 9").
 *  Stored as an absolute instant ([atEpochMs]): a timezone change after arming
 *  must not silently move a promise the user made for a specific moment. A
 *  device that was off at that moment still delivers late — [atEpochMs] in the
 *  past fires immediately on the next re-arm — but [ReminderSettings.normalized]
 *  drops one-shots more than [STALE_AFTER_MS] past, so a week-old reminder
 *  never surfaces. */
@Serializable
data class OneShotReminder(
    val id: String,
    val atEpochMs: Long,
    val message: String = "",
) {
    companion object {
        const val MAX_MESSAGE_CHARS = 200
        const val STALE_AFTER_MS = 24 * 60 * 60 * 1000L
        const val MAX_ONE_SHOTS = 20
    }
}

@Serializable
data class ReminderSettings(
    val mealEnabled: Boolean = false,
    val mealTimes: List<MealReminder> = MealReminder.DEFAULTS,
    val waterEnabled: Boolean = false,
    val waterHours: List<Int> = DEFAULT_WATER_HOURS,
    /** Draft sent to the coach from a reminder notification; empty = no prompt. */
    val chatPrompt: String = "",
    val waterSmartEnabled: Boolean = true,
    val waterWakeHour: Int = DEFAULT_WATER_WAKE_HOUR,
    val waterSleepHour: Int = DEFAULT_WATER_SLEEP_HOUR,
    /** Last configured diary timezone, readable by cold receivers before Room opens.
     *  Null means the diary follows the device timezone. */
    val diaryTimeZone: String? = null,
    /** Snapshot of the nutrition setting `waterTrackingEnabled`, readable by cold
     *  receivers the same way [diaryTimeZone] is: while off, no water alarm is
     *  armed even if the reminder toggles are on. Refreshed on every reminder
     *  write and by [ReminderSettingsStore.rememberWaterTracking]. */
    val waterTrackingOn: Boolean = false,
    /** Weekly measurement check-in (weight/measurements). ISO weekday 1..7. */
    val measurementEnabled: Boolean = false,
    val measurementDayOfWeek: Int = DEFAULT_MEASUREMENT_DAY,
    val measurementHour: Int = DEFAULT_MEASUREMENT_HOUR,
    val measurementMinute: Int = DEFAULT_MEASUREMENT_MINUTE,
    /** Dated one-off commitments; see [OneShotReminder]. */
    val oneShots: List<OneShotReminder> = emptyList(),
    /** ISO local date (`yyyy-MM-dd`, diary zone) recurring reminders resume ON:
     *  while today is earlier, [ReminderScheduler.schedule] arms only a single
     *  resume alarm. One-shots ignore the pause. Null = not paused. */
    val pausedUntil: String? = null,
) {
    companion object {
        const val DEFAULT_MEASUREMENT_DAY = 6
        const val DEFAULT_MEASUREMENT_HOUR = 9
        const val DEFAULT_MEASUREMENT_MINUTE = 0
        const val MAX_CHAT_PROMPT_CHARS = 200
        const val DEFAULT_WATER_WAKE_HOUR = 8
        const val DEFAULT_WATER_SLEEP_HOUR = 22

        /** A `yyyy-MM-dd` string that names a real calendar date. */
        fun isValidLocalDate(date: String): Boolean =
            date.length == 10 && runCatching { LocalDate.parse(date) }.isSuccess
    }

    /** The scheduler does `withHour`/`withMinute` (throws DateTimeException out of
     *  range) and derives request codes from list positions, and [ReminderScheduler.schedule]
     *  cancels everything before scheduling — so one out-of-range field on a restored
     *  or corrupted snapshot would cancel every reminder on every cold start. Both
     *  read and restore pass through here: out-of-range fields fall back to defaults,
     *  unknown meal types drop, over-long lists are capped. A list whose entries all
     *  get sanitized away falls back to the defaults too — an empty list would
     *  otherwise leave the toggle ON with zero alarms armed. */
    fun normalized(nowMs: Long = System.currentTimeMillis()): ReminderSettings {
        val meals = mealTimes
            .filter { it.type in MealReminder.KNOWN_TYPES && it.hour in 0..23 && it.minute in 0..59 }
            .take(MealReminder.MAX_TIMES)
        val hours = waterHours.filter { it in 0..23 }.distinct().sorted()
        return copy(
            mealTimes = meals.ifEmpty { MealReminder.DEFAULTS },
            waterHours = hours.ifEmpty { DEFAULT_WATER_HOURS },
            chatPrompt = chatPrompt.trim().take(MAX_CHAT_PROMPT_CHARS),
            waterWakeHour = waterWakeHour.takeIf { it in 0..23 } ?: DEFAULT_WATER_WAKE_HOUR,
            waterSleepHour = waterSleepHour.takeIf { it in 0..23 } ?: DEFAULT_WATER_SLEEP_HOUR,
            diaryTimeZone = diaryTimeZone?.takeIf { it.isNotBlank() && isValidTimeZone(it) },
            measurementDayOfWeek = measurementDayOfWeek.takeIf { it in 1..7 } ?: DEFAULT_MEASUREMENT_DAY,
            measurementHour = measurementHour.takeIf { it in 0..23 } ?: DEFAULT_MEASUREMENT_HOUR,
            measurementMinute = measurementMinute.takeIf { it in 0..59 } ?: DEFAULT_MEASUREMENT_MINUTE,
            // Stale one-shots drop here: a reminder missed by more than a day is
            // noise, not news. Duplicates by id collapse; the message trims and
            // caps like the chat prompt.
            oneShots = oneShots
                .filter { it.atEpochMs > nowMs - OneShotReminder.STALE_AFTER_MS }
                .distinctBy { it.id }
                .map { it.copy(message = it.message.trim().take(OneShotReminder.MAX_MESSAGE_CHARS)) }
                .take(OneShotReminder.MAX_ONE_SHOTS),
            pausedUntil = pausedUntil?.takeIf { isValidLocalDate(it) },
        )
    }

    /** The configured diary zone without touching Room, safe in cold receivers. */
    fun zone(): ZoneId = resolveZone(diaryTimeZone)

    /** Local start-of-day on [pausedUntil] — the instant recurring reminders
     *  resume. Null when unset, malformed or already past (no resume alarm for
     *  a pause that is over). */
    fun pausedUntilInstant(zone: ZoneId): ZonedDateTime? = pausedUntil
        ?.let { date -> runCatching { LocalDate.parse(date).atStartOfDay(zone) }.getOrNull() }

    /** True while the pause is active at [now] (in the diary zone's clock). */
    fun isPausedAt(now: ZonedDateTime): Boolean =
        pausedUntilInstant(now.zone)?.isAfter(now) == true
}

/**
 * Backed by a Preferences DataStore ("reminder_settings"): the whole
 * [ReminderSettings] snapshot persists as one kotlinx-serialization JSON value
 * under a single key (like [app.frank.connections.ProviderStore]). Also
 * constructed ad hoc in receivers (BootReceiver/ReminderReceiver) and for
 * backups; the one-time blocking initial read is acceptable there and joins
 * in-flight writes, so a fresh instance observes the latest persisted
 * settings. Setters update the StateFlow immediately and persist
 * asynchronously.
 *
 * [zoneProvider] supplies the live diary zone. [diaryTimeZoneProvider] supplies
 * the raw IANA setting that is snapshotted into [ReminderSettings.diaryTimeZone],
 * so a cold receiver can arm the next alarm without opening Room.
 *
 * [observeExternalWrites] makes the singleton UI store follow writes made by other
 * store instances over the same DataStore (e.g. the receiver's post-fire one-shot
 * removal). It is off by default: ad-hoc receiver/boot stores must not keep a
 * collector alive, and tests exercise the writer path without one. The observer
 * only syncs the live UI's `_settings` snapshot; it intentionally never re-arms
 * because the writer store already did, and it is enabled only on the AppGraph
 * singleton. A narrow lost-update window remains: a local [update] computed from
 * a snapshot taken before an external write is adopted can overwrite that external
 * write when its DataStore edit commits last.
 */
class ReminderSettingsStore(
    context: Context,
    zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val diaryTimeZoneProvider: () -> String? = { null },
    private val waterTrackingProvider: () -> Boolean = { false },
    observeExternalWrites: Boolean = false,
    private val onSettingsChanged: (ReminderSettings, ZoneId) -> Unit =
        { s, zone -> ReminderScheduler(context.applicationContext).schedule(s, zone) },
) {

    private val liveZone = zoneProvider

    private val dataStore = SettingsDataStore.of(context.applicationContext, FILE_NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val lastWriteFailed: StateFlow<Boolean> = dataStore.lastWriteFailed

    private val initialRaw = dataStore.readBlocking()[KEY_SETTINGS]
    private val _settings = MutableStateFlow(decodeSettings(initialRaw))
    val settings: StateFlow<ReminderSettings> = _settings

    private var lastObservedRaw: String? = null
    private var hasObservedRaw = false

    init {
        if (observeExternalWrites) {
            scope.launch {
                var firstEmission = true
                dataStore.dataStore.data
                    .retryWhen { cause, attempt ->
                        if (cause is IOException) {
                            delay(minOf(1_000L * (attempt + 1), 30_000L))
                            true
                        } else {
                            false
                        }
                    }
                    // Last-resort log: transient IOExceptions retry above; a
                    // non-retried error stops observation.
                    .catch { e ->
                        Timber.w(e, "ReminderSettingsStore: external settings observation failed")
                    }
                    .collect { prefs ->
                        syncFromPersisted(prefs[KEY_SETTINGS], firstEmission = firstEmission)
                        firstEmission = false
                    }
            }
        }
    }

    fun retryPersist() = dataStore.retryPersist(scope)

    fun setMealEnabled(enabled: Boolean) {
        val times = if (enabled && _settings.value.mealTimes.isEmpty()) {
            MealReminder.DEFAULTS
        } else {
            _settings.value.mealTimes
        }
        update { it.copy(mealEnabled = enabled, mealTimes = times) }
    }

    fun setMealTime(index: Int, hour: Int, minute: Int) {
        val times = _settings.value.mealTimes.toMutableList()
        if (index !in times.indices) return
        times[index] = times[index].copy(hour = hour, minute = minute)
        update { it.copy(mealTimes = times) }
    }

    fun addSnack(hour: Int, minute: Int) {
        val times = _settings.value.mealTimes
        if (times.size >= MealReminder.MAX_TIMES) return
        update {
            it.copy(
                mealTimes = times + MealReminder(MealReminder.TYPE_SNACK, hour, minute),
                mealEnabled = true
            )
        }
    }

    fun removeMealTime(index: Int) {
        val times = _settings.value.mealTimes.toMutableList()
        if (index !in times.indices) return
        times.removeAt(index)
        update { it.copy(mealTimes = times) }
    }

    fun insertMealTime(index: Int, reminder: MealReminder) {
        val times = _settings.value.mealTimes.toMutableList()
        if (times.size >= MealReminder.MAX_TIMES) return
        val clamped = index.coerceIn(0, times.size)
        times.add(clamped, reminder)
        update { it.copy(mealTimes = times, mealEnabled = true) }
    }

    fun setWater(enabled: Boolean, hours: List<Int>) {
        val normalized = hours.distinct().sorted()
        update { it.copy(waterEnabled = enabled, waterHours = normalized) }
    }

    fun setChatPrompt(text: String) {
        update { it.copy(chatPrompt = text.trim().take(ReminderSettings.MAX_CHAT_PROMPT_CHARS)) }
    }

    fun setMeasurement(enabled: Boolean, hour: Int, minute: Int, dayOfWeek: Int = _settings.value.measurementDayOfWeek) {
        update {
            it.copy(
                measurementEnabled = enabled,
                measurementHour = hour,
                measurementMinute = minute,
                measurementDayOfWeek = dayOfWeek.coerceIn(1, 7),
            )
        }
    }

    /** Adds a dated one-shot in the diary zone's wall clock. A duplicate
     *  (same instant and message) is ignored — rapid double-taps must not arm
     *  twin alarms. [ReminderScheduler.schedule] re-runs on the store write, so
     *  the alarm is live before this returns. */
    fun addOneShotAt(date: String, hour: Int, minute: Int, message: String) {
        if (!ReminderSettings.isValidLocalDate(date)) return
        val trimmed = message.trim().take(OneShotReminder.MAX_MESSAGE_CHARS)
        update {
            if (it.oneShots.size >= OneShotReminder.MAX_ONE_SHOTS) return@update it
            val at = LocalDate.parse(date).atTime(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
                .atZone(liveZone()).toInstant().toEpochMilli()
            if (it.oneShots.any { s -> s.atEpochMs == at && s.message == trimmed }) return@update it
            it.copy(oneShots = it.oneShots + OneShotReminder(java.util.UUID.randomUUID().toString(), at, trimmed))
        }
    }

    /** Removes a one-shot (UI delete or post-fire cleanup). No-op for unknown ids. */
    fun removeOneShot(id: String) {
        update { it.copy(oneShots = it.oneShots.filterNot { s -> s.id == id }) }
    }

    /** Pauses recurring reminders through the day before [date] (they resume on
     *  it); null or a malformed date clears the pause. One-shots ignore it. */
    fun setPausedUntil(date: String?) {
        update { it.copy(pausedUntil = date?.takeIf(ReminderSettings::isValidLocalDate)) }
    }

    fun setWaterSmart(enabled: Boolean, wakeHour: Int, sleepHour: Int) {
        update {
            it.copy(
                waterSmartEnabled = enabled,
                waterWakeHour = wakeHour,
                waterSleepHour = sleepHour
            )
        }
    }

    fun restore(backup: ReminderSettings) {
        // An imported snapshot is unvalidated by construction: normalize it at the
        // door so one bad hour cannot cancel every reminder on every cold start.
        // The cold-reader snapshots are re-read from the live providers here, as
        // they always were: a restored snapshot adopts this device's diary zone
        // and water-tracking state instead of the backing file's.
        update {
            backup.normalized().copy(
                diaryTimeZone = diaryTimeZoneProvider(),
                waterTrackingOn = waterTrackingProvider(),
            )
        }
    }

    /** Replays the current snapshot through [onSettingsChanged]. Exact-alarm access
     *  can be granted on Android 14 while reminders are already armed: those alarms
     *  keep their inexact (Doze-batched) window until each fires once, so the
     *  reminders screen calls this on the denied→allowed transition to upgrade them
     *  immediately instead of hours late. */
    fun reArm() = onSettingsChanged(_settings.value, liveZone())

    /** Persists a changed diary timezone for cold receivers and re-arms alarms.
     *  This is the only writer of [ReminderSettings.diaryTimeZone] (besides
     *  [restore]); [update] deliberately does not re-read the provider. */
    fun rememberDiaryZone() {
        val tz = diaryTimeZoneProvider()
        if (tz == _settings.value.diaryTimeZone) return
        update { it.copy(diaryTimeZone = tz) }
    }

    /** Snapshots a changed water-tracking flag into the cold-readable reminder
     *  settings and re-arms: while tracking is off no water alarm is armed, and
     *  turning it back on restores the armed hours. Driven by [ReminderMirror], the
     *  one observation point over the diary settings, so every writer (UI toggle,
     *  coach tool, restore) is covered. */
    fun rememberWaterTracking() {
        val on = waterTrackingProvider()
        if (on == _settings.value.waterTrackingOn) return
        update { it.copy(waterTrackingOn = on) }
    }

    /** Serialized read-modify-write: restore() runs on IO while setters run on main,
     *  and an interleaved transform would silently drop one side's change.
     *  The transform is the whole write: the cold-reader snapshot fields
     *  ([ReminderSettings.diaryTimeZone], [ReminderSettings.waterTrackingOn]) change
     *  only through [rememberDiaryZone], [rememberWaterTracking] and [restore], never
     *  implicitly here. A store constructed with the default providers (a cold
     *  receiver, a backup restore in a fresh process) can therefore write safely —
     *  an implicit re-read would null the diary zone and disarm every water alarm
     *  it touched. */
    @Synchronized
    private fun update(transform: (ReminderSettings) -> ReminderSettings) {
        val next = transform(_settings.value)
        persist(next)
        _settings.value = next
        onSettingsChanged(next, liveZone())
    }

    /** Applies a persisted snapshot from another store instance. Serialized with
     *  [update] so an external change is adopted atomically between local writes.
     *  Repeated or replayed raw snapshots are ignored so a stale emission cannot
     *  revert a newer local write; the initial replay guard protects a local change
     *  made before the first emission arrives; self-writes match [encodeSettings]
     *  and are no-ops. The observer never re-arms — the writer store already did.
     *  A local write computed before an external write is adopted can still
     *  overwrite it when its edit commits last (DataStore chains edits in call
     *  order): that narrow unchanged race is accepted for the live UI mirror. */
    @Synchronized
    private fun syncFromPersisted(raw: String?, firstEmission: Boolean = false) {
        if (hasObservedRaw && raw == lastObservedRaw) return
        // The seed read already applied this snapshot. If local state moved on
        // before the replay arrived, adopting the replay would briefly undo the
        // local write; record it as observed so a reconnect replay cannot either.
        if (firstEmission && raw == initialRaw && encodeSettings(_settings.value) != initialRaw) {
            lastObservedRaw = raw
            hasObservedRaw = true
            return
        }
        lastObservedRaw = raw
        hasObservedRaw = true
        val current = _settings.value
        if (raw == encodeSettings(current)) return
        val decoded = decodeSettings(raw)
        if (decoded == current) return
        _settings.value = decoded
    }

    private fun persist(s: ReminderSettings) {
        dataStore.editAsync(scope) {
            it[KEY_SETTINGS] = encodeSettings(s)
        }
    }

    companion object {
        private const val FILE_NAME = "reminder_settings"

        /** The single persisted key: one JSON blob for the whole
         *  snapshot, replacing the hand-rolled "type|h|m,…" and water-hour CSV
         *  codecs and their per-field preference keys. */
        private val KEY_SETTINGS = stringPreferencesKey("reminder_settings_json")
        private val json = Json { ignoreUnknownKeys = true }

        internal fun encodeSettings(s: ReminderSettings): String =
            json.encodeToString(ReminderSettings.serializer(), s)

        /** Absent key decodes to defaults; a partial blob (fields omitted because
         *  they equal their defaults) fills the gaps from the defaults; a truncated
         *  or corrupt blob logs loudly and falls back to defaults — reminders are
         *  re-enableable in seconds, but only if the failure is visible. */
        internal fun decodeSettings(raw: String?): ReminderSettings {
            if (raw == null) return ReminderSettings()
            return runCatching { json.decodeFromString(ReminderSettings.serializer(), raw) }
                .onFailure { e ->
                    Timber.e(
                        e,
                        "ReminderSettingsStore: stored settings are corrupt; starting from defaults (raw prefix: %s)",
                        raw.take(200),
                    )
                }
                .getOrDefault(ReminderSettings())
                .normalized()
        }
    }
}
