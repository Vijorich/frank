package app.frank.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.frank.awaitUntil
import app.frank.context.ContextBlock
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.chatvm.ChatVmDepsHarness
import app.frank.chatvm.chatVmOkEngine
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.settings.KeepScreenOnMode
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import app.frank.settings.UiPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.time.Instant

/**
 * Turbine coverage for the settings ViewModels that previously had only
 * screen-level tests. Every test subscribes to [state] first:
 * `stateIn(WhileSubscribed)` otherwise never starts the upstream combine.
 * Settings writes are fire-and-forget persist + mirror, so assertions wait
 * with [awaitUntil] instead of a single awaitItem.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelsTest {

    private val main = UnconfinedTestDispatcher()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }


    @Test
    fun `appearance setters round trip through uiPrefs`() = runTest {
        // Language rides the AppCompatDelegate seam, not UiPrefs — record the apply.
        val applied = mutableListOf<String>()
        val vm = AppearanceViewModel(
            AppearanceScreenDeps(
                UiPrefs(ctx),
                applyLanguage = { applied += it })
        )
        vm.state.test {
            awaitUntil { it.theme == ThemeMode.SYSTEM }
            vm.setTheme(ThemeMode.DARK)
            vm.setLanguage("ru")
            vm.setKeepScreenOn(KeepScreenOnMode.ALWAYS)
            val s = awaitUntil {
                it.theme == ThemeMode.DARK &&
                    it.keepScreenOn == KeepScreenOnMode.ALWAYS
            }
            assertFalse(s.useSystemFont)
            assertEquals(listOf("ru"), applied)
        }
    }

    @Test
    fun `appearance palette setter round trips through uiPrefs`() = runTest {
        val prefs = UiPrefs(ctx).apply { setPalette(ThemePalette.FOREST) }
        val vm = AppearanceViewModel(AppearanceScreenDeps(prefs))
        vm.state.test {
            awaitUntil { it.palette == ThemePalette.FOREST }
            vm.setPalette(ThemePalette.BERRY)
            awaitUntil { it.palette == ThemePalette.BERRY }
            assertEquals(ThemePalette.BERRY, prefs.palette.value)
        }
    }

    @Test
    fun `appearance amoled setter round trips through uiPrefs`() = runTest {
        val prefs = UiPrefs(ctx).apply { setAmoledDark(false) }
        val vm = AppearanceViewModel(AppearanceScreenDeps(prefs))
        vm.state.test {
            awaitUntil { !it.amoledDark }
            vm.setAmoledDark(true)
            awaitUntil { it.amoledDark }
            assertTrue(prefs.amoledDark.value)
            vm.setAmoledDark(false)
            awaitUntil { !it.amoledDark }
        }
    }

    @Test
    fun `coach toggles prompt and block flags and editor opens then closes`() = runTest {
        val vm = CoachViewModel(coachScreenDeps(ctx), SavedStateHandle())
        vm.state.test {
            awaitUntil { it.systemPromptOn }
            vm.setSystemPrompt(false)
            awaitUntil { !it.systemPromptOn }
            vm.setBlockEnabled(ContextBlock.MEMORY, false)
            awaitUntil { !it.memoryContext }
            vm.openEditor(ContextBlock.PROFILE)
            val opened = awaitUntil { it.editorBlock == ContextBlock.PROFILE }
            assertNotNull(opened.editorVars)
            vm.dismissEditor()
            awaitUntil { it.editorBlock == null }
        }
    }

    @Test
    fun `coach editor reopens the same block after a VM recreation`() = runTest {
        val handle = SavedStateHandle()
        val first = CoachViewModel(coachScreenDeps(ctx), handle)
        first.openEditor(ContextBlock.PROFILE)

        val second = CoachViewModel(coachScreenDeps(ctx), handle)
        second.state.test {
            val restored = awaitUntil { it.editorBlock == ContextBlock.PROFILE }
            assertNotNull(restored.editorVars)
            cancelAndIgnoreRemainingEvents()
        }

        second.dismissEditor()
        val third = CoachViewModel(coachScreenDeps(ctx), handle)
        third.state.test {
            awaitUntil { it.editorBlock == null }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `coach memory add edit delete clear close their dialogs`() = runTest {
        val repo = TestRepos.nutrition()
        val vm = CoachMemoryViewModel(
            CoachMemoryScreenDeps(repo)
        )
        vm.state.test {
            awaitUntil { it.memory.isEmpty() }
            vm.setAdding(true)
            vm.add("Любит гречку")
            // add() emits the store change before closing the dialog — wait for both.
            val added = awaitUntil { it.memory.isNotEmpty() && !it.adding }
            val entry = added.memory.single()
            vm.edit(entry)
            vm.updateText(entry, "Не любит гречку")
            val updated =
                awaitUntil { it.memory.single().text == "Не любит гречку" && it.editing == null }
            // Undo-first: delete executes immediately (no confirm dialog state).
            vm.delete(updated.memory.single())
            awaitUntil { it.memory.isEmpty() }
            vm.setAdding(true)
            vm.add("Второе")
            awaitUntil { it.memory.isNotEmpty() && !it.adding }
            vm.setClearingAll(true)
            vm.clearAll()
            val cleared = awaitUntil { it.memory.isEmpty() && !it.clearingAll }
            assertFalse(cleared.clearingAll)
        }
    }

    @Test
    fun `clearing chats releases run sessions with the rows`() = runTest {
        val chatStore =
            TestStores.chat(TestDb.inMemory(), Files.createTempDirectory("diary-runmgr").toFile())
        val mgr = ChatVmDepsHarness(chatVmOkEngine()).manager(chatStore, backgroundScope)
        val vm = DiaryDataViewModel(
            testDiaryDataDeps(chatStore = chatStore, runManager = mgr)
        )
        val live = mgr.session("c1")
        vm.requestClearChats(true)
        vm.clearChats()
        // Same contract as ChatListViewModel.deleteChat: the run session goes
        // BEFORE (or with) the rows, never after a wipe it still streams into.
        awaitUntil("run sessions dropped") { mgr.session("c1") !== live }
        awaitUntil("store rows cleared") { chatStore.sessions.value.isEmpty() }
    }

    @Test
    fun `diary data wipe clears nutrition stores and closes dialogs`() = runTest {
        val repo = TestRepos.nutrition()
        val chatStore =
            TestStores.chat(TestDb.inMemory(), Files.createTempDirectory("diary-photos").toFile())
        var secretsCleared = false
        val vm = DiaryDataViewModel(
            testDiaryDataDeps(
                chatStore = chatStore,
                nutritionRepo = repo,
                clearBackupSecrets = { secretsCleared = true },
            )
        )
        val now = Instant.now().toString()
        repo.logMeal(diaryMeal("Каша", 300.0), now, "k1")
        repo.logWater(250, now, "w1")
        repo.logWeight(82_500.0, now, "wt1")
        vm.state.test {
            awaitUntil { it.sessions.isEmpty() }
            vm.requestWipe(true)
            vm.wipeNutrition()
            val wiped = awaitUntil { !it.confirmWipe }
            assertFalse(wiped.confirmWipe)
            assertTrue(repo.meals.value.isEmpty())
            assertTrue(repo.water.value.isEmpty())
            // Body records are a separate data kind: the nutrition wipe leaves
            // them for their own action.
            assertTrue(repo.weight.value.isNotEmpty())
            vm.requestWipeMeasurements(true)
            vm.wipeMeasurements()
            awaitUntil { !it.confirmWipeMeasurements }
            assertTrue(repo.weight.value.isEmpty())
            // The wipe also drops the stored auto-backup password with the data
            // it protected.
            assertTrue(secretsCleared)
            vm.requestClearChats(true)
            vm.clearChats()
            awaitUntil { !it.confirmClearChats }
        }
    }

    private fun diaryMeal(description: String, kcal: Double?) = NutritionRepository.MealFields(
        description = description,
        mealType = "breakfast",
        calories = kcal,
        proteinG = null,
        carbsG = null,
        fatG = null,
        fiberG = null,
        sugarG = null,
        caffeineMg = null,
        notes = null,
    )
}
