package app.frank.notify

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.R
import app.frank.backup.BackupPrefs
import app.frank.backup.BackupSecrets
import app.frank.chatvm.ChatSettings
import app.frank.connections.AutoConnector
import app.frank.connections.KeyVault
import app.frank.connections.ObfuscatedKeyVault
import app.frank.context.ContextSettings
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.di.AppStartup
import app.frank.di.StartupSettingsSeeds
import app.frank.healthconnect.HealthConnectPrefs
import app.frank.models.ModelSelection
import app.frank.personas.PersonaRepository
import app.frank.personas.PersonaStore
import app.frank.settings.UiPrefs
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Reminder notifications must open the matching in-app action, not a generic screen. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReminderNotificationActionsTest {

    private val context: Context = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun clearNotifications() {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancelAll()
    }

    private fun post(
        type: ReminderType,
        requestCode: Int = 0,
        weeklyRepo: app.frank.nutrition.NutritionRepository? = null,
        appStartup: () -> AppStartup = { error("not used for this type") },
        mealType: String? = null,
        oneShotId: String? = null,
        snoozedMessage: String? = null,
        snooze: Boolean = false,
        aiEnabled: Boolean = true,
    ) {
        val receiver = ReminderReceiver(
            nutritionRepo = weeklyRepo?.let { repo -> { repo } }
                ?: { error("not used for this type") },
            appStartup = appStartup,
            uiPrefs = { UiPrefs(context).apply { setAiFeaturesEnabled(aiEnabled) } },
        )
        runBlocking {
            receiver.handleReminder(context, type, requestCode, mealType, oneShotId, snoozedMessage, snooze)
        }
        // Notifications keep at most two concise verb action buttons.
        shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .allNotifications
            .forEach { notification ->
                assertTrue(
                    "notification offers at most two actions: " +
                        "${notification.actions?.map { it.title }}",
                    (notification.actions?.size ?: 0) <= 2,
                )
            }
    }

    private fun postedNotification(): Notification? =
        shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .allNotifications
            .singleOrNull()

    private fun startup(
        openDatabase: suspend (Application) -> app.frank.db.AppDatabase,
    ): AppStartup {
        KeyVault.factory = { ObfuscatedKeyVault(it) }
        val app = context as Application
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { TestStores.nutrition(dbRef!!) },
            householdStore = { TestStores.household(dbRef!!) },
            chatStore = { TestStores.chat(dbRef!!, File(app.cacheDir, "reminder-actions-chats")) },
            personaStore = { personaStoreRef() },
            personaRepo = { PersonaRepository(personaStoreRef()) },
            healthProfileStore = { TestStores.health(dbRef!!) },
            modelSelection = { ModelSelection(app) },
            // Real seeds: this test waits for dataReady, and a seed is part of the
            // gated startup (a failure fails startup by design).
            settingsSeeds = StartupSettingsSeeds(
                uiPrefs = { UiPrefs(app) },
                backupPrefs = { BackupPrefs(app) },
                backupSecrets = { BackupSecrets(app) },
                chatSettings = { ChatSettings(app) },
                contextSettings = { ContextSettings(app) },
                reminderSettingsStore = { ReminderSettingsStore(app) },
                healthConnectPrefs = { HealthConnectPrefs(app) },
            ),
        )
        startup.openDatabase = { app2 -> openDatabase(app2).also { dbRef = it } }
        startup.start()
        return startup
    }

    // One shared store instance, mirroring the graph binding where the repository wraps
    // the same PersonaStore the warm-up awaits.
    private fun personaStoreRef(): PersonaStore =
        personaStoreMemo ?: TestStores.personas(dbRef!!).also { personaStoreMemo = it }

    private var personaStoreMemo: PersonaStore? = null

    private var dbRef: app.frank.db.AppDatabase? = null

    private fun readyStartup(): AppStartup =
        startup { TestDb.inMemory() }.also { startup ->
            runBlocking { withTimeout(15_000) { startup.awaitDataReady() } }
        }

    private fun failedStartup(): AppStartup =
        startup { throw IllegalStateException("db open failed") }.also { startup ->
            runBlocking { withTimeout(15_000) { startup.startupError.filterNotNull().first() } }
        }

    private fun neverReadyStartup(): AppStartup = startup { awaitCancellation() }

    @Test
    fun `water notification opens the water dialog and offers a quick glass`() {
        post(ReminderType.WATER, requestCode = 105)

        val notification = postedNotification()
        assertNotNull(notification)
        assertEquals(
            DEEP_LINK_WATER,
            shadowOf(notification!!.contentIntent).savedIntent.data.toString(),
        )
        // The snooze action rides along on every interactive nudge.
        assertEquals(
            listOf("Drink", "Snooze"),
            notification.actions.map { it.title },
        )
        val broadcast = shadowOf(notification.actions[0].actionIntent).savedIntent
        assertEquals(NotificationActionReceiver.ACTION_QUICK_WATER, broadcast.action)
        assertEquals(NotificationActionReceiver::class.java.name, broadcast.component?.className)
        assertEquals(
            ReminderReceiver.notificationIdFor(105),
            broadcast.getIntExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, -1),
        )
    }

    @Test
    fun `reminder ai prompt body fails closed when the pref cannot be read`() {
        seedSettings(ReminderSettings(chatPrompt = "Ask about dinner"))
        try {
            val receiver = ReminderReceiver(
                nutritionRepo = { error("not used for this type") },
                appStartup = { error("not used for this type") },
                uiPrefs = { error("prefs unavailable") },
            )
            runBlocking {
                receiver.handleReminder(context, ReminderType.MEAL)
            }
            val meal = postedNotification()
            assertNotNull(meal)
            assertEquals(
                listOf("Log", "Snooze"),
                meal!!.actions.map { it.title },
            )
            assertNull(meal.extras.getString(Notification.EXTRA_TEXT))
        } finally {
            clearSettings()
        }
    }

    @Test
    fun `two meal slots keep separate notifications`() {
        post(ReminderType.MEAL, requestCode = 200)
        post(ReminderType.MEAL, requestCode = 201)

        val notifications =
            shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .allNotifications
        assertEquals(2, notifications.size)
    }

    @Test
    fun `meal notification opens the meal dialog and offers log and snooze`() {
        post(ReminderType.MEAL)

        val notification = postedNotification()
        assertNotNull(notification)
        assertEquals(
            DEEP_LINK_MEAL,
            shadowOf(notification!!.contentIntent).savedIntent.data.toString(),
        )
        assertEquals(
            listOf("Log", "Snooze"),
            notification.actions.map { it.title },
        )
        assertEquals(
            DEEP_LINK_MEAL,
            shadowOf(notification.actions[0].actionIntent).savedIntent.data.toString(),
        )
        assertEquals(
            NotificationActionReceiver.ACTION_SNOOZE,
            shadowOf(notification.actions[1].actionIntent).savedIntent.action,
        )
    }

    @Test
    fun `evening reminder opens today's diary with log and snooze actions`() {
        post(ReminderType.EVENING)

        val notification = postedNotification()
        assertNotNull(notification)
        assertEquals(
            DEEP_LINK_NUTRITION,
            shadowOf(notification!!.contentIntent).savedIntent.data.toString(),
        )
        assertEquals(
            listOf("Log", "Snooze"),
            notification.actions.map { it.title },
        )
        assertEquals(
            DEEP_LINK_MEAL,
            shadowOf(notification.actions[0].actionIntent).savedIntent.data.toString(),
        )
        assertEquals(
            NotificationActionReceiver.ACTION_SNOOZE,
            shadowOf(notification.actions[1].actionIntent).savedIntent.action,
        )
    }

    @Test
    fun `weekly digest opens the analytics screen`() {
        // The weekly text needs a real (empty) repo and a ready startup; the other
        // types never touch either.
        post(
            ReminderType.WEEKLY,
            weeklyRepo = TestRepos.nutrition(),
            appStartup = { readyStartup() },
        )

        val notification = postedNotification()
        assertNotNull(notification)
        assertEquals(
            DEEP_LINK_ANALYTICS,
            shadowOf(notification!!.contentIntent).savedIntent.data.toString(),
        )
        assertTrue(notification.actions.isNullOrEmpty())
    }

    @Test
    fun `weekly digest falls back to the generic text when startup failed`() {
        post(
            ReminderType.WEEKLY,
            weeklyRepo = TestRepos.nutrition(),
            appStartup = { failedStartup() },
        )

        val notification = postedNotification()
        assertNotNull(notification)
        assertEquals(
            context.getString(R.string.notif_weekly_text_generic),
            notification!!.extras.getString(Notification.EXTRA_TEXT),
        )
    }

    @Test
    fun `weekly digest falls back to the generic text when readiness times out`() {
        val startup = neverReadyStartup()
        val receiver = ReminderReceiver(
            nutritionRepo = { error("must not be resolved when startup never finishes") },
            appStartup = { startup },
            uiPrefs = { UiPrefs(context) },
        )
        receiver.readyTimeoutMs = 100
        runBlocking { receiver.handleReminder(context, ReminderType.WEEKLY) }

        val notification = postedNotification()
        assertNotNull(notification)
        assertEquals(
            context.getString(R.string.notif_weekly_text_generic),
            notification!!.extras.getString(Notification.EXTRA_TEXT),
        )
    }

    @Test
    fun `meal nudge is skipped when that meal is already logged today`() {
        val repo = TestRepos.nutrition()
        repo.logMeal(
            app.frank.nutrition.NutritionRepository.MealFields(
                description = "Oats",
                mealType = app.frank.notify.MealReminder.TYPE_BREAKFAST,
                calories = null, proteinG = null, carbsG = null, fatG = null,
                fiberG = null, sugarG = null, caffeineMg = null,
            ),
            loggedAtIso = java.time.Instant.now().toString(),
            idempotencyKey = "test:breakfast",
        )
        post(
            ReminderType.MEAL,
            mealType = app.frank.notify.MealReminder.TYPE_BREAKFAST,
            weeklyRepo = repo,
            appStartup = { readyStartup() },
        )
        assertEquals(null, postedNotification())
    }

    @Test
    fun `meal nudge fires when a different meal is logged`() {
        val repo = TestRepos.nutrition()
        repo.logMeal(
            app.frank.nutrition.NutritionRepository.MealFields(
                description = "Soup",
                mealType = app.frank.notify.MealReminder.TYPE_LUNCH,
                calories = null, proteinG = null, carbsG = null, fatG = null,
                fiberG = null, sugarG = null, caffeineMg = null,
            ),
            loggedAtIso = java.time.Instant.now().toString(),
            idempotencyKey = "test:lunch",
        )
        post(
            ReminderType.MEAL,
            mealType = app.frank.notify.MealReminder.TYPE_BREAKFAST,
            weeklyRepo = repo,
            appStartup = { readyStartup() },
        )
        assertNotNull(postedNotification())
    }

    @Test
    fun `water nudge is skipped once the day reaches the goal`() {
        val repo = TestRepos.nutrition()
        repo.setGoals { it.copy(dailyWaterMl = 250) }
        repo.logWater(250, java.time.Instant.now().toString(), "test:glass")
        post(
            ReminderType.WATER,
            weeklyRepo = repo,
            appStartup = { readyStartup() },
        )
        assertEquals(null, postedNotification())
    }

    @Test
    fun `snoozed fire is dropped when its group was disabled meanwhile`() {
        // Default settings have every group off: a snooze that outlived the
        // re-arm obeys the toggle and drops quietly.
        post(ReminderType.MEAL, snooze = true)
        assertEquals(null, postedNotification())
    }

    @Test
    fun `one-shot posts its message, opens the coach draft and leaves the list`() {
        val store = ReminderSettingsStore(context)
        val at = System.currentTimeMillis() + 60_000
        store.restore(
            ReminderSettings(oneShots = listOf(OneShotReminder("oneshot-test-1", at, "Take vitamins"))),
        )
        try {
            post(
                ReminderType.ONESHOT,
                requestCode = 400,
                oneShotId = "oneshot-test-1",
            )
            val notification = postedNotification()
            assertNotNull(notification)
            assertEquals("Take vitamins", notification!!.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(
                "frank://app/chats?draft=Take%20vitamins",
                shadowOf(notification.contentIntent).savedIntent.data.toString(),
            )
            // Post-fire cleanup: the delivered commitment is gone. The receiver
            // writes through its own ad-hoc store instance asynchronously, so a
            // fresh store (whose blocking seed read joins in-flight writes) is
            // the observation point; poll briefly for the persist to land.
            var removed = false
            val deadline = System.currentTimeMillis() + 5_000
            while (!removed && System.currentTimeMillis() < deadline) {
                removed = ReminderSettingsStore(context).settings.value.oneShots
                    .none { it.id == "oneshot-test-1" }
                if (!removed) Thread.sleep(50)
            }
            assertTrue(removed)
        } finally {
            store.restore(ReminderSettings())
        }
    }

    @Test
    fun `one-shot cleanup preserves the diary zone and water snapshots it fired with`() {
        // Regression: the receiver writes through a defaults-wired store, and
        // the write used to clobber the persisted diary-zone and water-tracking
        // snapshots — re-arming every alarm in the device zone and disarming
        // water reminders until the next process start.
        val at = System.currentTimeMillis() + 60_000
        val seeded = ReminderSettingsStore(
            context,
            zoneProvider = { java.time.ZoneId.of("Asia/Tokyo") },
            diaryTimeZoneProvider = { "Asia/Tokyo" },
            waterTrackingProvider = { true },
        )
        seeded.restore(
            ReminderSettings(oneShots = listOf(OneShotReminder("oneshot-snapshot-1", at, "Take vitamins"))),
        )
        try {
            post(
                ReminderType.ONESHOT,
                requestCode = 400,
                oneShotId = "oneshot-snapshot-1",
            )
            assertNotNull(postedNotification())
            var removed = false
            val deadline = System.currentTimeMillis() + 5_000
            while (!removed && System.currentTimeMillis() < deadline) {
                removed = ReminderSettingsStore(context).settings.value.oneShots
                    .none { it.id == "oneshot-snapshot-1" }
                if (!removed) Thread.sleep(50)
            }
            assertTrue(removed)
            val persisted = ReminderSettingsStore(context).settings.value
            assertEquals("Asia/Tokyo", persisted.diaryTimeZone)
            assertTrue(persisted.waterTrackingOn)
        } finally {
            ReminderSettingsStore(context).restore(ReminderSettings())
        }
    }

    @Test
    fun `measurement check-in opens the logging form`() {
        post(ReminderType.MEASUREMENT)

        val notification = postedNotification()
        assertNotNull(notification)
        assertEquals(
            DEEP_LINK_MEASUREMENTS,
            shadowOf(notification!!.contentIntent).savedIntent.data.toString(),
        )
        assertEquals(listOf("Log"), notification.actions.map { it.title })
    }

    @Test
    fun `pause resume wake-up posts nothing`() {
        post(ReminderType.RESUME)
        assertEquals(null, postedNotification())
    }

    /** Seeds the receiver's persisted snapshot with every provider aligned to [settings],
     *  so restore() does not overwrite the cold-reader fields under test. */
    private fun seedSettings(settings: ReminderSettings) {
        ReminderSettingsStore(
            context,
            diaryTimeZoneProvider = { settings.diaryTimeZone },
            waterTrackingProvider = { settings.waterTrackingOn },
        ) { _, _ -> }.restore(settings)
    }

    private fun clearSettings() {
        ReminderSettingsStore(context) { _, _ -> }.restore(ReminderSettings())
    }

    private fun clearPostedNotifications() {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancelAll()
    }

    @Test
    fun `custom prompts and one-shot messages keep their exact text`() {
        seedSettings(
            ReminderSettings(
                chatPrompt = "Custom meal",
                eveningChatPrompt = "Custom evening",
                oneShots = listOf(
                    OneShotReminder("oneshot-1", System.currentTimeMillis() + 60_000, "Take vitamins"),
                ),
            ),
        )
        try {
            post(ReminderType.MEAL)
            assertEquals(
                "Custom meal",
                postedNotification()!!.extras.getString(Notification.EXTRA_TEXT),
            )
            clearPostedNotifications()

            post(ReminderType.EVENING)
            assertEquals(
                "Custom evening",
                postedNotification()!!.extras.getString(Notification.EXTRA_TEXT),
            )
            clearPostedNotifications()

            post(ReminderType.ONESHOT, requestCode = 401, oneShotId = "oneshot-1")
            assertEquals(
                "Take vitamins",
                postedNotification()!!.extras.getString(Notification.EXTRA_TEXT),
            )
        } finally {
            clearSettings()
        }
    }

    @Test
    fun `default meal and water reminders stay title-only and evening and measurement keep generic copy`() {
        seedSettings(ReminderSettings())
        try {
            post(ReminderType.MEAL)
            assertEquals(
                context.getString(R.string.notif_meal_title),
                postedNotification()!!.extras.getString(Notification.EXTRA_TITLE),
            )
            assertNull(postedNotification()!!.extras.getString(Notification.EXTRA_TEXT))
            clearPostedNotifications()

            post(ReminderType.WATER)
            assertEquals(
                context.getString(R.string.notif_water_title),
                postedNotification()!!.extras.getString(Notification.EXTRA_TITLE),
            )
            assertNull(postedNotification()!!.extras.getString(Notification.EXTRA_TEXT))
            clearPostedNotifications()

            post(ReminderType.EVENING)
            assertEquals(
                context.getString(R.string.notif_evening_text),
                postedNotification()!!.extras.getString(Notification.EXTRA_TEXT),
            )
            clearPostedNotifications()

            post(ReminderType.MEASUREMENT)
            assertEquals(
                context.getString(R.string.notif_measurement_text),
                postedNotification()!!.extras.getString(Notification.EXTRA_TEXT),
            )
        } finally {
            clearSettings()
        }
    }

    @Test
    fun `ai features off hides the meal prompt body and opens one-shots in the diary`() {
        seedSettings(
            ReminderSettings(
                chatPrompt = "Ask about dinner",
                oneShots = listOf(
                    OneShotReminder("oneshot-ai-off", System.currentTimeMillis() + 60_000, "Take vitamins"),
                ),
            ),
        )
        try {
            post(ReminderType.MEAL, aiEnabled = false)
            val meal = postedNotification()!!
            assertEquals(
                listOf("Log", "Snooze"),
                meal.actions.map { it.title },
            )
            assertNull(meal.extras.getString(Notification.EXTRA_TEXT))
            clearPostedNotifications()

            post(
                ReminderType.ONESHOT,
                requestCode = 402,
                oneShotId = "oneshot-ai-off",
                aiEnabled = false,
            )
            val oneShot = postedNotification()!!
            assertEquals(
                DEEP_LINK_NUTRITION,
                shadowOf(oneShot.contentIntent).savedIntent.data.toString(),
            )
            assertEquals(listOf("Snooze"), oneShot.actions.map { it.title })
        } finally {
            clearSettings()
        }
    }

    @Test
    fun `an unknown wire value posts nothing but still re-arms the schedule`() {
        // An alarm (or a snooze) armed by another version carries a type this build
        // does not know. It has no notification to post, but dropping the fire would
        // stop the reminder schedule it interrupted, so `onReceive` must not return
        // on it: this drives that entry point.
        assertNull(ReminderType.fromWire("unknown_future_type"))
        ReminderSettingsStore(context).restore(ReminderSettings(mealEnabled = true))
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            // The restore itself arms the schedule: start empty, so the assertion
            // below can only hold if the unknown fire re-armed.
            ReminderScheduler(context).cancelAll()
            assertEquals(0, shadowOf(alarmManager).scheduledAlarms.size)

            val receiver = ReminderReceiver(
                nutritionRepo = { error("an unknown type never reads the diary") },
                appStartup = { error("an unknown type is not diary-aware") },
                uiPrefs = { UiPrefs(context) },
            )
            // Snoozed shape: the path that used to end in a silent stop.
            receiver.onReceive(
                context,
                Intent(ReminderReceiver.ACTION).apply {
                    putExtra(ReminderReceiver.EXTRA_TYPE, "unknown_future_type")
                    putExtra(ReminderReceiver.EXTRA_SNOOZE, true)
                },
            )
            // `onReceive` works on App.appScope: idle the main looper until the
            // re-arm lands rather than guessing a delay.
            val deadline = System.currentTimeMillis() + 10_000
            while (shadowOf(alarmManager).scheduledAlarms.isEmpty() &&
                System.currentTimeMillis() < deadline
            ) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }

            assertEquals(null, postedNotification())
            assertTrue(shadowOf(alarmManager).scheduledAlarms.isNotEmpty())
        } finally {
            ReminderSettingsStore(context).restore(ReminderSettings())
        }
    }

    @Test
    fun `an unknown wire value on a snooze action still arms the later fire`() {
        // The action receiver answers a snooze tap synchronously, so this drives the
        // real entry point. A wire value this build does not know is carried through
        // as given: the later fire posts nothing here, but the snooze is not dropped.
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        ReminderScheduler(context).cancelAll()
        assertEquals(0, shadowOf(alarmManager).scheduledAlarms.size)

        val intent = Intent(NotificationActionReceiver.ACTION_SNOOZE).apply {
            putExtra(ReminderReceiver.EXTRA_TYPE, "unknown_future_type")
            putExtra(ReminderReceiver.EXTRA_REQUEST_CODE, 205)
            putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, 4242)
        }
        NotificationActionReceiver(
            nutritionRepo = { error("a snooze never reads the diary") },
            appStartup = { error("a snooze never waits for startup") },
        ).onReceive(context, intent)

        val alarms = shadowOf(alarmManager).scheduledAlarms
        assertEquals(1, alarms.size)
        val fired = shadowOf(alarms.single().operation).savedIntent
        assertEquals("unknown_future_type", fired.getStringExtra(ReminderReceiver.EXTRA_TYPE))
        assertTrue(fired.getBooleanExtra(ReminderReceiver.EXTRA_SNOOZE, false))
    }

    @Test
    fun `meal notification keeps two actions regardless of ai and prompt`() {
        seedSettings(ReminderSettings(chatPrompt = "Ask about dinner"))
        try {
            post(ReminderType.MEAL, requestCode = 205)
            val notification = postedNotification()
            assertNotNull(notification)
            assertEquals(
                listOf("Log", "Snooze"),
                notification!!.actions.map { it.title },
            )
            assertEquals(
                "Ask about dinner",
                notification.extras.getString(Notification.EXTRA_TEXT),
            )
            clearPostedNotifications()

            post(ReminderType.MEAL, requestCode = 205, aiEnabled = false)
            val aiOff = postedNotification()
            assertNotNull(aiOff)
            assertEquals(
                listOf("Log", "Snooze"),
                aiOff!!.actions.map { it.title },
            )
            assertNull(aiOff.extras.getString(Notification.EXTRA_TEXT))
        } finally {
            clearSettings()
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "ru-rRU")
    fun `russian notification action labels stay short and keep every action`() {
        seedSettings(ReminderSettings(chatPrompt = "Dinner idea"))
        try {
            post(ReminderType.MEAL, requestCode = 205)
            val meal = postedNotification()
            assertNotNull(meal)
            assertEquals(
                listOf("Записать", "Отложить"),
                meal!!.actions.map { it.title },
            )
            clearPostedNotifications()

            post(ReminderType.EVENING, requestCode = 210)
            val evening = postedNotification()
            assertNotNull(evening)
            assertEquals(
                listOf("Записать", "Отложить"),
                evening!!.actions.map { it.title },
            )
            clearPostedNotifications()

            post(ReminderType.WATER, requestCode = 105)
            val water = postedNotification()
            assertNotNull(water)
            assertEquals(
                listOf("Выпить", "Отложить"),
                water!!.actions.map { it.title },
            )
            clearPostedNotifications()

            post(ReminderType.MEASUREMENT, requestCode = 211)
            val measurement = postedNotification()
            assertNotNull(measurement)
            assertEquals(
                listOf("Записать"),
                measurement!!.actions.map { it.title },
            )
            for (notification in listOf(meal, evening, water, measurement)) {
                notification.actions.forEach { action ->
                    // Regression guard for the action buttons: every label fits
                    // the 8-char bound, including MEASUREMENT's "Записать".
                    assertTrue(
                        "action label must not truncate: ${action.title}",
                        action.title.toString().length <= 8,
                    )
                }
            }
        } finally {
            clearSettings()
        }
    }

    @Test
    fun `snooze action round trip keeps the original slot notification id`() {
        seedSettings(ReminderSettings(mealEnabled = true, chatPrompt = "Ask about dinner"))
        try {
            val originalRequestCode = 205
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val expectedId = ReminderReceiver.notificationIdFor(originalRequestCode)
            post(ReminderType.MEAL, requestCode = originalRequestCode)
            val original = postedNotification()
            assertNotNull(original)
            assertNotNull(shadowOf(manager).getNotification(expectedId))
            val snoozeAction = original!!.actions.single {
                it.title == context.getString(R.string.notif_action_snooze)
            }
            val snoozeIntent = shadowOf(snoozeAction.actionIntent).savedIntent
            assertEquals(NotificationActionReceiver.ACTION_SNOOZE, snoozeIntent.action)
            assertEquals(
                originalRequestCode,
                snoozeIntent.getIntExtra(ReminderReceiver.EXTRA_REQUEST_CODE, -1),
            )
            assertEquals(
                expectedId,
                snoozeIntent.getIntExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, -1),
            )

            // Drive the real snooze action: it dismisses the notification and
            // arms the later fire.
            NotificationActionReceiver(
                nutritionRepo = { error("a snooze never reads the diary") },
                appStartup = { error("a snooze never waits for startup") },
            ).onReceive(context, snoozeIntent)
            assertNull(shadowOf(manager).getNotification(expectedId))
            val snoozeAlarm = shadowOf(alarmManager).scheduledAlarms.single {
                shadowOf(it.operation).savedIntent
                    .getBooleanExtra(ReminderReceiver.EXTRA_SNOOZE, false)
            }
            assertEquals(
                ReminderScheduler.SNOOZE_REQUEST_BASE + originalRequestCode,
                shadowOf(snoozeAlarm.operation).requestCode,
            )
            val fired = shadowOf(snoozeAlarm.operation).savedIntent
            assertEquals(
                originalRequestCode,
                fired.getIntExtra(ReminderReceiver.EXTRA_REQUEST_CODE, -1),
            )

            // The snoozed fire delivers the message the armed alarm carries.
            post(
                ReminderType.fromWire(
                    fired.getStringExtra(ReminderReceiver.EXTRA_TYPE),
                )!!,
                requestCode = fired.getIntExtra(ReminderReceiver.EXTRA_REQUEST_CODE, -1),
                mealType = fired.getStringExtra(ReminderReceiver.EXTRA_MEAL_TYPE),
                oneShotId = fired.getStringExtra(ReminderReceiver.EXTRA_ONESHOT_ID),
                snoozedMessage = fired.getStringExtra(ReminderReceiver.EXTRA_ONESHOT_MESSAGE),
                snooze = fired.getBooleanExtra(ReminderReceiver.EXTRA_SNOOZE, false),
            )
            val snoozed = shadowOf(manager).getNotification(expectedId)
            assertNotNull(snoozed)
            assertEquals(
                listOf("Log", "Snooze"),
                snoozed!!.actions.map { it.title },
            )
        } finally {
            clearSettings()
        }
    }
}
