package app.frank.connections

import app.frank.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderPresetsTest {

    @Test
    fun `catalog stays the curated core list`() {
        assertEquals(
            listOf(
                R.string.preset_openai,
                R.string.preset_anthropic,
                R.string.preset_google_gemini,
                R.string.preset_openrouter,
                R.string.preset_deepseek,
            ),
            ProviderPresets.all.map { it.labelRes },
        )
    }

    @Test
    fun `every preset url is valid and unique per kind`() {
        val choices = ProviderPresets.all.map { it.kind to it.baseUrl }
        assertEquals(choices.size, choices.toSet().size)
        ProviderPresets.all.forEach { preset ->
            assertTrue(preset.baseUrl, preset.baseUrl.startsWith("https://"))
        }
    }

    @Test
    fun `every provider kind has its default endpoint represented`() {
        ProviderKind.entries.forEach { kind ->
            assertTrue(
                kind.name,
                ProviderPresets.all.any { it.kind == kind && it.baseUrl == kind.defaultBaseUrl },
            )
        }
    }

    @Test
    fun `find matches trimmed urls and rejects custom endpoints`() {
        assertEquals(
            R.string.preset_openrouter,
            ProviderPresets.find(
                ProviderKind.OPENAI_COMPAT,
                " https://openrouter.ai/api/v1 ",
            )?.labelRes,
        )
        assertNull(ProviderPresets.find(ProviderKind.OPENAI_COMPAT, "https://custom.example.com/v1"))
        assertNull(ProviderPresets.find(ProviderKind.ANTHROPIC_COMPAT, "https://api.openai.com/v1"))
        assertNull(ProviderPresets.find(ProviderKind.OPENAI_COMPAT, null))
        // Removed presets stay custom endpoints, not silently labelled.
        assertNull(
            ProviderPresets.find(
                ProviderKind.OPENAI_COMPAT,
                "https://api.groq.com/openai/v1",
            ),
        )
        assertNull(
            ProviderPresets.find(
                ProviderKind.OPENAI_COMPAT,
                "http://127.0.0.1:11434/v1",
            ),
        )
    }

    @Test
    fun `find ignores a trailing slash and accepts the legacy deepseek endpoint`() {
        assertEquals(
            R.string.preset_anthropic,
            ProviderPresets.find(
                ProviderKind.ANTHROPIC_COMPAT,
                "https://api.anthropic.com/v1",
            )?.labelRes,
        )
        assertEquals(
            R.string.preset_deepseek,
            ProviderPresets.find(
                ProviderKind.OPENAI_COMPAT,
                "https://api.deepseek.com/v1",
            )?.labelRes,
        )
        assertEquals(
            R.string.preset_deepseek,
            ProviderPresets.find(
                ProviderKind.OPENAI_COMPAT,
                "https://api.deepseek.com/",
            )?.labelRes,
        )
    }
}
