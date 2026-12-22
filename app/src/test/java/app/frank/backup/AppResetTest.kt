package app.frank.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chatvm.ChatSettingsSnapshot
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.connections.ProviderStore
import app.frank.context.ContextSettingsSnapshot
import app.frank.health.HealthProfile
import app.frank.health.Sex
import app.frank.household.Product
import app.frank.models.ModelRef
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionSettings
import app.frank.notify.ReminderSettings
import app.frank.personas.Persona
import app.frank.settings.ThemeMode
import app.frank.settings.UiPrefsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The danger zone's "start over" action: the reset must leave no domain behind
 *  and reopen the wizard gate — the same wholesale contract a backup restore
 *  owns, proven here against every store the sources expose. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppResetTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun tmpDir(name: String): File =
        File(context.cacheDir, "reset-$name-${System.nanoTime()}").apply { mkdirs() }

    private fun seed(sources: FullBackupSources) {
        sources.nutritionRepo.logMeal(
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
            "2026-06-20T08:00:00Z", "k1",
        )
        sources.nutritionRepo.logWater(250, "2026-06-20T08:05:00Z", "w1")
        sources.nutritionRepo.logWeight(80_000.0, "2026-06-20T08:10:00Z", "wt1")
        sources.nutritionRepo.logMeasurement(
            MetricKind.STEPS, 5_000.0, "2026-06-20T08:15:00Z", "st1",
        )
        sources.nutritionRepo.setGoals { it.copy(dailyCalories = 2200.0) }
        sources.nutritionRepo.addMemory("Prefers oats", createdByUser = true)
        sources.healthProfileStore.update { HealthProfile(name = "Ada", sex = Sex.FEMALE) }
        sources.personaStore.upsert(
            Persona(id = "p1", name = "Coach", emoji = "🥗", systemPrompt = "hi", isDefault = false),
        )
        sources.householdStore.updateProducts {
            it + Product(
                id = "prod1", name = "Milk", normalizedName = "milk", defaultUnit = "l",
                createdAtIso = "2026-06-20T08:00:00Z",
            )
        }
        val chat = sources.chatStore.create()
        sources.chatStore.rename(chat.id, "First")
        sources.reminderStore.restore(ReminderSettings(mealEnabled = true))
        sources.modelSelection.set(ModelRef.Cloud(connId = "conn1", modelId = "m"))
        sources.chatSettings.setHouseholdTools(false)
        sources.chatSettings.setTemperature(0.5f)
        sources.contextSettings.setMemoryTemplate("custom")
        sources.uiPrefs.setWidgetsEnabled(false)
        sources.uiPrefs.setTheme(ThemeMode.DARK)
        sources.personaRepo.select("p1")
    }

    @Test
    fun `reset clears every domain and reopens the wizard without touching providers`() {
        val dir = tmpDir("keep")
        var onboardingDone = true
        val vault = FakeVault().apply { put("conn1", "secret") }
        val sources = FullBackupSources.local(
            context, dir,
            onboardingDone = { onboardingDone },
            setOnboardingDone = { onboardingDone = true },
            resetOnboardingDone = { onboardingDone = false },
        )
        val providers = ProviderStore(
            context, "providers-reset-keep-${System.nanoTime()}",
        ).also {
            runBlocking {
                it.upsert(
                    ProviderConnection(
                        id = "conn1", kind = ProviderKind.OPENAI_COMPAT, displayName = "OpenAI",
                    ),
                )
            }
        }
        val secrets = BackupSecrets(vault).also { it.setPassword("backup-pass") }
        seed(sources)

        runBlocking { AppResetter(sources, providers, vault, secrets).reset(wipeProviders = false) }

        val repo = sources.nutritionRepo
        assertTrue(repo.meals.value.isEmpty())
        assertTrue(repo.water.value.isEmpty())
        assertTrue(repo.weight.value.isEmpty())
        assertTrue(repo.measurements.value.isEmpty())
        assertNull(repo.goals.value.dailyCalories)
        assertTrue(repo.settings.value == NutritionSettings())
        assertTrue(repo.memory.value.isEmpty())
        assertTrue(sources.healthProfileStore.profile.value.isEmpty)
        // The store reseeds the default persona: only it survives a reset.
        val personas = sources.personaStore.personas.value
        assertEquals(1, personas.size)
        assertTrue(personas.single().isDefault)
        assertTrue(sources.householdStore.products.value.isEmpty())
        assertTrue(sources.chatStore.sessions.value.isEmpty())
        assertTrue(sources.progressPhotoStore.list().isEmpty())
        assertFalse(sources.reminderStore.settings.value.mealEnabled)
        assertNull(sources.modelSelection.current.value)
        assertEquals(ChatSettingsSnapshot(), sources.chatSettings.snapshot())
        assertEquals(ContextSettingsSnapshot(), sources.contextSettings.snapshot())
        assertEquals(UiPrefsSnapshot(), sources.uiPrefs.snapshot())
        assertEquals(
            sources.personaStore.getDefault().id,
            sources.personaRepo.selected.value,
        )
        assertFalse(onboardingDone)
        assertFalse(secrets.passwordSet.value)
        assertNull(secrets.passwordOrNull())
        // Keep-providers variant: the connection and its key stay armed.
        assertEquals(1, runBlocking { providers.providers.first().size })
        assertTrue(vault.has("conn1"))
        sources.close()
    }

    @Test
    fun `the full reset also disconnects providers and deletes their keys`() {
        val dir = tmpDir("full")
        var onboardingDone = true
        val vault = FakeVault().apply { put("conn1", "secret") }
        val sources = FullBackupSources.local(
            context, dir,
            onboardingDone = { onboardingDone },
            setOnboardingDone = { onboardingDone = true },
            resetOnboardingDone = { onboardingDone = false },
        )
        val providers = ProviderStore(
            context, "providers-reset-full-${System.nanoTime()}",
        ).also {
            runBlocking {
                it.upsert(
                    ProviderConnection(
                        id = "conn1", kind = ProviderKind.OPENAI_COMPAT, displayName = "OpenAI",
                    ),
                )
            }
        }
        val secrets = BackupSecrets(vault)
        seed(sources)

        runBlocking { AppResetter(sources, providers, vault, secrets).reset(wipeProviders = true) }

        assertTrue(runBlocking { providers.providers.first().isEmpty() })
        assertFalse(vault.has("conn1"))
        assertTrue(sources.nutritionRepo.meals.value.isEmpty())
        assertFalse(onboardingDone)
        sources.close()
    }
}
