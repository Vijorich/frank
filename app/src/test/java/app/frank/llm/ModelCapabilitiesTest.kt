package app.frank.llm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCapabilitiesTest {

    @Test
    fun `known text-only families flagged`() {
        assertTrue(ModelCapabilities.likelyTextOnly("deepseek-chat"))
        assertTrue(ModelCapabilities.likelyTextOnly("deepseek-reasoner"))
        assertTrue(ModelCapabilities.likelyTextOnly("deepseek-v4-pro"))
        assertTrue(ModelCapabilities.likelyTextOnly("gpt-3.5-turbo"))
        assertTrue(ModelCapabilities.likelyTextOnly("o3-mini"))
        assertTrue(ModelCapabilities.likelyTextOnly("mistral-large-latest"))
        assertTrue(ModelCapabilities.likelyTextOnly("llama-3.3-70b-versatile"))
        assertTrue(ModelCapabilities.likelyTextOnly("qwen2.5-72b-instruct"))
    }

    @Test
    fun `multimodal families and vision variants not flagged`() {
        assertFalse(ModelCapabilities.likelyTextOnly("gpt-4o"))
        assertFalse(ModelCapabilities.likelyTextOnly("claude-sonnet-4-20250514"))
        assertFalse(ModelCapabilities.likelyTextOnly("gemini-2.5-flash"))
        assertFalse(ModelCapabilities.likelyTextOnly("gemini-4-neon"))
        assertFalse(ModelCapabilities.likelyTextOnly("deepseek-flash"))
        assertFalse(ModelCapabilities.likelyTextOnly("qwen2.5-vl-72b-instruct"))
        assertFalse(ModelCapabilities.likelyTextOnly("llama-4-scout"))
        assertFalse(ModelCapabilities.likelyTextOnly("pixtral-large-latest"))
        assertFalse(ModelCapabilities.likelyTextOnly("gemma3-27b"))
    }
}
