package app.frank.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chat.ChatStore
import app.frank.chatvm.ChatRouter
import app.frank.chatvm.ChatSettings
import app.frank.chatvm.ChatSettingsSnapshot
import app.frank.context.ContextSettings
import app.frank.context.ContextSettingsSnapshot
import app.frank.db.AppDatabase
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfile
import app.frank.health.HealthProfileStore
import app.frank.health.Sex
import app.frank.healthconnect.HealthConnectPrefs
import app.frank.household.HouseholdStore
import app.frank.models.ModelRef
import app.frank.models.ModelSelection
import app.frank.notify.ReminderSettings
import app.frank.notify.ReminderSettingsStore
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionStore
import app.frank.personas.Persona
import app.frank.personas.PersonaRepository
import app.frank.personas.PersonaStore
import app.frank.progressphotos.ProgressPhotoStore
import app.frank.settings.KeepScreenOnMode
import app.frank.settings.NavLabelMode
import app.frank.settings.StartDestination
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import app.frank.settings.UiPrefs
import app.frank.settings.UiPrefsSnapshot
import app.frank.ui.AppLanguage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PersonalizationResetterTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private class Fixture(
        val context: Context,
        val db: AppDatabase = TestDb.inMemory(),
        faultInjector: (() -> Unit)? = null,
        var onboardingDone: Boolean = true,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val dir = File(context.cacheDir, "resetter-${System.nanoTime()}").apply { mkdirs() }
        val nutritionStore: NutritionStore = TestStores.nutrition(
            db,
            scope = scope,
            debounceMs = 60_000L,
            faultInjector = faultInjector,
        )
        val householdStore: HouseholdStore = TestStores.household(db, scope = scope)
        val healthProfileStore: HealthProfileStore = TestStores.health(db, scope = scope)
        val personaStore: PersonaStore = TestStores.personas(db, scope = scope)
        val chatStore: ChatStore = TestStores.chat(
            db,
            File(dir, "chats"),
            scope = scope,
        )
        val nutritionRepo = NutritionRepository(nutritionStore)
        val personaRepo = PersonaRepository(personaStore)
        val progressPhotoStore = ProgressPhotoStore(File(dir, ProgressPhotoStore.DIRECTORY_NAME))
        val reminderStore = ReminderSettingsStore(context)
        val uiPrefs = UiPrefs(context)
        val contextSettings = ContextSettings(context)
        val chatSettings = ChatSettings(context)
        val modelSelection = ModelSelection(context)
        val healthConnectPrefs = HealthConnectPrefs(context)

        val sources = FullBackupSources(
            nutritionRepo = nutritionRepo,
            nutritionStore = nutritionStore,
            householdStore = householdStore,
            healthProfileStore = healthProfileStore,
            personaStore = personaStore,
            personaRepo = personaRepo,
            chatStore = chatStore,
            progressPhotoStore = progressPhotoStore,
            reminderStore = reminderStore,
            uiPrefs = uiPrefs,
            contextSettings = contextSettings,
            chatSettings = chatSettings,
            modelSelection = modelSelection,
            healthConnectPrefs = healthConnectPrefs,
            onboardingDone = { onboardingDone },
            setOnboardingDone = { onboardingDone = true },
            resetOnboardingDone = { onboardingDone = false },
            database = db,
            closable = true,
            ownedScope = scope,
        )

        fun close() = sources.close()
    }

    private fun seedPreserved(f: Fixture) {
        f.nutritionRepo.logMeal(
            NutritionRepository.MealFields(
                description = "Oats",
                mealType = "breakfast",
                calories = 300.0,
                proteinG = 10.0,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            "2026-06-20T08:00:00Z",
            "k1",
        )
        f.nutritionRepo.logWater(250, "2026-06-20T08:05:00Z", "w1")
        f.nutritionRepo.logWeight(80_000.0, "2026-06-20T08:10:00Z", "wt1")
        f.nutritionRepo.logMeasurement(MetricKind.STEPS, 5_000.0, "2026-06-20T08:15:00Z", "st1")
        f.nutritionRepo.setGoals { it.copy(dailyCalories = 2200.0) }
        f.healthProfileStore.update { HealthProfile(name = "Ada", sex = Sex.FEMALE) }
        f.reminderStore.restore(ReminderSettings(mealEnabled = true))
        f.modelSelection.set(ModelRef.Cloud(connId = "conn1", modelId = "m"))
        f.healthConnectPrefs.autoSync = false
        f.healthConnectPrefs.exportEnabled = true
    }

    private fun seedPersonalization(f: Fixture): Persona {
        val custom = Persona(
            id = "p1",
            name = "Coach",
            emoji = "🎯",
            systemPrompt = "Custom prompt",
            isDefault = false,
        )
        f.personaStore.upsert(custom)
        f.personaRepo.select(custom.id)
        f.personaStore.upsert(
            Persona(id = "p2", name = "Other", emoji = "🥗", systemPrompt = "Other prompt")
        )
        f.nutritionRepo.addMemory("Prefers oats", createdByUser = true)
        f.contextSettings.setProfileContextEnabled(false)
        f.contextSettings.setMemoryTemplate("Custom {{MEMORY}}")
        f.chatSettings.setSystemPromptEnabled(false)
        f.chatSettings.setHouseholdTools(false)
        f.chatSettings.setImportExportTools(false)
        f.chatSettings.setHealthReads(false)
        f.chatSettings.setCustomSuggestions(listOf("Oats?", "Eggs?"))
        f.chatSettings.setTemperature(0.7f)
        f.chatSettings.setMaxTokens(2048)
        f.chatSettings.setMaxTurnTokens(12_000L)
        f.uiPrefs.setWidgetsEnabled(false)
        f.uiPrefs.setUseDynamicColor(true)
        f.uiPrefs.setTheme(ThemeMode.DARK)
        f.uiPrefs.setPalette(ThemePalette.BERRY)
        f.uiPrefs.setAmoledDark(true)
        f.uiPrefs.setUseSystemFont(true)
        f.uiPrefs.setKeepScreenOn(KeepScreenOnMode.ALWAYS)
        f.uiPrefs.setStartDestination(StartDestination.CHATS)
        f.uiPrefs.setNavLabels(NavLabelMode.NONE)
        f.uiPrefs.setAvatarJpegBase64("avatar-bytes")
        return custom
    }

    @Test
    fun `reset resets personalization domains and preserves health diary and app data`() {
        val f = Fixture(context)
        try {
            seedPreserved(f)
            val custom = seedPersonalization(f)
            val defaultIdBefore = f.personaStore.getDefault().id
            val chat = f.chatStore.create(personaId = custom.id)
            val defaultChat = f.chatStore.create(personaId = defaultIdBefore)
            val languageBefore = AppLanguage.current()
            val measurementsBefore = f.nutritionRepo.measurements.value
            val settingsBefore = f.nutritionRepo.settings.value

            runBlocking { PersonalizationResetter(f.sources).reset() }

            // Reset domains.
            assertTrue(f.nutritionRepo.memory.value.isEmpty())
            assertTrue(
                "memory clear must be flushed to the database",
                runBlocking { f.db.nutritionDao().allMemory() }.isEmpty(),
            )
            val personas = f.personaStore.personas.value
            assertEquals(1, personas.size)
            assertTrue(personas.single().isDefault)
            assertEquals(defaultIdBefore, personas.single().id)
            assertEquals(PersonaStore.defaultSeed().name, personas.single().name)
            assertEquals(personas.single().id, f.personaRepo.selected.value)
            assertEquals(ContextSettingsSnapshot(), f.contextSettings.snapshot())
            assertEquals(ChatSettingsSnapshot(), f.chatSettings.snapshot())
            assertEquals(UiPrefsSnapshot(), f.uiPrefs.snapshot())

            // Preserved domains.
            assertEquals("Ada", f.healthProfileStore.profile.value.name)
            assertEquals(Sex.FEMALE, f.healthProfileStore.profile.value.sex)
            assertEquals(1, f.nutritionRepo.meals.value.size)
            assertEquals(1, f.nutritionRepo.water.value.size)
            assertEquals(1, f.nutritionRepo.weight.value.size)
            assertEquals(measurementsBefore, f.nutritionRepo.measurements.value)
            assertEquals(2200.0, f.nutritionRepo.goals.value.dailyCalories!!, 0.0)
            assertEquals(settingsBefore, f.nutritionRepo.settings.value)
            assertTrue(f.reminderStore.settings.value.mealEnabled)
            assertEquals(ModelRef.Cloud("conn1", "m"), f.modelSelection.current.value)
            assertFalse(f.healthConnectPrefs.autoSync)
            assertTrue(f.healthConnectPrefs.exportEnabled)
            assertEquals(languageBefore, AppLanguage.current())
            assertTrue(f.onboardingDone)

            // Chats survive with their stored persona id and resolve to the new default.
            val preserved = f.chatStore.get(chat.id)!!
            assertEquals(custom.id, preserved.session.personaId)
            assertEquals(
                PersonaStore.defaultSeed().systemPrompt,
                ChatRouter.resolveSystemPrompt(preserved.session, f.personaRepo),
            )
            assertTrue(f.chatStore.sessions.value.any { it.id == chat.id })

            // A chat bound to the seeded default keeps a live binding to the same id.
            val preservedDefault = f.chatStore.get(defaultChat.id)!!
            assertEquals(defaultIdBefore, preservedDefault.session.personaId)
            assertEquals(
                PersonaStore.defaultSeed().systemPrompt,
                ChatRouter.resolveSystemPrompt(preservedDefault.session, f.personaRepo),
            )
        } finally {
            f.close()
        }
    }

    @Test
    fun `reset waits for an in-flight full backup operation`() = runBlocking {
        val f = Fixture(context)
        try {
            f.nutritionRepo.addMemory("Prefers oats", createdByUser = true)
            f.nutritionRepo.flush()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val holder = launch(Dispatchers.Default) {
                withFullBackupOperation {
                    entered.complete(Unit)
                    release.await()
                }
            }
            entered.await()
            val resetter = PersonalizationResetter(f.sources)
            val reset = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                resetter.reset()
            }

            // The reset is suspended behind the wholesale-backup lock; it must not
            // clear memory while the restore/export window is held.
            assertFalse(reset.isCompleted)
            assertEquals(1, f.nutritionRepo.memory.value.size)

            release.complete(Unit)
            holder.join()
            reset.await()
            assertTrue(f.nutritionRepo.memory.value.isEmpty())
            assertTrue(f.db.nutritionDao().allMemory().isEmpty())
        } finally {
            f.close()
        }
    }

    @Test
    fun `reset is idempotent`() {
        val f = Fixture(context)
        try {
            seedPreserved(f)
            seedPersonalization(f)
            val resetter = PersonalizationResetter(f.sources)
            runBlocking {
                resetter.reset()
                resetter.reset()
            }
            assertEquals(1, f.personaStore.personas.value.size)
            assertEquals(UiPrefsSnapshot(), f.uiPrefs.snapshot())
            assertEquals(ChatSettingsSnapshot(), f.chatSettings.snapshot())
            assertEquals(1, f.nutritionRepo.meals.value.size)
            assertEquals("Ada", f.healthProfileStore.profile.value.name)
        } finally {
            f.close()
        }
    }

    @Test
    fun `suspended persona writes fail safely and retry re-runs the reset`() = runBlocking {
        val f = Fixture(context)
        try {
            val custom = seedPersonalization(f)
            val resetter = PersonalizationResetter(f.sources)
            f.personaStore.suspendWrites()

            resetter.reset()

            assertTrue(resetter.resetFailed.value)
            assertTrue(f.personaStore.personas.value.any { it.id == custom.id })

            f.personaStore.resumeWrites()
            resetter.retry()

            assertFalse(resetter.resetFailed.value)
            assertEquals(1, f.personaStore.personas.value.size)
            val default = f.personaStore.personas.value.single()
            assertTrue(default.isDefault)
            assertEquals(default.id, f.personaRepo.selected.value)
            assertEquals(UiPrefsSnapshot(), f.uiPrefs.snapshot())
        } finally {
            f.close()
        }
    }

    @Test
    fun `failed memory flush surfaces through writeFailed and retry flushes it`() = runBlocking {
        val armed = AtomicBoolean(false)
        val f = Fixture(context, faultInjector = { if (armed.get()) error("disk full") })
        try {
            f.nutritionRepo.addMemory("Prefers oats", createdByUser = true)
            f.nutritionRepo.flush()
            assertEquals(1, f.db.nutritionDao().allMemory().size)

            armed.set(true)
            val resetter = PersonalizationResetter(f.sources)
            resetter.reset()

            assertTrue(f.nutritionRepo.lastWriteFailed.value)
            assertTrue(resetter.writeFailed.first())
            assertEquals(1, f.db.nutritionDao().allMemory().size)

            armed.set(false)
            resetter.retry()

            assertFalse(f.nutritionRepo.lastWriteFailed.value)
            assertFalse(resetter.writeFailed.first())
            assertTrue(f.db.nutritionDao().allMemory().isEmpty())
        } finally {
            f.close()
        }
    }
}
