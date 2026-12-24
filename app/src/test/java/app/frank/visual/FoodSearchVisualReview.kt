package app.frank.visual

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.frank.nutrition.BarcodeLookup
import app.frank.nutritionui.FoodSearchScreen
import app.frank.settings.ThemeMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Visual review for the product-search rows: the compact one-line supporting
 * text (energy plus the macro ladder), the 56dp packshot crop and the sheen the
 * tapped row carries while its record is fetched. Opt-in like the rest of the
 * pack (see [VisualReviewGate]); the PNGs land in `app/build/visual-review/`.
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class FoodSearchVisualReview {

    @get:Rule
    val rule = createComposeRule()

    /** Names crafted so the headline has to share its line with a brand, a long
     *  English packshot row and a per-serving row that must name its basis. Two
     *  rows carry an image URL so the plate geometry (56dp, small corner) shows; the
     *  URL is one the allowlist rejects, so the pack never opens a socket and the
     *  PNGs stay reproducible on a machine with no network. */
    private val hits = """
        {"code":"30000000001","product_name":"Crunchy oat flakes","brands":["Myllyn Paras"],
         "image_front_small_url":"https://plate.invalid/1.jpg",
         "nutriments":{"energy-kcal_100g":380,"proteins_100g":13,
          "carbohydrates_100g":60,"fat_100g":7}},
        {"code":"30000000002","product_name":"Greek yogurt","brands":["Fage"],
         "serving_quantity":30,"serving_quantity_unit":"g",
         "image_front_small_url":"https://plate.invalid/2.jpg",
         "nutriments":{"energy-kcal_serving":120,"proteins_serving":9,
          "carbohydrates_serving":5.5,"fat_serving":3.5}},
        {"code":"30000000003","product_name":"Dark chocolate 85%","brands":["Lindt"],
         "nutriments":{"energy-kcal_100g":592,"proteins_100g":9.5,
          "carbohydrates_100g":22,"fat_100g":46}},
        {"code":"30000000004","product_name":"Sparkling water with lemon","brands":["Perrier"],
         "nutriments":{"energy-kcal_100g":1,"carbohydrates_100g":0}},
        {"code":"30000000005","product_name":"Olive oil","brands":[],
         "nutriments":{"energy-kcal_100g":884,"proteins_100g":0,
          "carbohydrates_100g":0,"fat_100g":100}}
    """

    private fun setSearch(
        mode: ThemeMode = ThemeMode.LIGHT,
        holdEnrich: CompletableDeferred<Unit>? = null,
    ) {
        val engine = MockEngine { request ->
            val held = holdEnrich
            if (held != null && request.url.encodedPath.contains("product")) {
                held.await()
                respond(content = "", status = HttpStatusCode.NotFound)
            } else {
                respond(
                    content = """{"hits":[$hits]}""",
                    headers = headersOf(
                        HttpHeaders.ContentType,
                        ContentType.Application.Json.toString(),
                    ),
                )
            }
        }
        val lookup = BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })
        rule.setContent {
            ReviewChrome(mode = mode) {
                FoodSearchScreen(onDismiss = {}, onPick = { _, _, _ -> }, lookup = lookup)
            }
        }
        rule.onNodeWithTag("foodSearchField").performTextInput("oats")
        rule.onNodeWithTag("foodSearchSubmit").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchResult-30000000005")
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `result rows`() {
        setSearch()
        rule.snap("food_search_rows")
    }

    @Test
    fun `result rows dark`() {
        setSearch(mode = ThemeMode.DARK)
        rule.snap("food_search_rows_dark")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp")
    fun `phone window`() {
        // The window the compact line has to fit: the headline keeps the brand and
        // the supporting line keeps energy, protein and a per-serving basis.
        setSearch()
        rule.snap("food_search_rows_360")
    }

    @Test
    @Config(sdk = [34], qualifiers = "ru-rRU-w360dp-h640dp")
    fun `phone window russian`() {
        // Russian is the longer of the two locales' copy; the same line has to fit.
        setSearch()
        rule.snap("food_search_rows_360_ru")
    }

    @Test
    fun `row opening`() {
        // The enrich request is held open: the tapped row stays at full contrast with
        // no indicator, no glyph and no reserved slot at its end, while the rest of
        // the list is disabled. (The sheen's band sits off-screen at the pass start,
        // which is where the harness freezes an infinite animation, so a capture
        // cannot show the sweep itself.)
        val gate = CompletableDeferred<Unit>()
        setSearch(mode = ThemeMode.DARK, holdEnrich = gate)
        rule.onNodeWithTag("foodSearchResult-30000000002").performClick()
        rule.waitForIdle()
        rule.snap("food_search_row_opening")
        gate.complete(Unit)
    }

    @Test
    fun `row opening light`() {
        val gate = CompletableDeferred<Unit>()
        setSearch(mode = ThemeMode.LIGHT, holdEnrich = gate)
        rule.onNodeWithTag("foodSearchResult-30000000002").performClick()
        rule.waitForIdle()
        rule.snap("food_search_row_opening_light")
        gate.complete(Unit)
    }
}
