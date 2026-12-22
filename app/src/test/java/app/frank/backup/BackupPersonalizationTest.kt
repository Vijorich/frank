package app.frank.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chatvm.ChatSettingsSnapshot
import app.frank.nutrition.NutritionBackup
import app.frank.personas.DEFAULT_SYSTEM_PROMPT
import app.frank.personas.Persona
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BackupPersonalizationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun tmpDir(name: String): File =
        File(context.cacheDir, "pb-$name-${System.nanoTime()}").apply { mkdirs() }

    @Test
    fun `chat snapshot and persona selection round-trip`() {
        val source = FullBackupSources.local(context, tmpDir("src"))
        val target = FullBackupSources.local(context, tmpDir("dst"))
        try {
            val custom = Persona(
                id = "p1",
                name = "Coach",
                emoji = "🎯",
                systemPrompt = "Custom prompt",
            )
            source.personaStore.upsert(custom)
            source.personaRepo.select(custom.id)
            source.chatSettings.setSystemPromptEnabled(false)
            source.chatSettings.setHouseholdTools(false)
            source.chatSettings.setImportExportTools(false)
            source.chatSettings.setHealthReads(false)
            source.chatSettings.setCustomSuggestions(listOf("Oats?", "Eggs?"))
            source.chatSettings.setTemperature(0.4f)
            source.chatSettings.setMaxTokens(1024)
            source.chatSettings.setMaxTurnTokens(9_000L)

            val backup = runBlocking { collectFullBackup(source) }
            val settings = backup.settings!!
            assertEquals(false, settings.systemPromptEnabled)
            assertTrue(settings.chat != null)
            assertEquals("p1", settings.personaSelection)

            val encoded = encodeFullBackup(backup)
            assertTrue(encoded.contains("\"chat\""))
            assertTrue(encoded.contains("\"personaSelection\""))
            assertTrue(encoded.contains("\"systemPromptEnabled\""))
            val decoded = parseFullBackup(encoded)!!
            val targetDefault = target.personaRepo.store.getDefault().id
            target.personaRepo.select(targetDefault)
            target.chatSettings.replaceAll(ChatSettingsSnapshot())

            runBlocking { restoreFullBackup(ParsedFullBackup(backup = decoded), target) }

            assertEquals("p1", target.personaRepo.selected.value)
            assertEquals(source.chatSettings.snapshot(), target.chatSettings.snapshot())
            assertTrue(target.personaStore.personas.value.any { it.id == "p1" })
        } finally {
            source.close()
            target.close()
        }
    }

    @Test
    fun `legacy backup decodes additive defaults and ignores retired personalization`() {
        val legacyJson = """
            {
              "version": 1,
              "exportedAtIso": "2026-06-20T00:00:00Z",
              "nutrition": {},
              "settings": {
                "systemPromptEnabled": false,
                "futureField": true,
                "personalization": { "setupIntents": ["LOG_MEALS"], "coachStylePersonaId": "old" }
              }
            }
        """.trimIndent()
        val parsed = parseFullBackup(legacyJson)!!
        val settings = parsed.settings!!
        assertEquals(false, settings.systemPromptEnabled)
        assertNull(settings.chat)
        assertNull(settings.personaSelection)
    }

    @Test
    fun `legacy restore resets chat settings to defaults and selects restored default`() {
        val target = FullBackupSources.local(context, tmpDir("legacy"))
        try {
            val oldPersona = Persona(
                id = "old",
                name = "Old",
                emoji = "🥗",
                systemPrompt = "Old prompt",
            )
            target.personaStore.upsert(oldPersona)
            target.personaRepo.select(oldPersona.id)
            target.chatSettings.replaceAll(
                ChatSettingsSnapshot(
                    systemPromptEnabled = true,
                    householdTools = false,
                    importExportTools = false,
                    healthReads = false,
                    customSuggestions = listOf("Stale suggestion"),
                    temperature = 1.5f,
                    maxTokens = 777,
                    maxTurnTokens = 5_000L,
                )
            )

            val legacy = parseFullBackup(
                """
                {
                  "version": 1,
                  "exportedAtIso": "2026-06-20T00:00:00Z",
                  "nutrition": {},
                  "settings": { "systemPromptEnabled": false }
                }
                """.trimIndent()
            )!!
            runBlocking { restoreFullBackup(ParsedFullBackup(backup = legacy), target) }

            assertEquals(
                ChatSettingsSnapshot(systemPromptEnabled = false),
                target.chatSettings.snapshot(),
            )
            val personas = target.personaStore.personas.value
            assertEquals(1, personas.size)
            assertTrue(personas.single().isDefault)
            assertEquals(personas.single().id, target.personaRepo.selected.value)
        } finally {
            target.close()
        }
    }

    @Test
    fun `invalid persona selection falls back to the restored default persona`() {
        val target = FullBackupSources.local(context, tmpDir("fallback"))
        try {
            val default = Persona(
                id = "default-1",
                name = "Frank",
                emoji = "🥗",
                systemPrompt = DEFAULT_SYSTEM_PROMPT,
                isDefault = true,
            )
            val other = Persona(
                id = "p1",
                name = "Coach",
                emoji = "🎯",
                systemPrompt = "Custom",
            )
            val backup = FullBackup(
                exportedAtIso = "2026-06-21T10:00:00Z",
                nutrition = NutritionBackup(),
                personas = listOf(other, default),
                settings = AppSettingsBackup(personaSelection = "missing-id"),
            )
            runBlocking {
                restoreFullBackup(ParsedFullBackup(backup = backup), target)
            }
            assertEquals("default-1", target.personaRepo.selected.value)
            assertTrue(target.personaStore.personas.value.any { it.id == "p1" })
        } finally {
            target.close()
        }
    }
}
