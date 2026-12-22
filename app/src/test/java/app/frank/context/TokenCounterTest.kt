package app.frank.context

import app.frank.connections.ProviderKind
import app.frank.llm.ToolDef
import app.frank.llm.ToolFunctionDef
import com.knuddels.jtokkit.Encodings
import com.knuddels.jtokkit.api.EncodingType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenCounterTest {

    private val registry = Encodings.newLazyEncodingRegistry()

    private fun cl100kCount(text: String) =
        registry.getEncoding(EncodingType.CL100K_BASE).countTokens(text)

    private fun o200kCount(text: String) =
        registry.getEncoding(EncodingType.O200K_BASE).countTokens(text)

    @Test
    fun `published cl100k values hold`() {
        val counter = TokenCounter.forCloud("gpt-4", ProviderKind.OPENAI_COMPAT)
        assertEquals(2, counter.count("Hello world"))
        assertEquals(4, counter.count("Hello, world!"))
    }

    @Test
    fun `cl100k counts match the registry`() {
        val text = "Frank counts tokens exactly: 42.5 kcal, 3 meals, 12 000 steps."
        val counter = TokenCounter.forCloud("gpt-4", ProviderKind.OPENAI_COMPAT)
        assertEquals(cl100kCount(text), counter.count(text))
        assertTrue(counter.isExact)
    }

    @Test
    fun `openai o200k-era prefixes select o200k`() {
        assertEquals(EncodingType.O200K_BASE, selectEncoding("gpt-4o", ProviderKind.OPENAI_COMPAT))
        assertEquals(
            EncodingType.O200K_BASE,
            selectEncoding("gpt-4o-mini", ProviderKind.OPENAI_COMPAT)
        )
        assertEquals(EncodingType.O200K_BASE, selectEncoding("o1", ProviderKind.OPENAI_COMPAT))
        assertEquals(EncodingType.O200K_BASE, selectEncoding("o3-mini", ProviderKind.OPENAI_COMPAT))
        assertEquals(EncodingType.O200K_BASE, selectEncoding("gpt-5", ProviderKind.OPENAI_COMPAT))
        assertEquals(
            EncodingType.O200K_BASE,
            selectEncoding("chatgpt-4o-latest", ProviderKind.OPENAI_COMPAT)
        )
    }

    @Test
    fun `older openai prefixes select cl100k`() {
        assertEquals(EncodingType.CL100K_BASE, selectEncoding("gpt-4", ProviderKind.OPENAI_COMPAT))
        assertEquals(
            EncodingType.CL100K_BASE,
            selectEncoding("gpt-4-turbo", ProviderKind.OPENAI_COMPAT)
        )
        assertEquals(
            EncodingType.CL100K_BASE,
            selectEncoding("gpt-3.5-turbo", ProviderKind.OPENAI_COMPAT)
        )
    }

    @Test
    fun `anthropic endpoints always select cl100k`() {
        assertEquals(
            EncodingType.CL100K_BASE,
            selectEncoding("claude-sonnet-4-20250514", ProviderKind.ANTHROPIC_COMPAT)
        )
        assertEquals(
            EncodingType.CL100K_BASE,
            selectEncoding("gpt-4o", ProviderKind.ANTHROPIC_COMPAT)
        )
    }

    @Test
    fun `gpt-4o counter counts with o200k and is exact`() {
        val text = "A sample that tokenizes differently: 0x1A2B3C, 4.5 stars, Xylophone quorum."
        assertTrue(o200kCount(text) != cl100kCount(text))
        val counter = TokenCounter.forCloud("gpt-4o", ProviderKind.OPENAI_COMPAT)
        assertEquals(o200kCount(text), counter.count(text))
        assertTrue(counter.isExact)
    }

    /**
     * Why o200k stays in the APK while the two legacy tables are dropped: on Russian
     * prose cl100k emits ~60 % more tokens than o200k, so counting an o200k-era model
     * with cl100k would shrink a `ru` chat's usable history to ~62 % of the window.
     * The guard is loose on purpose — the measured gap is ~1.6x, not exactly 1.6x.
     */
    @Test
    fun `cl100k over-counts russian text far more than o200k`() {
        val ru = "Помоги мне спланировать ужин на 600 килокалорий: нужен белок около сорока " +
            "граммов, минимум углеводов и без лактозы. Я не люблю рыбу."
        val ratio = cl100kCount(ru).toDouble() / o200kCount(ru)
        assertTrue("ru ratio was $ratio", ratio > 1.4)
    }

    @Test
    fun `cl100k-era openai models stay exact`() {
        val text = "Hello world, this is a token counting test."
        val counter = TokenCounter.forCloud("gpt-4", ProviderKind.OPENAI_COMPAT)
        assertEquals(cl100kCount(text), counter.count(text))
        assertTrue(counter.isExact)
    }

    @Test
    fun `non-openai tokenizer models use cl100k and are approximate`() {
        val text = "Hello world, this is a token counting test."
        val counter =
            TokenCounter.forCloud("claude-sonnet-4-20250514", ProviderKind.ANTHROPIC_COMPAT)
        assertEquals(cl100kCount(text), counter.count(text))
        assertFalse(counter.isExact)
    }

    @Test
    fun `approximate counter uses cl100k and is not exact`() {
        val text = "Hello world, this is a token counting test."
        val counter = TokenCounter.approximate()
        assertEquals(cl100kCount(text), counter.count(text))
        assertFalse(counter.isExact)
    }

    @Test
    fun `image tokens follow the openai tiles formula off the header bytes`() {
        // A 1x1 PNG: w*h/750 + 85 fixed overhead = 85 tokens.
        val png1x1 =
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="
        assertEquals(
            85,
            TokenCounter.forCloud("gpt-4o", ProviderKind.OPENAI_COMPAT).imageTokensFromDataUrl(png1x1)
        )
        // No parseable header (and no data URL at all): the flat per-photo fallback.
        assertEquals(
            2805,
            TokenCounter.forCloud("claude-sonnet-4-20250514", ProviderKind.ANTHROPIC_COMPAT)
                .imageTokensFromDataUrl("chats/x/photos/y.jpg")
        )
    }

    @Test
    fun `tool def tokens are positive and deterministic`() {
        val counter = TokenCounter.forCloud("gpt-4o", ProviderKind.OPENAI_COMPAT)
        val defs = listOf(
            ToolDef(
                function = ToolFunctionDef(
                    name = "add_meal",
                    description = "Logs a meal to the nutrition diary.",
                    parameters = JsonObject(
                        mapOf(
                            "type" to JsonPrimitive("object"),
                            "properties" to JsonObject(
                                mapOf("name" to JsonObject(mapOf("type" to JsonPrimitive("string")))),
                            ),
                        ),
                    ),
                ),
            ),
            ToolDef(
                function = ToolFunctionDef(
                    name = "lookup_barcode",
                    description = "Looks up a product by barcode.",
                    parameters = JsonObject(mapOf("type" to JsonPrimitive("object"))),
                ),
            ),
        )
        val once = counter.toolDefTokens(defs)
        assertTrue(once > 0)
        assertEquals(once, counter.toolDefTokens(defs))
    }

    @Test
    fun `empty tool def list counts zero`() {
        assertEquals(
            0,
            TokenCounter.forCloud("gpt-4", ProviderKind.OPENAI_COMPAT).toolDefTokens(emptyList())
        )
    }

    @Test
    fun `empty text counts zero`() {
        assertEquals(0, TokenCounter.forCloud("gpt-4", ProviderKind.OPENAI_COMPAT).count(""))
        assertEquals(0, TokenCounter.approximate().count(""))
    }
}
