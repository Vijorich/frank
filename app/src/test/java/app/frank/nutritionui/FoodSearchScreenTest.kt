package app.frank.nutritionui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.input.ImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.BarcodeLookup
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import io.ktor.http.HttpHeaders
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The food-search surface's own contract: submit gating and focus, the leading
 * back arrow, the clear action, failure and rate-limit copy, cooldown state
 * across restoration and the cache path. Result rows and paging live in
 * [FoodSearchResultsTest] and [FoodSearchPagingTest].
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class FoodSearchScreenTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the search field is focused when the surface opens`() {
        val lookup = BarcodeLookup(
            client = HttpClient(MockEngine { respond("""{"hits":[]}""") }),
            searchLangs = { "en" },
        )
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("foodSearchField").assertIsFocused()
    }

    @Test
    fun `food search submit needs two non-blank characters`() {
        val lookup = BarcodeLookup(
            client = HttpClient(MockEngine { respond("""{"hits":[]}""") }),
            searchLangs = { "en" },
        )
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
            )
        }

        rule.onNodeWithTag("foodSearchSubmit").assertIsNotEnabled()
        rule.onNodeWithTag("foodSearchField").performTextReplacement("  ")
        rule.onNodeWithTag("foodSearchSubmit").assertIsNotEnabled()
        rule.onNodeWithTag("foodSearchField").performTextReplacement(" ab ")
        rule.onNodeWithTag("foodSearchSubmit").assertIsEnabled()
    }

    @Test
    fun `submitting the search releases the field focus`() {
        val lookup = BarcodeLookup(
            client = HttpClient(MockEngine { respond("""{"hits":[]}""") }),
            searchLangs = { "en" },
        )
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
            )
        }

        rule.onNodeWithTag("foodSearchField").performClick()
        rule.onNodeWithTag("foodSearchField").assertIsFocused()
        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("foodSearchField").assertIsNotFocused()
    }

    @Test
    fun `the search field's leading arrow is the surface's way back`() {
        var dismissed = false
        val lookup = BarcodeLookup(
            client = HttpClient(MockEngine { respond("""{"hits":[]}""") }),
            searchLangs = { "en" },
        )
        rule.setContent {
            FoodSearchScreen(
                onDismiss = { dismissed = true },
                onPick = { _, _, _ -> },
                lookup = lookup,
            )
        }

        // The input field is the surface's top bar: its root tag is the surface, its
        // leading icon goes back, and the removed manual-create escape is gone.
        rule.onNodeWithTag("foodSearchSheet").assertExists()
        rule.onNodeWithTag("foodSearchManual").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        // Leaving plays the surface's exit before the hand-back to the editor.
        rule.waitUntil(timeoutMillis = 5_000) { dismissed }
    }

    @Test
    fun `a rate-limited search locks the submit and explains the wait`() {
        val requests = AtomicInteger()
        val engine = MockEngine {
            requests.incrementAndGet()
            respond(content = "", status = HttpStatusCode.TooManyRequests)
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
            )
        }

        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchError").fetchSemanticsNodes().isNotEmpty()
        }

        // The endpoint's budget is per minute: further submits stay blocked.
        assertEquals(1, requests.get())
        rule.onNodeWithText("Open Food Facts rate limit reached.", substring = true)
            .assertExists()
        rule.onNodeWithTag("foodSearchSubmit").assertIsNotEnabled()
    }

    @Test
    fun `food search submits from the keyboard once`() {
        val requests = AtomicInteger()
        val engine = MockEngine {
            requests.incrementAndGet()
            respond(
                content = """{"hits":[]}""",
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
            )
        }

        val field = rule.onNodeWithTag("foodSearchField")
        field.performTextInput("oats")
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Search))
        field.performImeAction()

        rule.waitUntil(timeoutMillis = 5_000) { requests.get() == 1 }
        assertEquals(1, requests.get())
    }

    @Test
    fun `the search field's clear action empties the query without searching`() {
        val requests = AtomicInteger()
        val engine = MockEngine {
            requests.incrementAndGet()
            respond(content = pageBody(emptyList(), count = 0), headers = jsonHeaders())
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
            )
        }

        rule.onNodeWithTag("foodSearchClear").assertDoesNotExist()
        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchClear").assertExists().performClick()
        rule.onNodeWithTag("foodSearchClear").assertDoesNotExist()
        rule.onNodeWithTag("foodSearchSubmit").assertIsNotEnabled()
        assertEquals(0, requests.get())
    }

    @Test
    fun `a malformed response gets its own message`() {
        val engine = MockEngine {
            respond(
                content = """{"count":0}""",
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
            )
        }

        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchError").fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithText("Couldn't read the Open Food Facts response. Enter it manually.")
            .assertExists()
        // The reach-failure copy would send the user to check a connection that is fine.
        rule.onNodeWithText("Couldn't reach Open Food Facts. Check the connection or enter it manually.")
            .assertDoesNotExist()
    }

    @Test
    fun `a search already in the cache renders without a new request`() {
        val requests = AtomicInteger()
        val engine = MockEngine {
            requests.incrementAndGet()
            respond(
                content = searchHitsBody(),
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        // Warm the same query through the same instance: one network call.
        runBlocking { lookup.search("oats") }
        assertEquals(1, requests.get())

        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
            )
        }

        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchResult-3017620422003")
                .fetchSemanticsNodes().isNotEmpty()
        }
        // The row above came from the cache: still the single warmed request.
        assertEquals(1, requests.get())
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `a rate-limit cooldown survives state restoration`() {
        val requests = AtomicInteger()
        val engine = MockEngine {
            requests.incrementAndGet()
            respond(content = "", status = HttpStatusCode.TooManyRequests)
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        val tester = StateRestorationTester(rule)
        tester.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
            )
        }

        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchError").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("foodSearchSubmit").assertIsNotEnabled()

        tester.emulateSavedInstanceStateRestore()

        // Still inside the minute: the lockout comes back armed, and a click is inert.
        rule.onNodeWithTag("foodSearchSubmit").assertIsNotEnabled()
        rule.onNodeWithText("Open Food Facts rate limit reached.", substring = true)
            .assertExists()
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitForIdle()
        assertEquals(1, requests.get())
    }

    @Test
    fun `a rate-limit error shows the remaining cooldown`() {
        val nowMs = 1_000_000L
        val engine = MockEngine {
            respond(content = "", status = HttpStatusCode.TooManyRequests)
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
                clock = { nowMs },
            )
        }

        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchError").fetchSemanticsNodes().isNotEmpty()
        }
        // The endpoint's per-minute window, rounded up, replaces the vague "a minute".
        rule.onNodeWithText("Open Food Facts rate limit reached. Try again in 60 s.")
            .assertExists()
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `a cooldown that expired while the surface was gone unlocks on restore`() {
        var nowMs = 1_000_000L
        val engine = MockEngine {
            respond(content = "", status = HttpStatusCode.TooManyRequests)
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        val tester = StateRestorationTester(rule)
        tester.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { _, _, _ -> },
                lookup = lookup,
                clock = { nowMs },
            )
        }

        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchError").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("foodSearchSubmit").assertIsNotEnabled()

        // The surface sat in the background for longer than the one-minute window.
        nowMs += 61_000L
        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithTag("foodSearchSubmit").assertIsEnabled()
        rule.onNodeWithText("Open Food Facts rate limit reached.", substring = true)
            .assertDoesNotExist()
    }
}
