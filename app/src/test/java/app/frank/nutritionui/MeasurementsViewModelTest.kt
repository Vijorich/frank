package app.frank.nutritionui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.enabledMetricKinds
import app.frank.nutrition.todayInTz
import app.frank.nutrition.TestRepos
import app.frank.progressphotos.ProgressPhotoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class MeasurementsViewModelTest {

    private val main = UnconfinedTestDispatcher()
    private val vms = mutableListOf<MeasurementsViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun track(vm: MeasurementsViewModel): MeasurementsViewModel =
        vm.also { vms += it }

    /**
     * Cancels the ViewModels before runTest's cleanup: `stateIn` uses
     * `WhileSubscribed(5_000)` over `flowOn(Dispatchers.Default)`, so the stop timeout
     * runs on real time and runTest would otherwise wait the full 5s per test.
     */
    private fun vmRunTest(
        block: suspend kotlinx.coroutines.test.TestScope.() -> Unit,
    ): kotlinx.coroutines.test.TestResult =
        kotlinx.coroutines.test.runTest {
            try {
                block()
            } finally {
                vms.forEach { it.viewModelScope.cancel() }
                vms.clear()
            }
        }

    private fun nutritionRepo(): NutritionRepository =
        TestRepos.nutrition()

    private fun healthRepo(): HealthProfileRepository =
        HealthProfileRepository(TestStores.health(TestDb.inMemory()))

    private fun vm(
        repo: NutritionRepository = nutritionRepo(),
        profileRepo: HealthProfileRepository = healthRepo(),
        selected: String? = null,
        weightAdd: Boolean? = null,
        photoStore: ProgressPhotoStore = ProgressPhotoStore(
            Files.createTempDirectory("measurements-photos").toFile(),
        ),
        handle: SavedStateHandle? = null,
    ): MeasurementsViewModel = track(
        MeasurementsViewModel(
            MeasurementsScreenDeps(repo, profileRepo, photoStore),
            handle ?: SavedStateHandle(
                mapOf(
                    MeasurementsViewModel.KEY_SELECTED to selected,
                    MeasurementsViewModel.KEY_WEIGHT_DIALOG to
                        if (weightAdd == true) MeasurementsViewModel.WEIGHT_ADD else null,
                ).filterValues { it != null },
            ),
        ),
    )

    /** Local-noon ISO for the day [daysAgo] before today in the repo zone. */
    private fun isoDaysAgo(repo: NutritionRepository, daysAgo: Long): String =
        LocalDate.now(repo.zone()).minusDays(daysAgo)
            .atTime(12, 0).atZone(repo.zone()).toInstant().toString()

    /** Drains conflation-prone intermediates until the state matches. */
    private suspend fun ReceiveTurbine<MeasurementsUiState>.awaitMatch(
        predicate: (MeasurementsUiState) -> Boolean,
    ): MeasurementsUiState {
        var state = awaitItem()
        while (!predicate(state)) state = awaitItem()
        return state
    }

    @Test
    fun `initial state selects weight with today in the repo zone`() = vmRunTest {
        val repo = nutritionRepo()
        val vm = vm(repo)
        vm.state.test {
            val state = awaitMatch { it.selected == MetricKind.WEIGHT }
            assertEquals(listOf(MetricKind.WEIGHT), state.enabledKinds)
            assertEquals(todayInTz(repo.zone()), state.today)
            assertEquals(LocalDate.parse(state.today).toEpochDay(), state.todayEpochDay)
            assertTrue(state.weight.isEmpty())
            assertNull(state.wLatest)
            assertNull(state.wChange)
            assertNull(state.wAvg7)
            assertEquals(MeasurementsDialogs(), state.dialogs)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a saved selection restores only when the metric is enabled`() = vmRunTest {
        val repo = nutritionRepo()
        repo.setMetricEnabled(MetricKind.WAIST, true)
        vm(repo, selected = "WAIST").state.test {
            val state = awaitMatch { it.selected == MetricKind.WAIST }
            assertEquals(setOf(MetricKind.WEIGHT, MetricKind.WAIST), state.enabledSet)
            assertEquals(MetricKind.WAIST, state.panes.getValue(MetricKind.WAIST).spec.kind)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a saved selection for a disabled metric enables it and selects it`() = vmRunTest {
        val repo = nutritionRepo()
        vm(repo, selected = "WAIST").state.test {
            // Arriving with the intent to view a metric (deep link from the
            // profile, or a process-death restore of that navigation) enables
            // the metric instead of silently falling back to Weight.
            val state = awaitMatch { it.selected == MetricKind.WAIST }
            assertTrue(MetricKind.WAIST in state.enabledSet)
            assertTrue(MetricKind.WAIST in repo.settings.value.enabledMetricKinds())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a garbage saved selection falls back to weight`() = vmRunTest {
        vm(selected = "NOT_A_METRIC").state.test {
            assertEquals(
                MetricKind.WEIGHT,
                awaitMatch { it.selected == MetricKind.WEIGHT }.selected
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the weight-add deep link flag opens the dialog`() = vmRunTest {
        vm(weightAdd = true).state.test {
            val editor = awaitMatch { it.dialogs.weightEditor != null }.dialogs.weightEditor
            assertNotNull(editor)
            assertNull(editor!!.entry)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `closing the deep-linked weight dialog consumes the saved flag`() = vmRunTest {
        val handle = SavedStateHandle(
            mapOf(
                MeasurementsViewModel.KEY_WEIGHT_DIALOG to MeasurementsViewModel.WEIGHT_ADD,
            ),
        )
        val vm = track(
            MeasurementsViewModel(MeasurementsScreenDeps(nutritionRepo(), healthRepo()), handle)
        )
        vm.state.test {
            assertNotNull(awaitMatch { it.dialogs.weightEditor != null }.dialogs.weightEditor)
            vm.dismissWeightDialog()
            assertNull(awaitMatch { it.dialogs.weightEditor == null }.dialogs.weightEditor)
            cancelAndIgnoreRemainingEvents()
        }
        assertNull(handle.get<String>(MeasurementsViewModel.KEY_WEIGHT_DIALOG))
    }

    @Test
    fun `the selected metric survives process death through the saved state`() = vmRunTest {
        val repo = nutritionRepo()
        repo.setMetricEnabled(MetricKind.WAIST, true)
        val handle = SavedStateHandle()

        track(
            MeasurementsViewModel(
                MeasurementsScreenDeps(repo, healthRepo()),
                handle
            )
        ).select(MetricKind.WAIST)

        track(MeasurementsViewModel(MeasurementsScreenDeps(repo, healthRepo()), handle)).state.test {
            assertEquals(MetricKind.WAIST, awaitMatch { it.selected == MetricKind.WAIST }.selected)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `ordinary add dialogs survive recreation through saved state`() = vmRunTest {
        val repo = nutritionRepo()
        val weightHandle = SavedStateHandle()
        vm(repo, handle = weightHandle).setWeightAddOpen(true)
        vm(repo, handle = weightHandle).state.test {
            val editor = awaitMatch { it.dialogs.weightEditor != null }.dialogs.weightEditor
            assertNotNull(editor)
            assertNull(editor!!.entry)
            cancelAndIgnoreRemainingEvents()
        }

        val bodyHandle = SavedStateHandle()
        vm(repo, handle = bodyHandle).setBodyAddKind(MetricKind.WAIST)
        vm(repo, handle = bodyHandle).state.test {
            assertEquals(
                MetricKind.WAIST,
                awaitMatch { it.dialogs.bodyEditor?.kind == MetricKind.WAIST }
                    .dialogs.bodyEditor?.kind,
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `edit dialogs restore their entries from repository state`() = vmRunTest {
        val repo = nutritionRepo()
        val weight = repo.logWeight(72_000.0, "2026-07-01T08:00:00Z").entry
        val weightHandle = SavedStateHandle()
        vm(repo, handle = weightHandle).editWeight(weight)
        vm(repo, handle = weightHandle).state.test {
            val dialogs = awaitMatch { it.dialogs.weightEditor?.entry == weight }.dialogs
            assertEquals(weight, dialogs.weightEditor?.entry)
            cancelAndIgnoreRemainingEvents()
        }

        val body = repo.logMeasurement(MetricKind.WAIST, 830.0, "2026-07-01T08:00:00Z").entry
        val bodyHandle = SavedStateHandle()
        vm(repo, handle = bodyHandle).editBody(body)
        vm(repo, handle = bodyHandle).state.test {
            val dialogs = awaitMatch { it.dialogs.bodyEditor?.entry == body }.dialogs
            assertEquals(body, dialogs.bodyEditor?.entry)
            assertEquals(MetricKind.WAIST, dialogs.bodyEditor?.kind)
            cancelAndIgnoreRemainingEvents()
        }

        vm(repo, handle = bodyHandle).dismissBodyDialog()
        vm(repo, handle = bodyHandle).state.test {
            assertNull(awaitItem().dialogs.bodyEditor)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `select switches the metric shown`() = vmRunTest {
        val repo = nutritionRepo()
        repo.setMetricEnabled(MetricKind.WAIST, true)
        val vm = vm(repo)
        vm.state.test {
            awaitMatch { it.selected == MetricKind.WEIGHT }
            vm.select(MetricKind.WAIST)
            assertEquals(MetricKind.WAIST, awaitMatch { it.selected == MetricKind.WAIST }.selected)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `dialog flags round-trip through the state`() = vmRunTest {
        val repo = nutritionRepo()
        val vm = vm(repo)
        vm.state.test {
            awaitItem()
            vm.setWeightAddOpen(true)
            assertNotNull(awaitMatch { it.dialogs.weightEditor != null }.dialogs.weightEditor)
            vm.dismissWeightDialog()
            assertNull(awaitMatch { it.dialogs.weightEditor == null }.dialogs.weightEditor)

            val entry = repo.logMeasurement(MetricKind.WAIST, 830.0, "2026-07-01T08:00:00Z").entry
            vm.editBody(entry)
            val editing = awaitMatch { it.dialogs.bodyEditor?.entry == entry }.dialogs
            assertEquals(entry, editing.bodyEditor?.entry)
            assertEquals(MetricKind.WAIST, editing.bodyEditor?.kind)
            vm.dismissBodyDialog()
            assertNull(awaitMatch { it.dialogs.bodyEditor == null }.dialogs.bodyEditor)

            vm.setMetricsPickerOpen(true)
            assertTrue(awaitMatch { it.dialogs.metricsPickerOpen }.dialogs.metricsPickerOpen)
            vm.setMetricsPickerOpen(false)
            assertFalse(awaitMatch { !it.dialogs.metricsPickerOpen }.dialogs.metricsPickerOpen)

            vm.setInfoOpen(true)
            assertTrue(awaitMatch { it.dialogs.infoOpen }.dialogs.infoOpen)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `editing a weight entry preloads the dialog and closing it clears the entry`() = vmRunTest {
        val repo = nutritionRepo()
        val entry = repo.logWeight(72_000.0, "2026-07-01T08:00:00Z").entry
        val vm = vm(repo)
        vm.state.test {
            awaitItem()
            vm.editWeight(entry)
            val editing = awaitMatch { it.dialogs.weightEditor?.entry == entry }.dialogs
            assertEquals(entry, editing.weightEditor?.entry)
            vm.setWeightAddOpen(false)
            assertNull(awaitMatch { it.dialogs.weightEditor == null }.dialogs.weightEditor)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saveWeight logs a new entry and closes the dialog`() = vmRunTest {
        val repo = nutritionRepo()
        val vm = vm(repo)
        vm.setWeightAddOpen(true)
        val iso = isoDaysAgo(repo, 0)
        vm.saveWeight(72_500.0, iso)

        val saved = repo.weight.value.single()
        assertEquals(72_500.0, saved.weightG, 0.0)
        assertEquals(iso, saved.loggedAtIso)
        vm.state.test {
            val state = awaitMatch { it.wLatest != null }
            assertNull(state.dialogs.weightEditor)
            assertEquals(saved, state.wLatest)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saveWeight crossing day seven of a streak emits a milestone`() = vmRunTest {
        val repo = nutritionRepo()
        for (daysAgo in 6L downTo 1L) {
            repo.logWeight(70_000.0 + daysAgo, isoDaysAgo(repo, daysAgo))
        }
        val vm = vm(repo)
        vm.saveWeight(70_000.0, isoDaysAgo(repo, 0))

        vm.effects.test {
            val effect = awaitItem() as MeasurementsEffect.Milestone
            assertEquals(7, effect.days)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(7, repo.weight.value.size)
    }

    @Test
    fun `a second weigh-in on the same day does not repeat the milestone`() = vmRunTest {
        val repo = nutritionRepo()
        for (daysAgo in 6L downTo 1L) {
            repo.logWeight(70_000.0 + daysAgo, isoDaysAgo(repo, daysAgo))
        }
        val vm = vm(repo)
        vm.saveWeight(70_000.0, isoDaysAgo(repo, 0))
        vm.effects.test {
            assertEquals(7, (awaitItem() as MeasurementsEffect.Milestone).days)
            // The streak stays at 7, so nothing new is announced.
            vm.saveWeight(70_500.0, isoDaysAgo(repo, 0))
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saveWeight in edit mode updates the entry instead of logging`() = vmRunTest {
        val repo = nutritionRepo()
        val logged = repo.logWeight(72_000.0, isoDaysAgo(repo, 1)).entry
        val vm = vm(repo)
        vm.editWeight(logged)
        vm.saveWeight(71_000.0, isoDaysAgo(repo, 1))

        assertEquals(1, repo.weight.value.size)
        assertEquals(71_000.0, repo.weight.value.single().weightG, 0.0)
        assertEquals(logged.id, repo.weight.value.single().id)
        vm.state.test {
            assertNull(awaitMatch { it.dialogs.weightEditor == null }.dialogs.weightEditor)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saveMeasurement adds then edits a body metric`() = vmRunTest {
        val repo = nutritionRepo()
        val vm = vm(repo)
        val iso = "2026-07-01T08:00:00Z"
        vm.setBodyAddKind(MetricKind.WAIST)
        vm.saveMeasurement(MetricKind.WAIST, 830.0, iso)

        val saved = repo.measurementsOf(MetricKind.WAIST).single()
        assertEquals(830.0, saved.value, 0.0)

        vm.editBody(saved)
        vm.saveMeasurement(MetricKind.WAIST, 825.0, iso)
        assertEquals(1, repo.measurementsOf(MetricKind.WAIST).size)
        assertEquals(825.0, repo.measurementsOf(MetricKind.WAIST).single().value, 0.0)
        vm.state.test {
            val dialogs = awaitMatch { it.dialogs.bodyEditor == null }.dialogs
            assertNull(dialogs.bodyEditor)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `disabling the selected metric falls back to weight`() = vmRunTest {
        val repo = nutritionRepo()
        repo.setMetricEnabled(MetricKind.WAIST, true)
        val vm = vm(repo)
        vm.select(MetricKind.WAIST)
        vm.state.test {
            awaitMatch { it.selected == MetricKind.WAIST }
            vm.toggleMetric(MetricKind.WAIST, false)
            val state =
                awaitMatch { it.selected == MetricKind.WEIGHT && MetricKind.WAIST !in it.enabledSet }
            assertFalse(MetricKind.WAIST in repo.settings.value.enabledMetricKinds())
            assertFalse(MetricKind.WAIST in state.enabledSet)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `deleteWeight emits an undo effect and undo restores the entry`() = vmRunTest {
        val repo = nutritionRepo()
        val entry = repo.logWeight(72_000.0, "2026-07-01T08:00:00Z").entry
        val vm = vm(repo)
        vm.deleteWeight(entry)

        assertTrue(repo.weight.value.isEmpty())
        vm.effects.test {
            assertEquals(entry, (awaitItem() as MeasurementsEffect.WeightDeleted).entry)
            cancelAndIgnoreRemainingEvents()
        }
        vm.undoDeleteWeight(entry)
        assertEquals(listOf(entry), repo.weight.value)
    }

    @Test
    fun `deleteBody emits an undo effect and undo restores the entry`() = vmRunTest {
        val repo = nutritionRepo()
        val entry = repo.logMeasurement(MetricKind.WAIST, 830.0, "2026-07-01T08:00:00Z").entry
        val vm = vm(repo)
        vm.deleteBody(entry)

        assertTrue(repo.measurements.value.isEmpty())
        vm.effects.test {
            assertEquals(entry, (awaitItem() as MeasurementsEffect.BodyDeleted).entry)
            cancelAndIgnoreRemainingEvents()
        }
        vm.undoDeleteBody(entry)
        assertEquals(listOf(entry), repo.measurements.value)
    }

    @Test
    fun `saving a new weight attaches the staged photos`() = vmRunTest {
        val repo = nutritionRepo()
        val store = ProgressPhotoStore(Files.createTempDirectory("weight-photo-save").toFile())
        val vm = vm(repo, photoStore = store)
        vm.setWeightAddOpen(true)
        vm.addWeightPhotos(listOf({ byteArrayOf(1) }, { byteArrayOf(2) }))

        vm.state.test {
            val state = awaitMatch { it.weightEditorPhotoIds.size == 2 && it.photos.size == 2 }
            assertEquals(2, state.photos.size)
            cancelAndIgnoreRemainingEvents()
        }
        vm.saveWeight(72_500.0, isoDaysAgo(repo, 0))

        val saved = repo.weight.value.single()
        assertEquals(store.list().map { it.id }.toSet(), saved.photoIds.toSet())
        assertTrue(store.list().all { it.file.exists() })
    }

    @Test
    fun `cancelling the weight editor deletes newly added photos and keeps existing ones`() = vmRunTest {
        val repo = nutritionRepo()
        val store = ProgressPhotoStore(Files.createTempDirectory("weight-photo-cancel").toFile())
        val existing = store.add(byteArrayOf(9))!!
        val logged = repo.logWeight(
            72_000.0,
            isoDaysAgo(repo, 1),
            photoIds = listOf(existing.id),
        ).entry
        val vm = vm(repo, photoStore = store)
        vm.editWeight(logged)
        vm.addWeightPhotos(listOf({ byteArrayOf(1) }))

        vm.state.test {
            val staged = awaitMatch { it.weightEditorPhotoIds.size == 2 && it.photos.size == 2 }
            val addedId = staged.weightEditorPhotoIds.single { id -> id != existing.id }
            vm.removeWeightPhoto(existing.id)
            vm.dismissWeightDialog()
            val after = awaitMatch { it.photosLoaded && it.photos.size == 1 }
            assertTrue(existing.file.exists())
            assertEquals(listOf(existing), after.photos)
            assertFalse(store.list().any { photo -> photo.id == addedId })
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(listOf(existing.id), repo.weight.value.single().photoIds)
    }

    @Test
    fun `removing an attached photo and saving deletes its file and clears the link`() = vmRunTest {
        val repo = nutritionRepo()
        val store = ProgressPhotoStore(Files.createTempDirectory("weight-photo-remove").toFile())
        val photo = store.add(byteArrayOf(5))!!
        val logged = repo.logWeight(
            72_000.0,
            isoDaysAgo(repo, 1),
            photoIds = listOf(photo.id),
        ).entry
        val vm = vm(repo, photoStore = store)
        vm.editWeight(logged)

        vm.state.test {
            awaitMatch { it.weightEditorPhotoIds == listOf(photo.id) }
            vm.removeWeightPhoto(photo.id)
            awaitMatch { it.weightEditorPhotoIds.isEmpty() }
            vm.saveWeight(71_000.0, isoDaysAgo(repo, 1))
            awaitMatch { it.photosLoaded && it.photos.isEmpty() }
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(71_000.0, repo.weight.value.single().weightG, 0.0)
        assertEquals(emptyList<String>(), repo.weight.value.single().photoIds)
        assertFalse(photo.file.exists())
    }

    @Test
    fun `failed photo ingest emits a failure effect`() = vmRunTest {
        val vm = vm()
        vm.setWeightAddOpen(true)
        vm.effects.test {
            vm.addWeightPhotos(listOf({ null }))
            assertEquals(MeasurementsEffect.PhotoAddFailed, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `failed photo deletion emits failure and keeps the entry unchanged`() = vmRunTest {
        val repo = nutritionRepo()
        val store = ProgressPhotoStore(Files.createTempDirectory("photo-delete-fail").toFile())
        val photo = store.add(byteArrayOf(1))!!
        val logged = repo.logWeight(
            72_000.0,
            isoDaysAgo(repo, 1),
            photoIds = listOf(photo.id),
        ).entry
        val vm = vm(repo, photoStore = store)
        vm.editWeight(logged)
        assertTrue(photo.file.delete())

        vm.effects.test {
            vm.removeWeightPhoto(photo.id)
            vm.saveWeight(72_000.0, isoDaysAgo(repo, 1))
            assertEquals(MeasurementsEffect.PhotoDeleteFailed, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(emptyList<String>(), repo.weight.value.single().photoIds)
    }

    @Test
    fun `a restored weight dialog keeps added photos marked for cleanup`() = vmRunTest {
        val repo = nutritionRepo()
        val store = ProgressPhotoStore(Files.createTempDirectory("weight-photo-restore").toFile())
        val existing = store.add(byteArrayOf(9))!!
        val added = store.add(byteArrayOf(1))!!
        val logged = repo.logWeight(
            72_000.0,
            isoDaysAgo(repo, 1),
            photoIds = listOf(existing.id),
        ).entry
        val handle = SavedStateHandle(
            mapOf(
                MeasurementsViewModel.KEY_WEIGHT_DIALOG to logged.id,
                MeasurementsViewModel.KEY_WEIGHT_PHOTOS to arrayListOf(existing.id, added.id),
                MeasurementsViewModel.KEY_WEIGHT_ADDED_PHOTOS to arrayListOf(added.id),
            ),
        )
        val vm = vm(repo, photoStore = store, handle = handle)
        vm.state.test {
            awaitMatch {
                it.weightEditorPhotoIds == listOf(existing.id, added.id) && it.photos.size == 2
            }
            vm.dismissWeightDialog()
            awaitMatch { it.photosLoaded && it.photos.size == 1 }
            cancelAndIgnoreRemainingEvents()
        }
        assertTrue(existing.file.exists())
        assertFalse(added.file.exists())
        assertEquals(listOf(existing.id), repo.weight.value.single().photoIds)
    }

    @Test
    fun `the computed weight summary reflects the journal`() = vmRunTest {
        val repo = nutritionRepo()
        repo.logWeight(70_000.0, isoDaysAgo(repo, 2))
        repo.logWeight(72_000.0, isoDaysAgo(repo, 0))
        val vm = vm(repo)
        vm.state.test {
            val state = awaitMatch { it.weight.size == 2 }
            assertEquals(LocalDate.now(repo.zone()).minusDays(2).toString(), state.startDate)
            assertEquals(72_000.0, state.wLatest!!.weightG, 0.0)
            assertEquals(2_000.0, state.wChange!!, 1e-9)
            assertEquals(71_000.0, state.wAvg7!!, 1e-9)
            assertEquals(2, state.wTrendPoints.size)
            assertNull(state.wRamp)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
