package app.frank.models

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun cloudModel(
        connId: String = "p1",
        id: String = "gpt-4o",
        selected: Boolean = false,
        favorite: Boolean = false,
    ) = UnifiedModel(
        ref = ModelRef.Cloud(connId, id),
        key = "cloud/$connId/$id",
        label = id,
        providerName = "OpenAI",
        favorite = favorite,
        selected = selected,
    )

    @Test
    fun `filter group renders both labels`() {
        rule.setContent {
            ModelsFilterGroup(
                filter = ModelFilter.ALL,
                anyFavorite = true,
                onFilter = {})
        }
        rule.onNodeWithText("All").assertExists()
        rule.onNodeWithText("Favorites").assertExists()
    }

    @Test
    fun `filter group reflects the given filter as selected`() {
        rule.setContent {
            ModelsFilterGroup(
                filter = ModelFilter.FAVORITES,
                anyFavorite = true,
                onFilter = {})
        }
        rule.onNodeWithText("Favorites").assertIsOn()
        rule.onNodeWithText("All").assertIsOff()
    }

    @Test
    fun `clicking all fires onFilter with ALL`() {
        var received: ModelFilter? = null
        rule.setContent {
            ModelsFilterGroup(
                filter = ModelFilter.FAVORITES,
                anyFavorite = true,
                onFilter = { received = it })
        }
        rule.onNodeWithText("All").performClick()
        assertEquals(ModelFilter.ALL, received)
    }

    @Test
    fun `clicking favorites fires onFilter with FAVORITES`() {
        var received: ModelFilter? = null
        rule.setContent {
            ModelsFilterGroup(
                filter = ModelFilter.ALL,
                anyFavorite = true,
                onFilter = { received = it })
        }
        rule.onNodeWithText("Favorites").performClick()
        assertEquals(ModelFilter.FAVORITES, received)
    }

    @Test
    fun `filter group announces the active filter via stateDescription`() {
        rule.setContent {
            ModelsFilterGroup(
                filter = ModelFilter.FAVORITES,
                anyFavorite = true,
                onFilter = {})
        }
        rule.onNodeWithTag("models_filter_group").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Favorites"),
        )
    }

    @Test
    fun `filter group fills the available width`() {
        rule.setContent {
            ModelsFilterGroup(
                filter = ModelFilter.ALL,
                anyFavorite = true,
                onFilter = {})
        }
        val rootWidth = rule.onRoot().fetchSemanticsNode().boundsInRoot.width
        val group = rule.onNodeWithTag("models_filter_group").fetchSemanticsNode().boundsInRoot
        assertEquals(rootWidth, group.width, 1f)
        assertTrue("filter group must start at the content start: [$group]", group.left <= 1f)
    }

    @Test
    fun `filter chips expose selected semantics`() {
        rule.setContent {
            ModelsFilterGroup(
                filter = ModelFilter.ALL,
                anyFavorite = true,
                onFilter = {})
        }
        rule.onNodeWithText("All").assertIsSelected()
        rule.onNodeWithText("Favorites").assertIsNotSelected()
    }

    @Test
    fun `row shows label and provider subtitle`() {
        rule.setContent { ModelListRow(model = cloudModel(), onPick = {}, onToggleFavorite = {}) }
        rule.onNodeWithText("gpt-4o").assertExists()
        rule.onNodeWithText("OpenAI").assertExists()
    }

    @Test
    fun `clicking the row fires onPick`() {
        var picked = false
        rule.setContent {
            ModelListRow(
                model = cloudModel(),
                onPick = { picked = true },
                onToggleFavorite = {})
        }
        rule.onNodeWithTag("model_cloud/p1/gpt-4o").performClick()
        assertEquals(true, picked)
    }

    @Test
    fun `clicking the favorite button fires onToggleFavorite not onPick`() {
        var picked = false
        var toggled = false
        rule.setContent {
            ModelListRow(
                model = cloudModel(),
                onPick = { picked = true },
                onToggleFavorite = { toggled = true })
        }
        rule.onNodeWithTag("fav_toggle_cloud/p1/gpt-4o").performClick()
        assertEquals(false, picked)
        assertEquals(true, toggled)
    }

    @Test
    fun `selected row exposes selected semantics`() {
        rule.setContent {
            ModelListRow(model = cloudModel(selected = true), onPick = {}, onToggleFavorite = {})
        }
        rule.onNodeWithTag("model_cloud/p1/gpt-4o").assertIsSelected()
    }

    @Test
    fun `non-selected row is not selected`() {
        rule.setContent {
            ModelListRow(model = cloudModel(selected = false), onPick = {}, onToggleFavorite = {})
        }
        rule.onNodeWithTag("model_cloud/p1/gpt-4o").assertIsNotSelected()
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `filter and query survive state restoration`() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            ModelsSectionContent(
                unified = kotlinx.collections.immutable.persistentListOf(
                    cloudModel(id = "gpt-4o", favorite = true),
                    cloudModel(id = "llama", favorite = false),
                ),
                hasConnections = true,
            )
        }
        rule.onNodeWithText("Favorites").performClick()
        rule.onNodeWithTag("modelSearch").performTextInput("gpt")

        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithText("Favorites").assertIsOn()
        rule.onNodeWithTag("modelSearch").assertTextContains("gpt")
        rule.onNodeWithText("gpt-4o").assertExists()
        rule.onNodeWithText("llama").assertDoesNotExist()
    }

    @Test
    fun `search field sits above the filter group`() {
        rule.setContent {
            ModelsSectionContent(unified = persistentListOf(cloudModel(favorite = true)))
        }
        val searchTop = rule.onNodeWithTag("modelSearch")
            .fetchSemanticsNode().boundsInRoot.top
        val filterTop = rule.onNodeWithTag("models_filter_group")
            .fetchSemanticsNode().boundsInRoot.top
        assertTrue(searchTop < filterTop)
    }

    @Test
    fun `empty models screen renders the search field and the no-provider state`() {
        var adds = 0
        rule.setContent {
            ModelsSectionContent(unified = persistentListOf(), onAddConnection = { adds++ })
        }
        rule.onNodeWithTag("modelSearch").assertExists()
        rule.onNodeWithText("Connect AI to load models").assertExists()
        // With no connection there is nothing to filter; the empty state carries
        // the one next action instead of dead filters.
        rule.onNodeWithTag("models_filter_group").assertDoesNotExist()
        rule.onNodeWithTag("modelsEmptyAddConnection").assertExists().performClick()
        assertEquals(1, adds)
    }

    @Test
    fun `a connected provider with no models shows the empty state`() {
        rule.setContent {
            ModelsSectionContent(unified = persistentListOf(), hasConnections = true)
        }
        rule.onNodeWithText("No models available yet").assertExists()
    }

    @Test
    fun `a validating provider shows a loading state, not an empty one`() {
        rule.setContent {
            ModelsSectionContent(
                unified = persistentListOf(),
                hasConnections = true,
                validating = true,
            )
        }
        rule.onNodeWithText("No models available yet").assertDoesNotExist()
        rule.onNodeWithText("Loading models").assertIsDisplayed()
        rule.onNodeWithContentDescription("Loading models").assertExists()
    }

    @Test
    fun `a failed provider shows the retry action`() {
        rule.setContent {
            ModelsSectionContent(
                unified = persistentListOf(),
                hasConnections = true,
                failed = true,
            )
        }
        rule.onNodeWithText("Couldn't load models from your AI").assertExists()
        rule.onNodeWithText("Retry").assertExists()
    }
}
