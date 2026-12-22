package app.frank.chatvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatSettingsTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `generation defaults are null until set`() {
        val settings = ChatSettings(ctx)
        assertNull(settings.temperature.value)
        assertNull(settings.maxTokens.value)
    }

    @Test
    fun `all coach tool groups default on`() {
        val settings = ChatSettings(ctx)
        assertEquals(true, settings.householdTools.value)
        assertEquals(true, settings.importExportTools.value)
        assertEquals(true, settings.healthReads.value)
    }

    @Test
    fun `tool group toggles persist across instances`() {
        val a = ChatSettings(ctx)
        a.setImportExportTools(true)
        a.setHealthReads(true)

        val b = ChatSettings(ctx)
        assertEquals(true, b.importExportTools.value)
        assertEquals(true, b.healthReads.value)

        b.setHealthReads(false)
        assertEquals(false, ChatSettings(ctx).healthReads.value)
    }

    @Test
    fun `generation settings persist across instances`() {
        val a = ChatSettings(ctx)
        a.setTemperature(0.7f)
        a.setMaxTokens(2048)

        val b = ChatSettings(ctx)
        assertEquals(0.7f, b.temperature.value!!, 0.0001f)
        assertEquals(2048, b.maxTokens.value)
    }

    @Test
    fun `out-of-range temperature is coerced and non-positive maxTokens rejected`() {
        val settings = ChatSettings(ctx)
        settings.setTemperature(9f)
        assertEquals(2f, settings.temperature.value!!, 0.0001f)
        settings.setTemperature(-1f)
        assertEquals(0f, settings.temperature.value!!, 0.0001f)
        settings.setMaxTokens(-5)
        assertNull(settings.maxTokens.value)
    }

    @Test
    fun `custom suggestions are trimmed, deduplicated, capped and persisted`() {
        val settings = ChatSettings(ctx)
        settings.setCustomSuggestions(
            (1..8).map { "  Suggestion $it  " } + listOf("Suggestion 1", ""),
        )
        assertEquals(6, settings.customSuggestions.value.size)
        assertEquals("Suggestion 1", settings.customSuggestions.value.first())

        val reloaded = ChatSettings(ctx)
        assertEquals(settings.customSuggestions.value, reloaded.customSuggestions.value)

        settings.setCustomSuggestions(emptyList())
        assertTrue(settings.customSuggestions.value.isEmpty())
        assertTrue(ChatSettings(ctx).customSuggestions.value.isEmpty())
    }

    @Test
    fun `suggestion sanitizer trims to the character cap`() {
        val long = "x".repeat(200)
        assertEquals(
            listOf("x".repeat(ChatSettings.MAX_SUGGESTION_CHARS)),
            ChatSettings.sanitizeSuggestions(listOf(long)),
        )
    }

    @Test
    fun `null clears the override`() {
        val settings = ChatSettings(ctx)
        settings.setTemperature(1.2f)
        settings.setTemperature(null)
        assertNull(settings.temperature.value)

        val reloaded = ChatSettings(ctx)
        assertNull(reloaded.temperature.value)
    }

    @Test
    fun `snapshot and replaceAll round-trip every chat personalization field`() {
        val settings = ChatSettings(ctx)
        settings.setSystemPromptEnabled(false)
        settings.setHouseholdTools(false)
        settings.setImportExportTools(false)
        settings.setHealthReads(false)
        settings.setCustomSuggestions(listOf("  Oats?  ", "Eggs?"))
        settings.setTemperature(0.7f)
        settings.setMaxTokens(2048)
        settings.setMaxTurnTokens(12_000L)

        val snap = settings.snapshot()
        assertEquals(false, snap.systemPromptEnabled)
        assertEquals(false, snap.householdTools)
        assertEquals(false, snap.importExportTools)
        assertEquals(false, snap.healthReads)
        assertEquals(listOf("Oats?", "Eggs?"), snap.customSuggestions)
        assertEquals(0.7f, snap.temperature!!, 0.0001f)
        assertEquals(2048, snap.maxTokens)
        assertEquals(12_000L, snap.maxTurnTokens)

        settings.replaceAll(ChatSettingsSnapshot())
        assertEquals(ChatSettingsSnapshot(), settings.snapshot())
        assertNull(ChatSettings(ctx).temperature.value)
        assertNull(ChatSettings(ctx).maxTokens.value)
        assertNull(ChatSettings(ctx).maxTurnTokens.value)

        settings.replaceAll(snap)
        val reread = ChatSettings(ctx)
        assertEquals(snap, reread.snapshot())
    }

    @Test
    fun `replaceAll sanitizes temperature, caps and suggestions`() {
        val settings = ChatSettings(ctx)
        settings.replaceAll(
            ChatSettingsSnapshot(
                customSuggestions = listOf(" ", "A", "A"),
                temperature = 99f,
                maxTokens = -1,
                maxTurnTokens = 0,
            )
        )
        assertEquals(listOf("A"), settings.customSuggestions.value)
        assertEquals(2f, settings.temperature.value!!, 0.0001f)
        assertNull(settings.maxTokens.value)
        assertNull(settings.maxTurnTokens.value)
    }

    @Test
    fun `racing setter and replaceAll keep memory and disk consistent`() = runBlocking {
        repeat(5) {
            val settings = ChatSettings(ctx)
            settings.replaceAll(
                ChatSettingsSnapshot(systemPromptEnabled = false, householdTools = false)
            )
            val start = CountDownLatch(1)
            val setter = thread {
                start.await()
                settings.setHouseholdTools(true)
            }
            val restore = thread {
                start.await()
                settings.replaceAll(
                    ChatSettingsSnapshot(systemPromptEnabled = false, householdTools = false)
                )
            }
            start.countDown()
            setter.join()
            restore.join()

            // Whichever synchronized write ran last, the persisted snapshot must
            // match the in-memory snapshot instead of resurrecting an older value.
            assertEquals(settings.snapshot(), ChatSettings(ctx).snapshot())
        }
    }
}
