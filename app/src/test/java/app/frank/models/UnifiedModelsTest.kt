package app.frank.models

import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.llm.LlmModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedModelsTest {

    private fun conn(id: String, name: String) = ProviderConnection(
        id = id,
        kind = ProviderKind.OPENAI_COMPAT,
        displayName = name,
    )

    @Test
    fun `cloud models are grouped by provider`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(
                    listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini")),
                ),
                conn("p2", "Second") to ConnectionStatus.Connected(listOf(LlmModel("llama-3"))),
            ),
            current = null,
        )

        assertEquals(
            listOf("gpt-4o", "gpt-4o-mini", "llama-3"),
            models.map { (it.ref as ModelRef.Cloud).modelId },
        )
        assertEquals("OpenAI", models[0].providerName)
        assertEquals("Second", models[2].providerName)
    }

    @Test
    fun `disconnected providers contribute no models`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.HttpError(401, "bad"),
                conn("p2", "Second") to ConnectionStatus.Disconnected,
            ),
            current = null,
        )
        assertTrue(models.isEmpty())
    }

    @Test
    fun `hidden models are excluded while others remain`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI").copy(hiddenModels = setOf("gpt-4o")) to
                    ConnectionStatus.Connected(listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini"))),
            ),
            current = null,
        )
        assertEquals(listOf("gpt-4o-mini"), models.map { it.label })
    }

    @Test
    fun `hidden favorited model does not appear under favorites filter`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI").copy(
                    hiddenModels = setOf("gpt-4o"),
                    favoriteModels = setOf("gpt-4o"),
                ) to ConnectionStatus.Connected(
                    listOf(
                        LlmModel("gpt-4o"),
                        LlmModel("gpt-4o-mini")
                    )
                ),
            ),
            current = null,
        )
        assertTrue(filterModels(models, ModelFilter.FAVORITES).isEmpty())
    }

    @Test
    fun `disconnected provider contributes nothing even with hidden models`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn(
                    "p1",
                    "OpenAI"
                ).copy(hiddenModels = setOf("gpt-4o")) to ConnectionStatus.Disconnected,
            ),
            current = null,
        )
        assertTrue(models.isEmpty())
    }

    @Test
    fun `favorites flag follows provider favorites`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI").copy(favoriteModels = setOf("gpt-4o")) to
                    ConnectionStatus.Connected(listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini"))),
            ),
            current = null,
        )

        val favs = models.filter { it.favorite }.map { it.key }
        assertEquals(listOf("cloud/p1/gpt-4o"), favs)
        assertTrue(hasAnyFavorite(models))
    }

    @Test
    fun `hasAnyFavorite false when nothing starred`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(listOf(LlmModel("gpt-4o"))),
            ),
            current = null,
        )
        assertFalse(hasAnyFavorite(models))
    }

    @Test
    fun `selected flag follows the current global ref`() {
        val current = ModelRef.Cloud("p1", "gpt-4o")
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(
                    listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini")),
                ),
            ),
            current = current,
        )
        assertEquals(listOf(true, false), models.map { it.selected })
        assertEquals("gpt-4o", models.first().label)
    }

    @Test
    fun `selected cloud model is promoted across providers`() {
        val current = ModelRef.Cloud("p1", "gpt-4o")
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(
                    listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini")),
                ),
                conn("p2", "Second") to ConnectionStatus.Connected(listOf(LlmModel("llama-3"))),
            ),
            current = current,
        )
        assertEquals("gpt-4o", models.first().label)
        assertEquals(
            listOf("gpt-4o", "gpt-4o-mini", "llama-3"),
            models.map { it.label },
        )
    }

    @Test
    fun `exactly one selected row survives at index 0`() {
        val current = ModelRef.Cloud("p1", "gpt-4o")
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(
                    listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini")),
                ),
            ),
            current = current,
        )
        assertEquals(1, models.count { it.selected })
        assertTrue(models.first().selected)
    }

    @Test
    fun `favorites filter and search preserve promoted order`() {
        val current = ModelRef.Cloud("p1", "gpt-4o")
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI").copy(favoriteModels = setOf("gpt-4o", "gpt-4o-mini")) to
                    ConnectionStatus.Connected(listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini"))),
            ),
            current = current,
        )
        assertEquals(
            listOf("gpt-4o", "gpt-4o-mini"),
            filterModels(models, ModelFilter.FAVORITES).map { it.label },
        )
        assertEquals(
            listOf("gpt-4o", "gpt-4o-mini"),
            filterModelsByQuery(models, "gpt").map { it.label },
        )
    }

    @Test
    fun `filter ALL returns everything and FAVORITES only starred`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI").copy(favoriteModels = setOf("gpt-4o")) to
                    ConnectionStatus.Connected(listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini"))),
            ),
            current = null,
        )

        assertEquals(2, filterModels(models, ModelFilter.ALL).size)
        assertEquals(
            listOf("cloud/p1/gpt-4o"),
            filterModels(models, ModelFilter.FAVORITES).map { it.key },
        )
    }

    @Test
    fun `blank query returns all models`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(listOf(LlmModel("gpt-4o"))),
            ),
            current = null,
        )
        assertEquals(models, filterModelsByQuery(models, ""))
        assertEquals(models, filterModelsByQuery(models, "   "))
    }

    @Test
    fun `substring match on label is case-insensitive`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(listOf(LlmModel("gpt-4o"))),
            ),
            current = null,
        )
        assertEquals(listOf("gpt-4o"), filterModelsByQuery(models, "GPT").map { it.label })
    }

    @Test
    fun `query is trimmed before matching`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(listOf(LlmModel("gpt-4o"))),
            ),
            current = null,
        )
        assertEquals(listOf("gpt-4o"), filterModelsByQuery(models, "  gpt-4o  ").map { it.label })
    }

    @Test
    fun `no match returns empty list`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(listOf(LlmModel("gpt-4o"))),
            ),
            current = null,
        )
        assertTrue(filterModelsByQuery(models, "zzz-no-such-model").isEmpty())
    }

    @Test
    fun `query matches cloud model via provider name`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(
                    listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini")),
                ),
            ),
            current = null,
        )
        assertEquals(
            listOf("gpt-4o", "gpt-4o-mini"),
            filterModelsByQuery(models, "openai").map { it.label })
    }

    @Test
    fun `search preserves ordering of matches`() {
        val models = buildUnifiedModels(
            connections = listOf(
                conn("p1", "OpenAI") to ConnectionStatus.Connected(
                    listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini"), LlmModel("o1")),
                ),
            ),
            current = null,
        )
        assertEquals(
            listOf("gpt-4o", "gpt-4o-mini"),
            filterModelsByQuery(models, "gpt").map { it.label },
        )
    }

    @Test
    fun `favorites filter falls back to ALL when no favorites exist`() {
        assertEquals(ModelFilter.ALL, fallbackFilter(ModelFilter.FAVORITES, anyFavorite = false))
        assertEquals(ModelFilter.ALL, fallbackFilter(ModelFilter.ALL, anyFavorite = false))
    }

    @Test
    fun `favorites filter stays when favorites exist`() {
        assertEquals(
            ModelFilter.FAVORITES,
            fallbackFilter(ModelFilter.FAVORITES, anyFavorite = true)
        )
    }
}
