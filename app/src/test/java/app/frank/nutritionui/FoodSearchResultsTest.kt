package app.frank.nutritionui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.BarcodeLookup
import app.frank.nutrition.MealItemInput
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Search-result rows: the printed figures, the enrichment hand-off into the
 * portion dialog, and how the list behaves while one row is opening. Input and
 * error states live in [FoodSearchScreenTest]; paging in [FoodSearchPagingTest].
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class FoodSearchResultsTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `picking a search hit fetches the full product before the portion dialog`() {
        var picked: app.frank.nutrition.FoodResult? = null
        val engine = MockEngine { request ->
            val body = if (request.url.toString().contains("/api/v3/product/")) {
                """{"code":"9002490100070","status":"success","product":{
                 "product_name":"Energy drink","brands":"Red Bull",
                 "nutriments":{"energy-kcal_100g":45,"proteins_100g":0,
                  "carbohydrates_100g":11,"fat_100g":0,
                  "caffeine_100g":0.032,"caffeine_unit":"g"}}}"""
            } else {
                """{"hits":[{"code":"9002490100070","product_name":"Energy drink",
                 "brands":["Red Bull"],"nutriments":{"energy-kcal_100g":45}}]}"""
            }
            respond(
                body,
                headers = headersOf(
                    HttpHeaders.ContentType,
                    ContentType.Application.Json.toString(),
                ),
            )
        }
        val lookup = BarcodeLookup(
            client = HttpClient(engine),
            searchLangs = { "en" },
        )
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { food, _, _ -> picked = food },
                lookup = lookup,
            )
        }

        rule.onNodeWithTag("foodSearchField").performTextInput("red bull")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchResult-9002490100070")
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("foodSearchResult-9002490100070").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("portionDialog").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("portionAdd").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { picked != null }

        assertNotNull("onPick was not called", picked)
        assertEquals(32.0, picked!!.caffeineMg!!, 0.0001)
    }

    @Test
    fun `a result row keeps energy, the macro ladder and only a per-serving basis`() {
        val engine = MockEngine {
            respond(
                content = """{"hits":[
                    {"code":"30000000001","product_name":"Granola","brands":["Farm"],
                     "quantity":"500 g","nutriscore_grade":"a","nova_group":3,
                     "nutriments":{"energy-kcal_100g":380,"proteins_100g":10,
                      "carbohydrates_100g":60,"fat_100g":7}},
                    {"code":"30000000002","product_name":"Yogurt","brands":["Farm"],
                     "serving_quantity":30,"serving_quantity_unit":"g",
                     "nutriments":{"energy-kcal_serving":120,"proteins_serving":5}}]}""",
                headers = jsonHeaders(),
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

        rule.onNodeWithTag("foodSearchField").performTextInput("granola")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchResult-30000000002")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Energy plus the macro ladder in the app's own short labels, so four
        // figures fit one line next to the photo.
        rule.onNodeWithText("380 kcal · P 10 · C 60 · F 7").assertExists()
        // A per-serving figure without its basis would read as per-100 g: the basis
        // rides inside the energy token, which keeps the ladder on the line.
        rule.onNodeWithText("120 kcal/30 g · P 5").assertExists()
        rule.onNodeWithText("per 100 g", substring = true).assertDoesNotExist()
        // Nutri-Score, NOVA and the package size ran the line past one line on a
        // compact screen; the row picks a product, it does not read the label.
        rule.onNodeWithText("Nutri-Score", substring = true).assertDoesNotExist()
        rule.onNodeWithText("NOVA", substring = true).assertDoesNotExist()
        rule.onNodeWithText("500 g", substring = true).assertDoesNotExist()
    }

    @Test
    fun `other rows are disabled while one result is being enriched`() {
        val gate = CompletableDeferred<Unit>()
        val engine = MockEngine { request ->
            if (request.url.encodedPath.contains("product")) {
                gate.await()
                respond(content = "", status = HttpStatusCode.NotFound)
            } else {
                respond(
                    content = pageBody(listOf("10000000001", "10000000002"), count = 2),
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
            rule.onAllNodesWithTag("foodSearchResult-10000000002")
                .fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithTag("foodSearchResult-10000000001").performClick()
        rule.waitForIdle()
        // The request is held open: the tapped row stays enabled and carries the wait
        // itself (the sheen is not assertable here), announcing it as its state; the
        // others are disabled instead of swallowing the tap.
        rule.onNodeWithTag("foodSearchResult-10000000001").assertIsEnabled()
        rule.onNodeWithTag("foodSearchResult-10000000001")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Opening product"))
        rule.onNodeWithTag("foodSearchResult-10000000002").assertIsNotEnabled()

        gate.complete(Unit)
    }

    @Test
    fun `picking a result opens the portion dialog and appends a scaled draft`() {
        val engine = MockEngine {
            respond(
                content = searchHitsBody(),
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        val drafts = mutableListOf<MealItemInput>()
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { food, grams, count ->
                    drafts += scaledFoodItems(food, grams, count)
                },
                lookup = lookup,
            )
        }

        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchResult-3017620422003")
                .fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithTag("foodSearchResult-3017620422003").performClick()
        // The portion dialog starts at one basis unit (the per-100 g data).
        rule.onNodeWithTag("portionGrams").performTextReplacement("50")
        rule.onNodeWithTag("portionKcal").assertTextContains("190 kcal", substring = true)
        rule.onNodeWithTag("portionAdd").performClick()
        // The hand-back runs after the surface's exit animation.
        rule.waitUntil(timeoutMillis = 5_000) { drafts.isNotEmpty() }

        val draft = drafts.single()
        assertEquals("Oats · Farm", draft.name)
        assertEquals(50.0, draft.grams!!, 0.0)
        assertEquals(190.0, draft.calories!!, 0.0)
        assertEquals(6.5, draft.proteinG!!, 0.0)
        assertEquals(33.5, draft.carbsG!!, 0.0)
        assertEquals(3.5, draft.fatG!!, 0.0)
        // Search-origin rows must not be recorded as barcode scans.
        assertEquals("search", draft.source)
        assertEquals("3017620422003", draft.sourceId)
    }

    @Test
    fun `picking two portions appends two separate scaled rows`() {
        val engine = MockEngine {
            respond(
                content = searchHitsBody(),
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        val drafts = mutableListOf<MealItemInput>()
        rule.setContent {
            FoodSearchScreen(
                onDismiss = {},
                onPick = { food, grams, count ->
                    drafts += scaledFoodItems(food, grams, count)
                },
                lookup = lookup,
            )
        }

        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchResult-3017620422003")
                .fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithTag("foodSearchResult-3017620422003").performClick()
        rule.onNodeWithTag("portionGrams").performTextReplacement("50")
        rule.onNodeWithTag("portionCountPlus").performClick()
        rule.onNodeWithTag("portionTotalGrams").assertTextContains("100 g", substring = true)
        rule.onNodeWithTag("portionKcal").assertTextContains("380 kcal", substring = true)
        rule.onNodeWithTag("portionAdd").performClick()
        // The hand-back runs after the surface's exit animation.
        rule.waitUntil(timeoutMillis = 5_000) { drafts.size == 2 }

        for (draft in drafts) {
            assertEquals("Oats · Farm", draft.name)
            assertEquals(50.0, draft.grams!!, 0.0)
            assertEquals(190.0, draft.calories!!, 0.0)
            assertEquals(6.5, draft.proteinG!!, 0.0)
            assertEquals("search", draft.source)
            assertEquals("3017620422003", draft.sourceId)
        }
    }

    @Test
    fun `a failed search keeps the results already on screen`() {
        val requests = AtomicInteger()
        val engine = MockEngine {
            if (requests.incrementAndGet() == 1) {
                respond(
                    content = searchHitsBody(),
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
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
            rule.onAllNodesWithTag("foodSearchResult-3017620422003")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // A different query (a repeat would be a cache hit, not a network call).
        rule.onNodeWithTag("foodSearchField").performTextReplacement("oatmeal")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchError").fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithText("Couldn't reach Open Food Facts. Check the connection or enter it manually.")
            .assertExists()
        // One bad request does not blank rows that are still valid results.
        rule.onNodeWithTag("foodSearchResult-3017620422003").assertExists()
        assertEquals(2, requests.get())
    }
}
