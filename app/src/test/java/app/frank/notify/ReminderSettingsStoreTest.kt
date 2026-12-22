package app.frank.notify

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReminderSettingsStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun freshStore(): ReminderSettingsStore {
        ReminderSettingsStore(context) { _, _ -> }.restore(ReminderSettings())
        return ReminderSettingsStore(context) { _, _ -> }
    }

    @Test
    fun `enabling meal seeds three default timers immediately`() {
        val store = freshStore()
        store.setMealEnabled(true)
        val s = store.settings.value
        assertTrue(s.mealEnabled)
        assertEquals(MealReminder.DEFAULTS, s.mealTimes)
        assertEquals(3, s.mealTimes.size)
    }

    @Test
    fun `disabling keeps configured times and reenabling restores them`() {
        val store = freshStore()
        store.setMealEnabled(true)
        store.setMealTime(1, 12, 30)
        store.setMealEnabled(false)
        assertFalse(store.settings.value.mealEnabled)
        store.setMealEnabled(true)
        val s = store.settings.value
        assertTrue(s.mealEnabled)
        assertEquals(MealReminder(MealReminder.TYPE_LUNCH, 12, 30), s.mealTimes[1])
    }

    @Test
    fun `add snack appends time and keeps meals enabled`() {
        val store = freshStore()
        store.setMealEnabled(true)
        store.addSnack(16, 30)
        val s = store.settings.value
        assertEquals(4, s.mealTimes.size)
        assertEquals(MealReminder(MealReminder.TYPE_SNACK, 16, 30), s.mealTimes.last())
        assertTrue(s.mealTimes.last().isSnack)
        assertTrue(s.mealEnabled)
    }

    @Test
    fun `add snack while disabled enables meal reminders`() {
        val store = freshStore()
        store.addSnack(10, 15)
        val s = store.settings.value
        assertTrue(s.mealEnabled)
        assertEquals(
            MealReminder.DEFAULTS + MealReminder(MealReminder.TYPE_SNACK, 10, 15),
            s.mealTimes
        )
    }

    @Test
    fun `set meal time updates only target index`() {
        val store = freshStore()
        store.setMealEnabled(true)
        store.setMealTime(2, 18, 0)
        val s = store.settings.value
        assertEquals(MealReminder(MealReminder.TYPE_BREAKFAST, 8, 0), s.mealTimes[0])
        assertEquals(MealReminder(MealReminder.TYPE_DINNER, 18, 0), s.mealTimes[2])
    }

    @Test
    fun `remove meal time deletes the snack`() {
        val store = freshStore()
        store.setMealEnabled(true)
        store.addSnack(16, 0)
        store.removeMealTime(3)
        assertEquals(MealReminder.DEFAULTS, store.settings.value.mealTimes)
    }

    @Test
    fun `configured times persist across store instances`() {
        val store = freshStore()
        store.setMealEnabled(true)
        store.addSnack(15, 45)
        val reloaded = ReminderSettingsStore(context) { _, _ -> }
        assertEquals(store.settings.value, reloaded.settings.value)
    }

    @Test
    fun `water smart defaults are on at eight and twenty two`() {
        val s = freshStore().settings.value
        assertTrue(s.waterSmartEnabled)
        assertEquals(8, s.waterWakeHour)
        assertEquals(22, s.waterSleepHour)
    }

    @Test
    fun `water smart settings persist and round trip`() {
        val store = freshStore()
        store.setWaterSmart(enabled = true, wakeHour = 7, sleepHour = 23)
        assertTrue(store.settings.value.waterSmartEnabled)
        assertEquals(7, store.settings.value.waterWakeHour)
        assertEquals(23, store.settings.value.waterSleepHour)
        val reloaded = ReminderSettingsStore(context) { _, _ -> }
        assertTrue(reloaded.settings.value.waterSmartEnabled)
        assertEquals(7, reloaded.settings.value.waterWakeHour)
        assertEquals(23, reloaded.settings.value.waterSleepHour)
    }

    // JSON codec (F-49): one kotlinx-serialization key for the whole snapshot

    @Test
    fun `nothing stored decodes to defaults`() {
        assertEquals(ReminderSettings(), ReminderSettingsStore.decodeSettings(null))
        val s = freshStore().settings.value
        assertEquals(ReminderSettings(), s)
        assertEquals(MealReminder.DEFAULTS, s.mealTimes)
        assertEquals(DEFAULT_WATER_HOURS, s.waterHours)
    }

    @Test
    fun `json codec round trips every field`() {
        val original = ReminderSettings(
            mealEnabled = true,
            mealTimes = listOf(
                MealReminder(MealReminder.TYPE_BREAKFAST, 7, 15),
                MealReminder(MealReminder.TYPE_SNACK, 16, 45),
            ),
            waterEnabled = true,
            waterHours = listOf(9, 12, 18),
            eveningEnabled = true,
            eveningHour = 21,
            eveningMinute = 45,
            weeklyEnabled = true,
            weeklyHour = 11,
            waterSmartEnabled = true,
            waterWakeHour = 6,
            waterSleepHour = 23,
            diaryTimeZone = "Asia/Tokyo",
            eveningChatPrompt = "Close the day",
            measurementEnabled = true,
            measurementDayOfWeek = 2,
            measurementHour = 8,
            measurementMinute = 15,
            oneShots = listOf(
                OneShotReminder("os-1", System.currentTimeMillis() + 86_400_000, "Vitamins"),
            ),
            pausedUntil = "2027-03-05",
        )
        assertEquals(
            original,
            ReminderSettingsStore.decodeSettings(ReminderSettingsStore.encodeSettings(original))
        )
    }

    @Test
    fun `diary timezone snapshot survives a cold store and resolves`() {
        val store = ReminderSettingsStore(
            context,
            zoneProvider = { java.time.ZoneId.of("Asia/Tokyo") },
            diaryTimeZoneProvider = { "Asia/Tokyo" },
        ) { _, _ -> }
        // rememberDiaryZone is the snapshot's writer (the App-level watcher's
        // path); plain setters no longer re-read the provider implicitly.
        store.rememberDiaryZone()

        val reloaded = ReminderSettingsStore(context) { _, _ -> }
        assertEquals("Asia/Tokyo", reloaded.settings.value.diaryTimeZone)
        assertEquals(java.time.ZoneId.of("Asia/Tokyo"), reloaded.settings.value.zone())
    }

    @Test
    fun `remember diary zone updates the persisted snapshot`() {
        var rawZone: String? = "Europe/Kyiv"
        val store = ReminderSettingsStore(
            context,
            zoneProvider = { app.frank.nutrition.resolveZone(rawZone) },
            diaryTimeZoneProvider = { rawZone },
        ) { _, _ -> }
        store.rememberDiaryZone()
        assertEquals("Europe/Kyiv", store.settings.value.diaryTimeZone)

        rawZone = "Asia/Tokyo"
        store.rememberDiaryZone()
        assertEquals("Asia/Tokyo", store.settings.value.diaryTimeZone)
        assertEquals(java.time.ZoneId.of("Asia/Tokyo"), store.settings.value.zone())
    }

    @Test
    fun `writes through a defaults-wired store preserve the cold-reader snapshot`() {
        // The receiver constructs its store with the default providers; its
        // post-fire one-shot cleanup writes through it. Regression test for the
        // implicit provider re-read that used to null the diary zone and disarm
        // water alarms on every delivered one-shot.
        val live = ReminderSettingsStore(
            context,
            zoneProvider = { java.time.ZoneId.of("Asia/Tokyo") },
            diaryTimeZoneProvider = { "Asia/Tokyo" },
            waterTrackingProvider = { true },
        ) { _, _ -> }
        try {
            live.rememberDiaryZone()
            live.rememberWaterTracking()

            val cold = ReminderSettingsStore(context) { _, _ -> }
            cold.removeOneShot("no-such-id")

            val reloaded = ReminderSettingsStore(context) { _, _ -> }
            assertEquals("Asia/Tokyo", reloaded.settings.value.diaryTimeZone)
            assertTrue(reloaded.settings.value.waterTrackingOn)
        } finally {
            // The DataStore file outlives a test; leave the defaults behind.
            live.restore(ReminderSettings())
        }
    }

    @Test
    fun `default snapshot encodes as minimal json and reloads`() {
        // encodeDefaults=false: an all-default snapshot omits every field, so the
        // on-disk blob for defaults is "{}" — the partial-data case by construction.
        assertEquals("{}", ReminderSettingsStore.encodeSettings(ReminderSettings()))
        val store = freshStore()
        store.restore(ReminderSettings())
        assertEquals(ReminderSettings(), ReminderSettingsStore(context) { _, _ -> }.settings.value)
    }

    @Test
    fun `partial json fills missing fields with defaults`() {
        val s =
            ReminderSettingsStore.decodeSettings("""{"waterHours":[9,15],"eveningEnabled":true}""")
        assertTrue(s.eveningEnabled)
        assertEquals(listOf(9, 15), s.waterHours)
        assertFalse(s.mealEnabled)
        assertEquals(MealReminder.DEFAULTS, s.mealTimes)
        assertFalse(s.waterEnabled)
        assertEquals(20, s.eveningHour)
        assertEquals(30, s.eveningMinute)
        assertFalse(s.weeklyEnabled)
        assertEquals(19, s.weeklyHour)
    }

    @Test
    fun `unknown json keys are ignored on decode`() {
        val s = ReminderSettingsStore.decodeSettings("""{"mealEnabled":true,"futureField":"x"}""")
        assertEquals(ReminderSettings(mealEnabled = true), s)
    }

    @Test
    fun `corrupt or incomplete json falls back to defaults instead of throwing`() {
        assertEquals(ReminderSettings(), ReminderSettingsStore.decodeSettings("not json {"))
        // MealReminder has no field defaults: a nested entry missing hour/minute is
        // undecodable, so the whole snapshot falls back — loudly, not silently.
        assertEquals(
            ReminderSettings(),
            ReminderSettingsStore.decodeSettings("""{"mealTimes":[{"type":"breakfast"}]}"""),
        )
    }

    @Test
    fun `restored snapshot is normalized out of range fields fall back to defaults`() {
        val store = freshStore()
        store.restore(
            ReminderSettings(
                mealEnabled = true,
                mealTimes = listOf(
                    MealReminder(MealReminder.TYPE_BREAKFAST, 25, 0),
                    MealReminder("second-breakfast", 8, 0),
                    MealReminder(MealReminder.TYPE_LUNCH, 13, 61),
                    MealReminder(MealReminder.TYPE_DINNER, 19, 0),
                ),
                waterHours = listOf(7, 25, 7),
                eveningHour = 24,
                eveningMinute = 60,
                weeklyHour = 30,
                waterWakeHour = 24,
                waterSleepHour = -1,
            ),
        )
        // One out-of-range hour used to reach the scheduler and cancel every
        // reminder on every cold start (schedule() cancels before it schedules);
        // restore() now normalizes at the door.
        assertEquals(
            ReminderSettings(
                mealEnabled = true,
                mealTimes = listOf(MealReminder(MealReminder.TYPE_DINNER, 19, 0)),
                waterHours = listOf(7),
                eveningHour = 20,
                eveningMinute = 30,
                weeklyHour = 19,
                waterWakeHour = 8,
                waterSleepHour = 22,
            ),
            store.settings.value,
        )
    }

    @Test
    fun `sanitized empty reminder lists fall back to defaults`() {
        val store = freshStore()
        store.restore(
            ReminderSettings(
                mealEnabled = true,
                mealTimes = listOf(MealReminder(MealReminder.TYPE_BREAKFAST, 25, 0)),
                waterEnabled = true,
                waterHours = listOf(25, -1),
            ),
        )
        // Dropping every entry used to leave the toggle ON with an empty list:
        // a reminder that reads as enabled but arms zero alarms.
        val s = store.settings.value
        assertEquals(MealReminder.DEFAULTS, s.mealTimes)
        assertEquals(DEFAULT_WATER_HOURS, s.waterHours)
    }

    @Test
    fun `reArm replays the current snapshot through the change callback`() {
        var scheduled: ReminderSettings? = null
        val store = ReminderSettingsStore(context) { s, _ -> scheduled = s }
        store.setMealEnabled(true)
        scheduled = null
        store.reArm()
        // The exact-alarm grant path re-arms through this callback: it must carry
        // the current settings, not a stale or default snapshot.
        assertEquals(store.settings.value, scheduled)
    }

    @Test
    fun `full snapshot persists across store instances as one json blob`() {
        val store = freshStore()
        store.setMealEnabled(true)
        store.setMealTime(0, 7, 30)
        store.addSnack(16, 45)
        store.setWater(true, listOf(9, 13, 18))
        store.setEvening(true, 21, 45)
        store.setWeekly(true, 11)
        store.setWaterSmart(true, 6, 23)
        store.setWeekly(true, 11, 5)
        store.setChatPrompt("  What should I eat?  ")
        val reloaded = ReminderSettingsStore(context) { _, _ -> }
        assertEquals(store.settings.value, reloaded.settings.value)
        assertEquals(11, reloaded.settings.value.weeklyHour)
        assertEquals(5, reloaded.settings.value.weeklyDayOfWeek)
        assertEquals("What should I eat?", reloaded.settings.value.chatPrompt)
    }

    @Test
    fun `chat prompt is trimmed and capped`() {
        val store = freshStore()
        store.setChatPrompt("  " + "x".repeat(300) + "  ")
        val prompt = store.settings.value.chatPrompt
        assertEquals(ReminderSettings.MAX_CHAT_PROMPT_CHARS, prompt.length)
        assertEquals("x", prompt.first().toString())
    }

    @Test
    fun `evening prompt and measurement setters persist and round trip`() {
        val store = freshStore()
        store.setEveningChatPrompt("  Wrap up the day  ")
        store.setMeasurement(true, 8, 15, dayOfWeek = 2)
        val reloaded = ReminderSettingsStore(context) { _, _ -> }
        assertEquals("Wrap up the day", reloaded.settings.value.eveningChatPrompt)
        assertTrue(reloaded.settings.value.measurementEnabled)
        assertEquals(2, reloaded.settings.value.measurementDayOfWeek)
        assertEquals(8, reloaded.settings.value.measurementHour)
        assertEquals(15, reloaded.settings.value.measurementMinute)
    }

    @Test
    fun `one-shot add converts in the diary zone, dedups and removes`() {
        val zone = java.time.ZoneId.systemDefault()
        val store = ReminderSettingsStore(context, zoneProvider = { zone }) { _, _ -> }
        val date = java.time.LocalDate.now(zone).plusDays(1).toString()
        store.addOneShotAt(date, 9, 30, "  Take vitamins  ")

        val stored = store.settings.value.oneShots.single()
        assertEquals("Take vitamins", stored.message)
        val expected = java.time.LocalDate.parse(date).atTime(9, 30).atZone(zone)
            .toInstant().toEpochMilli()
        assertEquals(expected, stored.atEpochMs)

        // A rapid double-tap must not arm twin alarms.
        store.addOneShotAt(date, 9, 30, "Take vitamins")
        assertEquals(1, store.settings.value.oneShots.size)

        // A malformed date is ignored rather than persisted.
        store.addOneShotAt("2027-02-30", 9, 30, "Never")
        assertEquals(1, store.settings.value.oneShots.size)

        store.removeOneShot(stored.id)
        assertTrue(store.settings.value.oneShots.isEmpty())
    }

    @Test
    fun `stale one-shots drop at normalization and the message caps`() {
        val now = System.currentTimeMillis()
        val stale = now - 2 * OneShotReminder.STALE_AFTER_MS
        val fresh = now + OneShotReminder.STALE_AFTER_MS
        val s = ReminderSettings(
            oneShots = listOf(
                OneShotReminder("stale", stale, "old"),
                OneShotReminder("fresh", fresh, "  " + "y".repeat(300) + "  "),
            ),
        ).normalized(now)
        assertEquals(
            listOf(OneShotReminder("fresh", fresh, "y".repeat(OneShotReminder.MAX_MESSAGE_CHARS))),
            s.oneShots,
        )
    }

    @Test
    fun `apply cadence preset is one update and leaves other reminders untouched`() {
        var updates = 0
        val store = ReminderSettingsStore(context) { _, _ -> updates++ }
        store.restore(
            ReminderSettings(
                waterEnabled = true,
                waterHours = listOf(9, 14, 20),
                weeklyEnabled = true,
                weeklyHour = 11,
                weeklyDayOfWeek = 5,
                measurementEnabled = true,
                measurementHour = 8,
                measurementMinute = 15,
                measurementDayOfWeek = 2,
                chatPrompt = "Keep me",
            )
        )
        updates = 0

        store.applyCadencePreset(
            mealEnabled = true,
            mealTimes = MealReminder.DEFAULTS,
            eveningEnabled = true,
            eveningHour = ReminderSettings.DEFAULT_EVENING_HOUR,
            eveningMinute = ReminderSettings.DEFAULT_EVENING_MINUTE,
        )
        assertEquals(1, updates)
        val on = store.settings.value
        assertTrue(on.mealEnabled)
        assertEquals(MealReminder.DEFAULTS, on.mealTimes)
        assertTrue(on.eveningEnabled)
        assertEquals(ReminderSettings.DEFAULT_EVENING_HOUR, on.eveningHour)
        assertEquals(ReminderSettings.DEFAULT_EVENING_MINUTE, on.eveningMinute)
        assertTrue(on.waterEnabled)
        assertEquals(listOf(9, 14, 20), on.waterHours)
        assertTrue(on.weeklyEnabled)
        assertEquals(11, on.weeklyHour)
        assertEquals(5, on.weeklyDayOfWeek)
        assertTrue(on.measurementEnabled)
        assertEquals(8, on.measurementHour)
        assertEquals(15, on.measurementMinute)
        assertEquals(2, on.measurementDayOfWeek)
        assertEquals("Keep me", on.chatPrompt)

        // Persisted through one blob.
        val reloaded = ReminderSettingsStore(context) { _, _ -> }
        assertEquals(on, reloaded.settings.value)

        // Off turns only the two toggles off and preserves configured times.
        store.applyCadencePreset(mealEnabled = false, eveningEnabled = false)
        assertEquals(2, updates)
        val off = store.settings.value
        assertFalse(off.mealEnabled)
        assertFalse(off.eveningEnabled)
        assertEquals(MealReminder.DEFAULTS, off.mealTimes)
        assertEquals(ReminderSettings.DEFAULT_EVENING_HOUR, off.eveningHour)
        assertEquals(ReminderSettings.DEFAULT_EVENING_MINUTE, off.eveningMinute)
        assertTrue(off.waterEnabled)
        assertTrue(off.weeklyEnabled)
        assertTrue(off.measurementEnabled)
    }

    @Test
    fun `pause date round trips, clears and gates isPausedAt`() {
        val store = freshStore()
        val zone = java.time.ZoneId.systemDefault()
        val tomorrow = java.time.LocalDate.now(zone).plusDays(1).toString()
        val yesterday = java.time.LocalDate.now(zone).minusDays(1).toString()

        store.setPausedUntil("2027-13-99")
        assertEquals(null, store.settings.value.pausedUntil)

        store.setPausedUntil(tomorrow)
        assertEquals(tomorrow, store.settings.value.pausedUntil)
        assertTrue(store.settings.value.isPausedAt(java.time.ZonedDateTime.now(zone)))

        // A pause that is already over must not gate anything.
        store.setPausedUntil(yesterday)
        assertFalse(store.settings.value.isPausedAt(java.time.ZonedDateTime.now(zone)))
        // …and a fresh decode of the same blob agrees.
        assertFalse(
            ReminderSettingsStore(context) { _, _ -> }.settings.value
                .isPausedAt(java.time.ZonedDateTime.now(zone)),
        )

        store.setPausedUntil(null)
        assertEquals(null, store.settings.value.pausedUntil)
    }
}
