package app.frank.settings

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.backup.FullBackupSources
import app.frank.backup.PersonalizationResetter
import app.frank.backup.local
import app.frank.personas.Persona
import app.frank.ui.FrankTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The narrow personalization reset lives in the Danger Zone. These tests cover
 * its confirm/cancel, reset scope, done snackbar and write-failure retry through
 * that screen.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DangerZonePersonalizationResetTest {

    @get:Rule
    val rule = createComposeRule()

    private class Fixture {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        private val dir = File(ctx.cacheDir, "danger-reset-${System.nanoTime()}").apply { mkdirs() }
        val sources = FullBackupSources.local(ctx, dir, onboardingDone = { true })
        val resetter = PersonalizationResetter(sources)

        fun close() = sources.close()
    }

    private fun seedCustomPersona(f: Fixture): Persona {
        val custom = Persona(
            id = "p1",
            name = "Coach",
            emoji = "🎯",
            systemPrompt = "Custom",
        )
        f.sources.personaStore.upsert(custom)
        f.sources.personaRepo.select(custom.id)
        return custom
    }

    @Test
    fun `reset confirm cancel keeps data and confirm resets only personalization`() {
        val f = Fixture()
        try {
            val custom = seedCustomPersona(f)
            f.sources.nutritionRepo.addMemory("Loves oats", createdByUser = true)
            f.sources.uiPrefs.setTheme(ThemeMode.DARK)

            rule.setContent {
                FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                    DangerZoneScreen(deps = testDiaryDataDeps(personalizationResetter = f.resetter))
                }
            }
            rule.onNodeWithTag("personalization-reset-action").performScrollTo().performClick()
            rule.onNodeWithText("Reset personalization?").assertExists()
            rule.onNodeWithText("Cancel").performClick()
            rule.waitForIdle()
            assertTrue(f.sources.nutritionRepo.memory.value.isNotEmpty())
            assertTrue(f.sources.personaStore.personas.value.any { it.id == custom.id })
            assertEquals(ThemeMode.DARK, f.sources.uiPrefs.theme.value)

            rule.onNodeWithTag("personalization-reset-action").performScrollTo().performClick()
            rule.onNodeWithTag("personalizationResetConfirm").performClick()
            rule.waitUntil(timeoutMillis = 5_000) {
                f.sources.nutritionRepo.memory.value.isEmpty() &&
                    f.sources.personaStore.personas.value.size == 1 &&
                    f.sources.uiPrefs.theme.value == ThemeMode.SYSTEM
            }
            assertEquals(1, f.sources.personaStore.personas.value.size)
            assertTrue(f.sources.personaStore.personas.value.single().isDefault)
            assertEquals(UiPrefsSnapshot(), f.sources.uiPrefs.snapshot())
            assertEquals(
                f.sources.personaStore.getDefault().id,
                f.sources.personaRepo.selected.value,
            )
            rule.waitUntil(timeoutMillis = 5_000) {
                rule.onAllNodesWithText("Personalization reset").fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            f.close()
        }
    }

    @Test
    fun `write failure banner retries the reset`() {
        val f = Fixture()
        try {
            seedCustomPersona(f)
            f.sources.personaStore.suspendWrites()

            rule.setContent {
                FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                    DangerZoneScreen(deps = testDiaryDataDeps(personalizationResetter = f.resetter))
                }
            }
            rule.onNodeWithTag("personalization-reset-action").performScrollTo().performClick()
            rule.onNodeWithTag("personalizationResetConfirm").performClick()
            rule.waitUntil(timeoutMillis = 5_000) {
                f.resetter.resetFailed.value
            }
            rule.waitForIdle()
            rule.onNodeWithTag("settings-write-failed").performScrollTo().assertIsDisplayed()

            f.sources.personaStore.resumeWrites()
            rule.onNodeWithText("Retry").performClick()
            rule.waitUntil(timeoutMillis = 5_000) {
                !f.resetter.resetFailed.value &&
                    f.sources.personaStore.personas.value.size == 1
            }
            rule.waitUntil(timeoutMillis = 5_000) {
                rule.onAllNodesWithTag("settings-write-failed").fetchSemanticsNodes().isEmpty()
            }
            assertTrue(f.sources.personaStore.personas.value.single().isDefault)
        } finally {
            f.close()
        }
    }
}
