package app.frank.nutrition

import app.frank.nutrition.off.OffRateLimiter
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import io.ktor.http.headersOf
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Search over Search-a-licious: the endpoint and query encoding, the language
 * list, paging, source tagging and entity decoding in hits. Ranking and row
 * collapsing live in [FoodSearchRankingTest].
 */
class BarcodeLookupSearchTest {

    @Test
    fun `search uses the Search-a-licious endpoint and parses per-100g hits`() = runTest {
        val capture = mutableListOf<String>()
        val body = """
            {
              "hits": [
                {
                  "code": "0009800800049",
                  "product_name": "Nutella & go!",
                  "brands": ["Nutella"],
                  "nutriments": {
                    "energy-kcal_100g": 519.23,
                    "proteins_100g": 7.69,
                    "carbohydrates_100g": 63.46,
                    "fat_100g": 25,
                    "fiber_100g": 3.8,
                    "sugars_100g": 44.23,
                    "sodium_100g": 0.23448
                  }
                },
                { "code": "0000000000000", "product_name": "No nutrition", "brands": [] }
              ]
            }
        """.trimIndent()
        val lookup = client(body, HttpStatusCode.OK, capture)

        val results = lookup.search("nutella & go", limit = 3)

        val request = capture.first { it.startsWith("GET ") }
        assertTrue(
            request,
            // Each term is quoted and joined with AND, so `&` cannot become an operator.
            request.startsWith("GET https://search.openfoodfacts.org/search?q=%22nutella%22%20AND%20%22go%22"),
        )
        assertTrue(request, request.contains("page_size=50"))
        assertEquals(1, results.size)
        val food = results.single()
        assertEquals("Nutella & go!", food.name)
        assertEquals("Nutella", food.brand)
        assertEquals("100 g", food.serving)
        assertEquals(519.23, food.calories!!, 0.001)
        assertEquals(234.48, food.sodiumMg!!, 0.001)
        assertEquals("0009800800049", food.barcode)
    }

    @Test
    fun `a picked search hit is enriched with the barcode product's caffeine`() = runTest {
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
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val lookup = BarcodeLookup(
            HttpClient(engine) { expectSuccess = false },
            searchLangs = { "en" },
            rateLimiter = OffRateLimiter.Unlimited,
            language = { "en" },
        )

        val hit = lookup.search("red bull").single()
        assertNull(hit.caffeineMg)
        val full = lookup.enrich(hit)
        assertEquals(32.0, full.caffeineMg!!, 0.0001)
    }

    @Test
    fun `search rejects a too-short query without a request`() = runTest {
        val capture = mutableListOf<String>()
        val lookup = client("""{"hits":[]}""", HttpStatusCode.OK, capture)
        assertTrue(lookup.search("a").isEmpty())
        assertTrue(capture.isEmpty())
    }

    @Test
    fun `search sends the app language first then English`() = runTest {
        // The endpoint defaults to ["en"]; Cyrillic queries returned ~5x more hits
        // with the app's language in the list.
        assertEquals("ru,en", searchUrl("молоко", langs = "ru,en").parameters["langs"])
        assertEquals("en", searchUrl("milk").parameters["langs"])
    }

    @Test
    fun `search asks for a reranking pool and keeps the page in the request`() = runTest {
        val url = searchUrl("oats")
        // Every caller fetches one 50-row candidate pool; the local ranker then
        // returns the caller's limit, so a tool asking for 5 still sees the best 5.
        assertEquals("50", url.parameters["page_size"])
        assertEquals("1", url.parameters["page"])
        assertEquals("50", searchUrl("oats", limit = 3).parameters["page_size"])
        assertEquals("50", searchUrl("oats", limit = 50).parameters["page_size"])
    }

    @Test
    fun `search page reports more hits and the endpoint's total`() = runTest {
        val hits = listOf(pageHit("3017620422003"), pageHit("3017620422004"))
        // The request page size is 50, so a raw total above 50 leaves another page.
        val body = """{"count":100,"hits":[${hits.joinToString(",")}]}"""

        val page = client(body).searchPage("oats", limit = 2)
        assertEquals(2, page.results.size)
        assertTrue(page.hasMore)
        assertEquals(100, page.total)

        // The raw offset reaches the total: this was the last server page.
        val last = client("""{"count":50,"hits":[${hits.joinToString(",")}]}""")
            .searchPage("oats", limit = 2)
        assertFalse(last.hasMore)

        // Without a count, a short page is the end and a full page is not.
        val shortBody = """{"hits":[${hits.first()}]}"""
        assertFalse(client(shortBody).searchPage("oats", limit = 2).hasMore)
        assertTrue(client(body).searchPage("oats", limit = 2).hasMore)
    }

    @Test
    fun `search page asks for the page it was given`() = runTest {
        var url: io.ktor.http.Url? = null
        val engine = MockEngine { request ->
            url = request.url
            respond(
                searchHits,
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        BarcodeLookup(HttpClient(engine) { expectSuccess = false }, searchLangs = { "en" })
            .searchPage("oats", page = 3)
        assertEquals("3", url!!.parameters["page"])
    }

    @Test
    fun `search quotes each term so operators stay literal`() = runTest {
        // `:`, `%`, `"`, `*`, parens and bare AND/OR/NOT are Lucene query syntax to
        // Search-a-licious; quoting keeps them as text the user typed.
        assertEquals("\"milk\"", searchUrl("milk").parameters["q"])
        assertEquals(
            "\"milk:\" AND \"2%\" AND \"(raw)\" AND \"AND\" AND \"\\\"oat\\\"\"",
            searchUrl("milk: 2% * (raw) AND \"oat\"").parameters["q"],
        )
        // A typed backslash is escaped, not dropped.
        assertEquals("\"a\\\\b\"", searchUrl("a\\b").parameters["q"])
        // Weight tokens narrow the product, but must not become mandatory terms.
        assertEquals("\"Nutella\"", searchUrl("Nutella 400 g").parameters["q"])
        assertEquals(
            "\"Optimum\" AND \"Nutrition\" AND \"casein\"",
            searchUrl("Optimum Nutrition casein 2 kg").parameters["q"],
        )
    }

    @Test
    fun `search results come back tagged as search, not barcode`() = runTest {
        assertEquals("search", client(searchHits).search("oats").single().source)
    }

    @Test
    fun `search hits decode the same entities`() = runTest {
        val body = """
            {"hits":[{"code":"0009800800049",
             "product_name":"Tom &quot;Yum&quot; &#39;Oats&#39; &amp; more",
             "brands":["Farm &amp; Field"],
             "nutriments":{"energy-kcal_100g":380}}]}
        """.trimIndent()

        val food = client(body).search("oats").single()

        assertEquals("Tom \"Yum\" 'Oats' & more", food.name)
        assertEquals("Farm & Field", food.brand)
    }

    @Test
    fun `search uses the server page count as the paging stop`() = runTest {
        val body = """
            {"page_count":1,"count":10000,"is_count_exact":false,
             "hits":[{"code":"3017620422003","product_name":"Oats",
              "nutriments":{"energy-kcal_100g":380}}]}
        """.trimIndent()
        val page = client(body).searchPage("oats", limit = 50)

        assertFalse(page.hasMore)
        assertEquals(1, page.pageCount)
    }
}
