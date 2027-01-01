package app.frank.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.core.app.NotificationCompat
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
import app.frank.db.AppDatabase
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.di.AppStartup
import app.frank.di.StartupSettingsSeeds
import app.frank.healthconnect.HealthConnectPrefs
import app.frank.models.ModelSelection
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.personas.PersonaRepository
import app.frank.personas.PersonaStore
import app.frank.settings.UiPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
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
import java.util.concurrent.TimeUnit

/**
 * The water reminder has no action buttons and does not auto-cancel, so the quick
 * log broadcast is its only dismissal path: success and tracking-off dismiss it,
 * a timeout keeps it and posts the failure notice.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NotificationActionReceiverTest {

    private val context: Context = ApplicationProvider.getApplicationContext<Application>()

    private val manager: NotificationManager
        get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val notificationId = ReminderReceiver.notificationIdFor(205)

    private var startupScope: CoroutineScope? = null
    private var dbRef: AppDatabase? = null
    private var personaStoreMemo: PersonaStore? = null

    @Before
    fun setUp() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
        manager.cancelAll()
    }

    @After
    fun tearDown() {
        startupScope?.cancel()
        startupScope = null
        manager.cancelAll()
    }

    @Test
    fun `ready tap logs a quick glass and cancels its notification`() {
        val repo = waterRepo(trackingEnabled = true)
        val startup = readyStartup()
        postWaterReminder(notificationId)
        val receiver = NotificationActionReceiver(
            nutritionRepo = { repo },
            appStartup = { startup },
        )

        receiver.onReceive(context, quickWaterIntent(notificationId))

        awaitMainUntil("quick-water log did not cancel the reminder") {
            shadowOf(manager).getNotification(notificationId) == null
        }
        val logged = repo.water.value.single()
        assertEquals(NutritionRepository.QUICK_WATER_ML, logged.amountMl)
        assertEquals(250, logged.amountMl)
        assertNull(findFailureNotification())
    }

    @Test
    fun `ready tap with tracking off cancels quietly without logging or notice`() {
        val repo = waterRepo(trackingEnabled = false)
        val startup = readyStartup()
        postWaterReminder(notificationId)
        val receiver = NotificationActionReceiver(
            nutritionRepo = { repo },
            appStartup = { startup },
        )

        receiver.onReceive(context, quickWaterIntent(notificationId))

        awaitMainUntil("tracking-off tap did not dismiss the reminder") {
            shadowOf(manager).getNotification(notificationId) == null
        }
        assertTrue(repo.water.value.isEmpty())
        assertNull(findFailureNotification())
    }

    @Test
    fun `tap before data is ready keeps the reminder and posts the failure notice`() {
        val repo = waterRepo(trackingEnabled = true)
        val startup = stalledStartup()
        postWaterReminder(notificationId)
        val receiver = NotificationActionReceiver(
            nutritionRepo = { repo },
            appStartup = { startup },
        ).apply { readyTimeoutMs = 50 }

        receiver.onReceive(context, quickWaterIntent(notificationId))

        awaitMainUntil("timed-out tap did not post the failure notice") {
            findFailureNotification() != null
        }
        assertNotNull(shadowOf(manager).getNotification(notificationId))
        val failure = findFailureNotification()
        assertNotNull(failure)
        assertEquals(
            context.getString(R.string.notif_water_action_failed_text),
            failure!!.extras.getString(Notification.EXTRA_TEXT),
        )
        assertTrue(repo.water.value.isEmpty())
    }

    private fun waterRepo(trackingEnabled: Boolean): NutritionRepository =
        TestRepos.nutrition().apply {
            updateSettings { it.copy(waterTrackingEnabled = trackingEnabled) }
        }

    private fun postWaterReminder(id: Int) {
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_WATER)
            .setSmallIcon(R.drawable.ic_stat_frank)
            .setContentTitle(context.getString(R.string.notif_water_title))
            .build()
        manager.notify(id, notification)
    }

    private fun quickWaterIntent(id: Int): Intent =
        Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_QUICK_WATER
            putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, id)
        }

    private fun findFailureNotification(): Notification? =
        shadowOf(manager).allNotifications.firstOrNull {
            it.extras.getString(Notification.EXTRA_TITLE) ==
                context.getString(R.string.notif_water_action_failed_title)
        }

    /** Main.immediate appScope work resumes on the Robolectric main looper; pump it
     *  while also advancing the clock so timeout callbacks can fire. */
    private fun awaitMainUntil(message: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        assertTrue(message, condition())
    }

    private fun readyStartup(): AppStartup =
        newStartup { TestDb.inMemory() }.also { startup ->
            runBlocking { withTimeout(15_000) { startup.awaitDataReady() } }
        }

    private fun stalledStartup(): AppStartup = newStartup { awaitCancellation() }

    private fun newStartup(
        openDatabase: suspend (Application) -> AppDatabase,
    ): AppStartup {
        KeyVault.factory = { ObfuscatedKeyVault(it) }
        val app = context as Application
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        startupScope = scope
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { TestStores.nutrition(dbRef!!) },
            householdStore = { TestStores.household(dbRef!!) },
            chatStore = { TestStores.chat(dbRef!!, File(app.cacheDir, "action-receiver-chats")) },
            personaStore = { personaStoreRef() },
            personaRepo = { PersonaRepository(personaStoreRef()) },
            healthProfileStore = { TestStores.health(dbRef!!) },
            modelSelection = { ModelSelection(app) },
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
}
