package app.frank.nutritionui

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.frank.backup.FullBackupSources
import app.frank.backup.local
import app.frank.backup.readFullBackup
import app.frank.backup.writeFullExportZip
import app.frank.household.Recipe
import app.frank.nutrition.ImportRow
import app.frank.nutrition.NutritionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.seconds

/**
 * BackupViewModel effects + state transitions. The export/restore/import blocks hop to
 * Dispatchers.Default/IO, so the tests run on [runBlocking] with real-time waits instead of
 * the virtual clock — Turbine timeouts here are wall-clock timeouts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class BackupViewModelTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val testPassphrase = "test-passphrase".toCharArray()
    private val scopes = mutableListOf<CoroutineScope>()
    private val vms = mutableListOf<BackupViewModel>()
    private var openSources: FullBackupSources? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        // The VM hops to real IO/Default inside export/restore/import; cancelled scopes must
        // fully drain before resetMain, or a late resumption races the next class's setMain.
        vms.forEach { it.viewModelScope.cancel() }
        val deadline = System.currentTimeMillis() + 10_000
        while (
            System.currentTimeMillis() < deadline &&
            vms.any { vm -> vm.viewModelScope.coroutineContext[Job]!!.children.any { !it.isCompleted } }
        ) {
            Thread.sleep(10)
        }
        // A stuck child past the deadline is a failure, not something to shrug off:
        // silently proceeding lets it resumption-race Dispatchers.resetMain() below.
        val stuck =
            vms.filter { vm -> vm.viewModelScope.coroutineContext[Job]!!.children.any { !it.isCompleted } }
        assertTrue("viewModelScope children did not finish within 10 s: $stuck", stuck.isEmpty())
        vms.clear()
        scopes.forEach { it.cancel() }
        scopes.clear()
        closeSources()
        shadowOf(Looper.getMainLooper()).idle()
        Dispatchers.resetMain()
    }

    private fun newVm(sources: FullBackupSources): BackupViewModel =
        BackupViewModel(sources).also { vms += it }

    private fun sources(name: String): FullBackupSources {
        val dir = File(context.cacheDir, "bvm-$name-${System.nanoTime()}").apply { mkdirs() }
        return FullBackupSources.local(context, dir).also { openSources = it }
    }

    private fun closeSources() {
        openSources?.close()
        openSources = null
    }

    private fun mealFields(description: String) = NutritionRepository.MealFields(
        description = description,
        mealType = "breakfast",
        calories = 300.0,
        proteinG = 10.0,
        carbsG = null,
        fatG = null,
        fiberG = null,
        sugarG = null,
        caffeineMg = null,
        notes = null,
    )

    /** Keeps a real collector on `vm.state` (stateIn is WhileSubscribed) and returns its latest value. */
    private fun watch(vm: BackupViewModel): AtomicReference<BackupUiState> {
        val ref = AtomicReference(vm.state.value)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scopes += scope
        scope.launch { vm.state.collect { ref.set(it) } }
        return ref
    }

    private suspend fun awaitState(
        ref: AtomicReference<BackupUiState>,
        timeoutMs: Long = 10_000,
        predicate: (BackupUiState) -> Boolean,
    ): BackupUiState {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val state = ref.get()
            if (predicate(state)) return state
            delay(10)
        }
        error("state never matched; last=${ref.get()}")
    }

    private fun importRow(sourceId: String?, description: String) = ImportRow(
        sourceId = sourceId,
        timezone = null,
        loggedAtIso = "2026-01-15T08:00",
        mealType = "breakfast",
        description = description,
        calories = 300.0,
        proteinG = 10.0,
        carbsG = null,
        fatG = null,
        fiberG = null,
        sugarG = null,
        caffeineMg = null,
        notes = null,
    )

    @Test
    fun `initial state counts every domain and starts idle`() = runBlocking<Unit> {
        val sources = sources("counts")
        sources.nutritionRepo.logMeal(mealFields("Oats"), "2026-06-20T08:00:00Z", "k1")
        sources.nutritionRepo.logWater(250, "2026-06-20T08:05:00Z", "w1")
        sources.nutritionRepo.logWeight(72_000.0, "2026-06-20T07:00:00Z", "wt1")
        sources.chatStore.create()
        sources.householdStore.updateRecipes {
            it + Recipe(
                id = "r1", title = "Soup", ingredients = emptyList(), steps = emptyList(),
                createdAtIso = "2026-06-20T08:00:00Z",
            )
        }
        val vm = newVm(sources)
        val ref = watch(vm)

        val state = awaitState(ref) {
            it.mealCount == 1 && it.waterCount == 1 && it.weightCount == 1 &&
                it.chatCount == 1 && it.recipeCount == 1
        }
        assertNull(state.busy)
        assertFalse(state.building)
        assertFalse(state.ready)
        assertFalse(state.exportError)
        assertSame(CsvState.Idle, state.csv)
        assertSame(RestoreState.Idle, state.restore)
        assertNull(state.pendingRestore)
    }

    @Test
    fun `export streams a readable zip, emits ExportReady, and onExportShared marks ready`() =
        runBlocking<Unit> {
            val sources = sources("export")
            sources.nutritionRepo.logMeal(mealFields("Oats"), "2026-06-20T08:00:00Z", "k1")
            val vm = newVm(sources)
            val ref = watch(vm)
            val target = File(
                ApplicationProvider.getApplicationContext<Context>().cacheDir,
                "export-test-${System.nanoTime()}.zip"
            )

            vm.effects.test(timeout = 10.seconds) {
                vm.export(target, testPassphrase)
                val effect = awaitItem()
                assertTrue(effect is BackupEffect.ExportReady)
                val zip = (effect as BackupEffect.ExportReady).file.readBytes()
                assertTrue(zip.isNotEmpty())
                val parsed = readFullBackup(zip.inputStream(), testPassphrase)
                assertNotNull("export zip must parse back", parsed)
                assertEquals(listOf("Oats"), parsed!!.backup.nutrition.meals.map { it.description })
                expectNoEvents()
            }
            target.delete()

            // building clears before the effect is sent, so the settled state is already in place.
            val state = awaitState(ref) { !it.building }
            assertFalse(state.exportError)

            vm.onExportShared()
            assertTrue(awaitState(ref) { it.ready }.ready)
        }

    @Test
    fun `a failed export flips exportError and emits no effect`() = runBlocking<Unit> {
        val sources = sources("exportfail")
        sources.chatStore.create()
        val vm = newVm(sources)
        val ref = watch(vm)
        awaitState(ref) { it.chatCount == 1 }

        val received = ConcurrentLinkedQueue<BackupEffect>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scopes += scope
        scope.launch { vm.effects.collect { received.add(it) } }

        // Closing the database makes exportChats() hit a closed connection pool.
        closeSources()
        vm.export(
            File(
                ApplicationProvider.getApplicationContext<Context>().cacheDir,
                "export-fail-${System.nanoTime()}.zip"
            ),
            testPassphrase,
        )

        val state = awaitState(ref) { it.exportError }
        assertFalse(state.building)
        assertTrue("no ExportReady on failure", received.isEmpty())
    }

    @Test
    fun `a second export while building is ignored`() = runBlocking<Unit> {
        val sources = sources("exportguard")
        val vm = newVm(sources)
        vm.effects.test(timeout = 10.seconds) {
            val target = File(
                ApplicationProvider.getApplicationContext<Context>().cacheDir,
                "export-guard-${System.nanoTime()}.zip"
            )
            vm.export(target, testPassphrase)
            vm.export(target, testPassphrase) // building guard: only one file is produced
            awaitItem()
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a null csv pick ends in Error with busy cleared`() = runBlocking<Unit> {
        val sources = sources("csvnull")
        val vm = newVm(sources)
        val ref = watch(vm)
        vm.onCsvPicked(null, context.contentResolver)
        val state = awaitState(ref) { it.csv is CsvState.Error }
        // A CSV failure reports into the CSV slot only.
        assertSame(RestoreState.Idle, state.restore)
        assertNull(state.busy)
    }

    @Test
    fun `a valid csv stages the parsed preview`() = runBlocking<Unit> {
        val sources = sources("csvok")
        val vm = newVm(sources)
        val ref = watch(vm)
        vm.onCsvPicked(
            pickedUri(
                "Date,Meal,Calories\n2026-01-15,Breakfast,300\n2026-01-15,Lunch,700",
                "csv"
            ), context.contentResolver
        )
        val state = awaitState(ref) { it.csv is CsvState.Preview }
        val preview = state.csv as CsvState.Preview
        assertEquals(2, preview.outcome.rows.size)
        assertEquals(300.0, preview.outcome.rows[0].calories!!, 0.0)
        assertNull(state.busy)
    }

    @Test
    fun `importCsv counts added rows and skips a replay of the same row`() = runBlocking<Unit> {
        val sources = sources("import")
        val vm = newVm(sources)
        val ref = watch(vm)
        val row = importRow("s1", "Oats")

        vm.importCsv(listOf(row))
        val first = awaitState(ref) { it.csv is CsvState.Done }
        assertEquals(CsvState.Done(added = 1, skipped = 0), first.csv)
        assertEquals(1, sources.nutritionRepo.meals.value.size)

        vm.importCsv(listOf(row))
        val second = awaitState(ref) {
            (it.csv as? CsvState.Done)?.let { d -> d.added == 0 && d.skipped == 1 } == true
        }
        assertEquals(CsvState.Done(added = 0, skipped = 1), second.csv)
        assertEquals(1, sources.nutritionRepo.meals.value.size)
        assertNull(second.busy)
    }

    @Test
    fun `a null backup pick ends in ParseError`() = runBlocking<Unit> {
        val sources = sources("picknull")
        val vm = newVm(sources)
        val ref = watch(vm)
        vm.onBackupPicked(null, context.contentResolver, testPassphrase)
        val state = awaitState(ref) { it.restore is RestoreState.ParseError }
        assertNull(state.pendingRestore)
        assertNull(state.busy)
    }

    @Test
    fun `garbage bytes end in ParseError`() = runBlocking<Unit> {
        val sources = sources("pickgarbage")
        val vm = newVm(sources)
        val ref = watch(vm)
        vm.onBackupPicked(pickedUri(byteArrayOf(1, 2, 3, 4, 5)), context.contentResolver, testPassphrase)
        awaitState(ref) { it.restore is RestoreState.ParseError }
    }

    @Test
    fun `a valid zip stages pendingRestore and dismiss clears it`() = runBlocking<Unit> {
        val sources = sources("stage")
        sources.nutritionRepo.logMeal(mealFields("Oats"), "2026-06-20T08:00:00Z", "k1")
        val zip = exportZip(sources)
        val vm = newVm(sources)
        val ref = watch(vm)

        vm.onBackupPicked(pickedUri(zip), context.contentResolver, testPassphrase)
        val staged = awaitState(ref) { it.pendingRestore != null }
        assertSame(RestoreState.Idle, staged.restore)
        assertEquals(1, staged.pendingRestore!!.backup.nutrition.meals.size)

        vm.dismissRestore()
        val cleared = awaitState(ref) { it.pendingRestore == null }
        assertSame(RestoreState.Idle, cleared.restore)
    }

    @Test
    fun `confirmRestore applies the staged backup and reports the counts`() = runBlocking<Unit> {
        val sources = sources("restoreok")
        sources.nutritionRepo.logMeal(mealFields("Oats"), "2026-06-20T08:00:00Z", "k1")
        sources.nutritionRepo.logWater(250, "2026-06-20T08:05:00Z", "w1")
        sources.nutritionRepo.logWeight(72_000.0, "2026-06-20T07:00:00Z", "wt1")
        val zip = exportZip(sources)

        // Wipe the live data so the restore is observable.
        sources.nutritionRepo.clearMeals()
        sources.nutritionRepo.clearWater()
        sources.nutritionRepo.clearMeasurements()
        assertTrue(sources.nutritionRepo.meals.value.isEmpty())

        val vm = newVm(sources)
        val ref = watch(vm)
        vm.onBackupPicked(pickedUri(zip), context.contentResolver, testPassphrase)
        awaitState(ref) { it.pendingRestore != null }
        vm.confirmRestore()

        val state = awaitState(ref) { it.restore is RestoreState.Done }
        assertEquals(
            RestoreState.Done(meals = 1, water = 1, weight = 1, photosComplete = true),
            state.restore,
        )
        assertNull(state.pendingRestore)
        assertNull(state.busy)
        assertEquals(listOf("Oats"), sources.nutritionRepo.meals.value.map { it.description })
        assertEquals(1, sources.nutritionRepo.water.value.size)
        assertEquals(1, sources.nutritionRepo.weight.value.size)
    }

    @Test
    fun `confirmRestore without a staged backup is a no-op`() = runBlocking<Unit> {
        val sources = sources("restoreskip")
        val vm = newVm(sources)
        val ref = watch(vm)
        vm.confirmRestore()
        val state = ref.get()
        assertSame(RestoreState.Idle, state.restore)
        assertNull(state.busy)
    }

    @Test
    fun `a failed restore lands in Error and drops the staged backup`() = runBlocking<Unit> {
        val sources = sources("restorefail")
        val zip = exportZip(sources)
        val vm = newVm(sources)
        val ref = watch(vm)
        vm.onBackupPicked(pickedUri(zip), context.contentResolver, testPassphrase)
        awaitState(ref) { it.pendingRestore != null }

        // A closed database makes the single-transaction restore throw.
        closeSources()
        vm.confirmRestore()

        val state = awaitState(ref) { it.restore is RestoreState.Error }
        // A restore failure reports into the restore slot only.
        assertSame(CsvState.Idle, state.csv)
        assertNull(state.pendingRestore)
        assertNull(state.busy)
    }

    @Test
    fun `an unreadable backup pick lands in ParseError and leaves csv alone`() = runBlocking<Unit> {
        val sources = sources("pickmissing")
        val vm = newVm(sources)
        val ref = watch(vm)
        vm.onBackupPicked(
            Uri.fromFile(File(context.cacheDir, "missing-${System.nanoTime()}.zip")),
            context.contentResolver,
            testPassphrase,
        )
        val state = awaitState(ref) { it.restore is RestoreState.ParseError }
        assertSame(CsvState.Idle, state.csv)
        assertNull(state.busy)
    }

    /** Exports to a temp file (production path) and returns the archive bytes. */
    private suspend fun exportZip(sources: FullBackupSources): ByteArray {
        val file = File(context.cacheDir, "export-${System.nanoTime()}.zip")
        writeFullExportZip(sources, file, testPassphrase, Instant.parse("2026-06-21T10:00:00Z"))
        return file.readBytes()
    }

    /** Real file-backed Uri so the ViewModel's ContentResolver read path is exercised. */
    private fun pickedUri(content: ByteArray, suffix: String = "zip"): Uri {
        val file = File(context.cacheDir, "pick-${System.nanoTime()}.$suffix")
        file.writeBytes(content)
        return Uri.fromFile(file)
    }

    private fun pickedUri(content: String, suffix: String): Uri =
        pickedUri(content.toByteArray(), suffix)
}
