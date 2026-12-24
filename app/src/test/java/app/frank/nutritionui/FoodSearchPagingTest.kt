package app.frank.nutritionui

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.BarcodeLookup
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Paging on the food-search surface: when the next page is asked for, when an
 * unsubmitted edit suspends it, and how a failed page keeps the rows it had and
 * offers a retry. Input and result-row contracts live in [FoodSearchScreenTest]
 * and [FoodSearchResultsTest].
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class FoodSearchPagingTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h400dp")
    fun `reaching the end of the results asks for the next page`() {
        val requests = AtomicInteger()
        val engine = MockEngine { request ->
            requests.incrementAndGet()
            val page = request.url.parameters["page"]!!.toInt()
            val body = if (page == 1) {
                pageBody((1..10).map { "1000000000$it" }, count = 100)
            } else {
                pageBody((1..5).map { "2000000000$it" }, count = 100)
            }
            respond(content = body, headers = jsonHeaders())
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
            rule.onAllNodesWithTag("foodSearchResult-10000000001")
                .fetchSemanticsNodes().isNotEmpty()
        }
        // A page that fits the viewport may prefetch immediately; either way the
        // next page is reached by the scroll trigger below.
        assertTrue(requests.get() in 1..2)

        repeat(4) { rule.onNodeWithTag("foodSearchResults").performTouchInput { swipeUp() } }
        rule.waitUntil(timeoutMillis = 5_000) { requests.get() == 2 }
        repeat(3) { rule.onNodeWithTag("foodSearchResults").performTouchInput { swipeUp() } }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchResult-20000000005")
                .fetchSemanticsNodes().isNotEmpty()
        }
        // Ten + five rows: the raw 50-row page reached 100, so the list stops here.
        assertEquals(2, requests.get())
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h400dp")
    fun `an unsubmitted edit suspends paging`() {
        val requests = AtomicInteger()
        val engine = MockEngine { request ->
            requests.incrementAndGet()
            val page = request.url.parameters["page"]!!.toInt()
            val body = pageBody((1..10).map { "$page" + "000000000$it" }, count = 100)
            respond(content = body, headers = jsonHeaders())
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
            rule.onAllNodesWithTag("foodSearchResult-10000000001")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Edited but not submitted: the rows on screen are another query's.
        rule.waitForIdle()
        val beforeEdit = requests.get()
        rule.onNodeWithTag("foodSearchField").performTextReplacement("oatmeal")
        repeat(4) { rule.onNodeWithTag("foodSearchResults").performTouchInput { swipeUp() } }
        rule.waitForIdle()
        assertEquals(beforeEdit, requests.get())
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h400dp")
    fun `a failed page keeps its rows and retries the page`() {
        val requests = AtomicInteger()
        val page2Fails = AtomicBoolean(true)
        val engine = MockEngine { request ->
            requests.incrementAndGet()
            val page = request.url.parameters["page"]!!.toInt()
            when {
                page == 1 -> respond(
                    content = pageBody((1..10).map { "1000000000$it" }, count = 100),
                    headers = jsonHeaders(),
                )
                page2Fails.getAndSet(false) -> throw IOException("no network")
                else -> respond(
                    content = pageBody((1..5).map { "2000000000$it" }, count = 100),
                    headers = jsonHeaders(),
                )
            }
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
            rule.onAllNodesWithTag("foodSearchResult-10000000001")
                .fetchSemanticsNodes().isNotEmpty()
        }
        repeat(4) { rule.onNodeWithTag("foodSearchResults").performTouchInput { swipeUp() } }
        rule.waitUntil(timeoutMillis = 5_000) { requests.get() == 2 }
        repeat(3) { rule.onNodeWithTag("foodSearchResults").performTouchInput { swipeUp() } }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchError").fetchSemanticsNodes().isNotEmpty()
        }
        // The rows the user already had stay; the failure offers a page retry. The
        // grid's rows are lazy, so scroll the earlier row back into the viewport
        // before asserting it, then return to the retry row.
        rule.onNodeWithTag("foodSearchResults")
            .performScrollToNode(hasTestTag("foodSearchResult-10000000009"))
        rule.onNodeWithTag("foodSearchResult-10000000009").assertExists()
        assertEquals(2, requests.get())

        rule.onNodeWithTag("foodSearchResults").performScrollToNode(hasText("Retry"))
        rule.onNodeWithText("Retry").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { requests.get() == 3 }
        repeat(3) { rule.onNodeWithTag("foodSearchResults").performTouchInput { swipeUp() } }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchResult-20000000005")
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(3, requests.get())
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h400dp")
    fun `an unsubmitted edit withholds the page retry`() {
        val engine = MockEngine { request ->
            val page = request.url.parameters["page"]!!.toInt()
            if (page == 1) {
                respond(
                    content = pageBody((1..10).map { "1000000000$it" }, count = 100),
                    headers = jsonHeaders(),
                )
            } else {
                throw IOException("no network")
            }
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
            rule.onAllNodesWithTag("foodSearchResult-10000000001")
                .fetchSemanticsNodes().isNotEmpty()
        }
        repeat(4) { rule.onNodeWithTag("foodSearchResults").performTouchInput { swipeUp() } }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchError").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Retry").assertExists()

        // An unsubmitted edit suspends paging, so the page retry would clear the
        // error and fetch nothing; it must be withheld while the query differs.
        rule.onNodeWithTag("foodSearchField").performTextReplacement("oatmeal")
        rule.waitForIdle()
        rule.onNodeWithText("Retry").assertDoesNotExist()
        rule.onNodeWithTag("foodSearchError").assertExists()
    }
}
