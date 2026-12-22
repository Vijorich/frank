package app.frank.di

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.frank.backup.BackupPrefs
import app.frank.backup.BackupSecrets
import app.frank.chatvm.ChatSettings
import app.frank.connections.AutoConnector
import app.frank.context.ContextSettings
import app.frank.crash.CrashLog
import app.frank.db.AppDatabase
import app.frank.db.TestDb
import app.frank.db.DatabaseSchemaMismatchException
import app.frank.db.TestStores
import app.frank.healthconnect.HealthConnectPrefs
import app.frank.models.ModelSelection
import app.frank.notify.ReminderSettingsStore
import app.frank.personas.PersonaRepository
import app.frank.settings.UiPrefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppStartupTest {

    private val defaultAbis = AppStartup.deviceAbisProvider

    @After
    fun restoreAbis() {
        AppStartup.deviceAbisProvider = defaultAbis
    }

    @Test
    fun `database open failure surfaces startupError and dataReady stays false`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { error("unreachable") },
            householdStore = { error("unreachable") },
            chatStore = { error("unreachable") },
            personaStore = { error("unreachable") },
            personaRepo = { error("unreachable") },
            healthProfileStore = { error("unreachable") },
            modelSelection = { error("unreachable") },
            settingsSeeds = StartupSettingsSeeds(),
        )
        val failure = IllegalStateException("db open failed")
        startup.openDatabase = { throw failure }
        CrashLog.resetForTest()
        CrashLog.install(app)

        startup.start()

        val surfaced = runBlocking {
            withTimeout(10_000) { startup.startupError.filterNotNull().first() }
        }
        assertSame(failure, surfaced)
        assertFalse(startup.dataReady.value)
        // An open failure is deterministic: the file is unchanged, so a Retry would
        // repeat it. The gate offers a reset or a restart instead.
        assertFalse(startup.retryable.value)
        assertEquals(StartupFailureKind.DATABASE, startup.failureKind.value)
        // Support has no other channel: the failure must land in the crash log the
        // About screen can share.
        val record = CrashLog.latest(app)
        assertNotNull("startup failure was not recorded", record)
        assertTrue(record!!.readText().contains("db open failed"))
    }

    @Test
    fun `store load failure is terminal instead of offering a dead retry`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { error("store load failed") },
            householdStore = { error("store load failed") },
            chatStore = { error("store load failed") },
            personaStore = { error("store load failed") },
            personaRepo = { error("store load failed") },
            healthProfileStore = { error("store load failed") },
            modelSelection = { error("store load failed") },
            settingsSeeds = StartupSettingsSeeds(),
        )
        startup.openDatabase = { TestDb.inMemory() }

        startup.start()

        runBlocking { withTimeout(10_000) { startup.startupError.filterNotNull().first() } }
        assertFalse(startup.retryable.value)
        assertEquals(StartupFailureKind.STORE, startup.failureKind.value)
    }

    @Test
    fun `settings seed failure is retryable and retry re-invokes the thunk`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = TestDb.inMemory()
        val nutrition = TestStores.nutrition(db)
        val household = TestStores.household(db)
        val chat = TestStores.chat(db, File(app.filesDir, "chat-photos-seed-retry"))
        val personas = TestStores.personas(db)
        val health = TestStores.health(db)

        val uiPrefsAttempts = java.util.concurrent.atomic.AtomicInteger(0)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { nutrition },
            householdStore = { household },
            chatStore = { chat },
            personaStore = { personas },
            personaRepo = { PersonaRepository(personas) },
            healthProfileStore = { health },
            modelSelection = { ModelSelection(app) },
            settingsSeeds = StartupSettingsSeeds(
                // Transient on the first read, healthy afterwards: exactly the
                // DataStore failure a retry must be able to heal.
                uiPrefs = {
                    if (uiPrefsAttempts.incrementAndGet() == 1) {
                        error("transient DataStore read failure")
                    }
                    UiPrefs(app)
                },
                backupPrefs = { BackupPrefs(app) },
                backupSecrets = { BackupSecrets(app) },
                chatSettings = { ChatSettings(app) },
                contextSettings = { ContextSettings(app) },
                reminderSettingsStore = { ReminderSettingsStore(app) },
                healthConnectPrefs = { HealthConnectPrefs(app) },
            ),
        )
        startup.openDatabase = { db }

        startup.start()
        runBlocking { withTimeout(10_000) { startup.startupError.filterNotNull().first() } }
        assertTrue("a seed failure must keep Retry", startup.retryable.value)
        assertEquals(StartupFailureKind.SETTINGS, startup.failureKind.value)
        assertFalse(startup.dataReady.value)

        startup.retry()

        // retry() re-ran start(), which re-invoked the thunk rather than reusing the
        // failed construction; the second attempt succeeds and startup completes.
        runBlocking { withTimeout(10_000) { startup.dataReady.first { it } } }
        assertEquals(2, uiPrefsAttempts.get())
        assertTrue(startup.retryable.value)
    }

    @Test
    fun `a store failure alongside a seed failure keeps startup terminal`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { error("store load failed") },
            householdStore = { error("store load failed") },
            chatStore = { error("store load failed") },
            personaStore = { error("store load failed") },
            personaRepo = { error("store load failed") },
            healthProfileStore = { error("store load failed") },
            modelSelection = { error("store load failed") },
            settingsSeeds = StartupSettingsSeeds(uiPrefs = { error("seed failed") }),
        )
        startup.openDatabase = { TestDb.inMemory() }

        startup.start()
        runBlocking { withTimeout(10_000) { startup.startupError.filterNotNull().first() } }

        // The store failure is terminal; the seed's retryability must not mask it.
        assertFalse(startup.retryable.value)
    }

    @Test
    fun `model selection failure alone is retryable`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = TestDb.inMemory()
        val nutrition = TestStores.nutrition(db)
        val household = TestStores.household(db)
        val chat = TestStores.chat(db, File(app.filesDir, "chat-photos-model-retry"))
        val personas = TestStores.personas(db)
        val health = TestStores.health(db)

        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { nutrition },
            householdStore = { household },
            chatStore = { chat },
            personaStore = { personas },
            personaRepo = { PersonaRepository(personas) },
            healthProfileStore = { health },
            modelSelection = { error("transient read failed") },
            settingsSeeds = StartupSettingsSeeds(),
        )
        startup.openDatabase = { TestDb.inMemory() }

        startup.start()

        runBlocking { withTimeout(10_000) { startup.startupError.filterNotNull().first() } }
        assertTrue(
            "a model-selection constructor read is a SEED failure and must keep Retry",
            startup.retryable.value,
        )
    }

    @Test
    fun `schema mismatch is terminal and retry is a no-op`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { error("unreachable") },
            householdStore = { error("unreachable") },
            chatStore = { error("unreachable") },
            personaStore = { error("unreachable") },
            personaRepo = { error("unreachable") },
            healthProfileStore = { error("unreachable") },
            modelSelection = { error("unreachable") },
            settingsSeeds = StartupSettingsSeeds(),
        )
        var opens = 0
        startup.openDatabase = {
            opens++
            throw DatabaseSchemaMismatchException(
                "Room cannot verify the data integrity. Expected identity hash: x, found: y",
            )
        }

        startup.start()
        runBlocking { withTimeout(10_000) { startup.startupError.filterNotNull().first() } }

        assertFalse(startup.retryable.value)
        assertEquals(StartupFailureKind.DATABASE_SCHEMA, startup.failureKind.value)
        startup.retry()
        assertEquals(1, opens)
    }

    @Test
    fun `awaitDataReady rethrows the startup failure instead of hanging forever`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { error("unreachable") },
            householdStore = { error("unreachable") },
            chatStore = { error("unreachable") },
            personaStore = { error("unreachable") },
            personaRepo = { error("unreachable") },
            healthProfileStore = { error("unreachable") },
            modelSelection = { error("unreachable") },
            settingsSeeds = StartupSettingsSeeds(),
        )
        val failure = IllegalStateException("db open failed")
        startup.openDatabase = { throw failure }
        startup.start()
        runBlocking { withTimeout(10_000) { startup.startupError.filterNotNull().first() } }

        val thrown = assertThrows(IllegalStateException::class.java) {
            runBlocking { startup.awaitDataReady() }
        }
        assertSame(failure, thrown)
    }

    @Test
    fun `the terminal outcome carries the failure the merge emitted`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { error("unreachable") },
            householdStore = { error("unreachable") },
            chatStore = { error("unreachable") },
            personaStore = { error("unreachable") },
            personaRepo = { error("unreachable") },
            healthProfileStore = { error("unreachable") },
            modelSelection = { error("unreachable") },
            settingsSeeds = StartupSettingsSeeds(),
        )
        val failure = IllegalStateException("db open failed")
        startup.openDatabase = { throw failure }
        startup.start()
        withTimeout(10_000) { startup.startupError.filterNotNull().first() }

        // The outcome carries the emitted Throwable itself, and a retry cannot clear a
        // deterministic open failure: the file is unchanged, so a second start would
        // fail identically. Reported outcome and observable state stay in agreement.
        val emitted = withTimeout(10_000) { startup.startupOutcome.first() }
        startup.openDatabase = { CompletableDeferred<AppDatabase>().await() }
        startup.retry()
        assertEquals(failure, startup.startupError.value)
        assertFalse(startup.dataReady.value)
        assertSame(failure, emitted)
    }

    @Test
    fun `retry on a deterministic open failure neither reopens nor clears the error`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { error("unreachable") },
            householdStore = { error("unreachable") },
            chatStore = { error("unreachable") },
            personaStore = { error("unreachable") },
            personaRepo = { error("unreachable") },
            healthProfileStore = { error("unreachable") },
            modelSelection = { error("unreachable") },
            settingsSeeds = StartupSettingsSeeds(),
        )
        var opens = 0
        val failure = IllegalStateException("db open failed")
        startup.openDatabase = {
            opens++
            throw failure
        }
        startup.start()
        withTimeout(10_000) { startup.startupError.filterNotNull().first() }

        val waiter = async(Dispatchers.Unconfined) { runCatching { startup.awaitDataReady() } }
        startup.retry()

        // The gate offers reset/restart instead: re-running the identical open over the
        // identical file can only reproduce the failure, and a cleared error with
        // dataReady still false would let a waiter believe startup succeeded.
        assertEquals(1, opens)
        assertEquals(failure, startup.startupError.value)
        assertFalse(startup.dataReady.value)
        assertSame(failure, withTimeout(10_000) { waiter.await() }.exceptionOrNull())
    }

    @Test
    fun `32-bit-only device fails startup before opening the database`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { error("unreachable") },
            householdStore = { error("unreachable") },
            chatStore = { error("unreachable") },
            personaStore = { error("unreachable") },
            personaRepo = { error("unreachable") },
            healthProfileStore = { error("unreachable") },
            modelSelection = { error("unreachable") },
            settingsSeeds = StartupSettingsSeeds(),
        )
        AppStartup.deviceAbisProvider = { listOf("armeabi-v7a") }
        var opens = 0
        startup.openDatabase = {
            opens++
            TestDb.inMemory()
        }

        startup.start()

        assertTrue(startup.unsupportedDevice.value)
        assertFalse(startup.dataReady.value)
        assertFalse(startup.retryable.value)
        assertTrue(startup.startupError.value is UnsupportedOperationException)
        // The bundled SQLite driver would throw UnsatisfiedLinkError on first open:
        // the guard must stop before any connection is made.
        assertEquals(0, opens)
        // awaitDataReady is terminal on the startupError merge, so background
        // consumers stop instead of hanging on dataReady.
        assertThrows(UnsupportedOperationException::class.java) {
            runBlocking { startup.awaitDataReady() }
        }
        // Retry is a no-op: no retry can add a missing ABI.
        startup.retry()
        assertEquals(0, opens)
        assertTrue(startup.unsupportedDevice.value)
    }

    @Test
    fun `64-bit device passes the guard and opens the database`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { error("store load failed") },
            householdStore = { error("store load failed") },
            chatStore = { error("store load failed") },
            personaStore = { error("store load failed") },
            personaRepo = { error("store load failed") },
            healthProfileStore = { error("store load failed") },
            modelSelection = { error("store load failed") },
            settingsSeeds = StartupSettingsSeeds(),
        )
        AppStartup.deviceAbisProvider = { listOf("arm64-v8a", "armeabi-v7a") }
        var opens = 0
        startup.openDatabase = {
            opens++
            TestDb.inMemory()
        }

        startup.start()

        // The store loaders fail on purpose; reaching startupError proves the guard
        // let startup proceed instead of taking the unsupported-device path.
        runBlocking { withTimeout(10_000) { startup.startupError.filterNotNull().first() } }
        assertFalse(startup.unsupportedDevice.value)
        assertEquals(1, opens)
    }

    @Test
    fun `every DataStore-backed singleton is seeded on the IO loader before dataReady`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = TestDb.inMemory()
        val nutrition = TestStores.nutrition(db)
        val household = TestStores.household(db)
        val chat = TestStores.chat(db, File(app.filesDir, "chat-photos-seed-test"))
        val personas = TestStores.personas(db)
        val health = TestStores.health(db)

        val seeded = ConcurrentHashMap.newKeySet<String>()
        fun <T> recorded(name: String, build: () -> T): () -> T = {
            build().also { seeded += name }
        }
        // One probe instance for the loader's non-fatal vault seed and the parallel
        // settings thunk, matching the graph's singleton.
        val vaultSecrets = lazy { BackupSecrets(app) }

        val startup = AppStartup(
            app = app,
            scope = scope,
            autoConnector = AutoConnector(scope, { emptyList() }, { }),
            nutritionStore = { nutrition },
            householdStore = { household },
            chatStore = { chat },
            personaStore = { personas },
            personaRepo = { PersonaRepository(personas) },
            healthProfileStore = { health },
            modelSelection = { ModelSelection(app) },
            settingsSeeds = StartupSettingsSeeds(
                uiPrefs = recorded("uiPrefs") { UiPrefs(app) },
                backupPrefs = recorded("backupPrefs") { BackupPrefs(app) },
                backupSecrets = recorded("backupSecrets") { vaultSecrets.value },
                chatSettings = recorded("chatSettings") { ChatSettings(app) },
                contextSettings = recorded("contextSettings") { ContextSettings(app) },
                reminderSettingsStore = recorded("reminderSettingsStore") {
                    ReminderSettingsStore(app)
                },
                healthConnectPrefs = recorded("healthConnectPrefs") { HealthConnectPrefs(app) },
            ),
        )
        startup.openDatabase = { db }

        startup.start()

        // The seeds are awaited by the same parallel load that flips dataReady, so
        // dataReady proves composition never has to run their blocking seed read.
        runBlocking { withTimeout(10_000) { startup.dataReady.first { it } } }
        assertEquals(
            setOf(
                "uiPrefs",
                "backupPrefs",
                "backupSecrets",
                "chatSettings",
                "contextSettings",
                "reminderSettingsStore",
                "healthConnectPrefs",
            ),
            seeded,
        )
    }
}
