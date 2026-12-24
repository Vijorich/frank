package app.frank.nutritionui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.BarcodeLookup
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.ZoneOffset

/**
 * The camera menu's two items after label-photo OCR was removed: barcode scan and
 * estimate by photo. The estimate row is add-only and gated on a coach provider:
 * listed but disabled without one, live with one. The scan's decode -> lookup ->
 * snackbar mapping and the estimate hand-off run on the injected camera bytes, so each
 * branch is asserted on the copy a user sees.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class MealDialogAcquireMenuTest {

    @get:Rule
    val rule = createComposeRule()

    /** A real EAN-13 image, so the decode step runs for real instead of being stubbed. */
    private fun barcodePng(content: String = "3017620422003"): ByteArray {
        val matrix = MultiFormatWriter().encode(content, BarcodeFormat.EAN_13, 400, 200)
        val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        for (x in 0 until matrix.width) {
            for (y in 0 until matrix.height) {
                bitmap.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun repo() = TestRepos.nutrition()

    private fun lookup(engine: MockEngine) =
        BarcodeLookup(client = HttpClient(engine), searchLangs = { "en" })

    private fun openDialog(
        repo: NutritionRepository = repo(),
        lookup: BarcodeLookup = lookup(MockEngine { throw IOException("no network") }),
        bytes: (suspend () -> ByteArray?)? = null,
        onEstimateByPhoto: ((String, String, String) -> Unit)? = null,
        llmProviderReady: Boolean = false,
        onDismiss: () -> Unit = {},
    ) {
        rule.setContent {
            MealDialog(
                repo = repo,
                zone = ZoneOffset.UTC,
                date = "2026-09-10",
                existing = null,
                onDismiss = onDismiss,
                barcodeLookup = lookup,
                cameraPhotoBytes = bytes,
                onEstimateByPhoto = onEstimateByPhoto,
                llmProviderReady = llmProviderReady,
            )
        }
        rule.waitForIdle()
    }

    private fun openAcquireMenu() {
        rule.onNodeWithTag("mealAcquireMenu").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("mealScanBarcode").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitSnackbar(text: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    // --- Estimate by photo: provider gate -------------------------------------

    @Test
    fun `estimate by photo stays listed but disabled while no coach provider is ready`() {
        openDialog(
            onEstimateByPhoto = { _, _, _ -> },
            llmProviderReady = false,
        )
        openAcquireMenu()

        // The barcode action stays live: only the chat-bound path is gated. The
        // estimate row still shows, so the path is discoverable before a provider is
        // configured; it just cannot be fired.
        rule.onNodeWithTag("mealScanBarcode").assertIsEnabled()
        rule.onNodeWithTag("mealEstimateByPhoto").assertExists()
        rule.onNodeWithTag("mealEstimateByPhoto").assertIsNotEnabled()
    }

    @Test
    fun `estimate by photo hands the draft and the photo to the chat and closes`() {
        var draft: String? = null
        var photoUri: String? = null
        var photoPath: String? = null
        var dismissed = false
        openDialog(
            bytes = { ByteArray(16) },
            onEstimateByPhoto = { d, uri, path ->
                draft = d
                photoUri = uri
                photoPath = path
            },
            llmProviderReady = true,
            onDismiss = { dismissed = true },
        )
        openAcquireMenu()

        rule.onNodeWithTag("mealEstimateByPhoto").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { dismissed }

        assertEquals(
            "Estimate the nutrition of this meal from the photo and log it",
            draft,
        )
        assertTrue("no photo uri", photoUri?.isNotBlank() == true)
        assertTrue("no photo temp path", photoPath?.isNotBlank() == true)
        // The estimation flow supersedes the dialog: the hand-off closes it.
        assertTrue(dismissed)
    }

    @Test
    fun `estimate by photo stays hidden on an edit dialog`() {
        val repo = repo()
        val meal = repo.logMeal(
            NutritionRepository.MealFields(
                description = "Porridge", mealType = "breakfast", calories = 300.0,
                proteinG = null, carbsG = null, fatG = null, fiberG = null, sugarG = null,
                caffeineMg = null, notes = null,
            ),
            "2026-09-10T08:00:00Z", "k1",
        ).meal
        rule.setContent {
            MealDialog(
                repo = repo,
                zone = ZoneOffset.UTC,
                date = "2026-09-10",
                existing = meal,
                onDismiss = {},
                onEstimateByPhoto = { _, _, _ -> },
                llmProviderReady = true,
            )
        }
        rule.waitForIdle()
        openAcquireMenu()

        rule.onNodeWithTag("mealEstimateByPhoto").assertDoesNotExist()
        // Label-photo OCR is gone from both dialogs.
        rule.onNodeWithText("From label photo").assertDoesNotExist()
    }

    // --- Barcode scan: the typed lookup mapping -------------------------------

    @Test
    fun `a rate-limited barcode lookup says the limit was reached`() {
        openDialog(
            lookup = lookup(MockEngine { respond(content = "", status = HttpStatusCode.TooManyRequests) }),
            bytes = { barcodePng() },
        )
        openAcquireMenu()
        rule.onNodeWithTag("mealScanBarcode").performClick()

        awaitSnackbar("Open Food Facts rate limit reached. Try again in a minute.")
        // A limit is not a miss: the "not found" copy would send the user hunting.
        rule.onNodeWithText("Product not found in Open Food Facts. Search by name or enter it manually.")
            .assertDoesNotExist()
    }

    @Test
    fun `a successful barcode scan opens the portion dialog`() {
        val body = """
            {"code":"3017620422003","status":"success","product":{
             "product_name":"Nutella","brands":"Ferrero","serving_size":"15 g",
             "serving_quantity":15,"serving_quantity_unit":"g",
             "nutriments":{"energy-kcal_serving":80,"proteins_serving":1,
              "carbohydrates_serving":8.5,"fat_serving":4.6,
              "energy-kcal_100g":539,"proteins_100g":6.3,
              "carbohydrates_100g":57.5,"fat_100g":30.9}}}
        """.trimIndent()
        openDialog(
            lookup = lookup(
                MockEngine {
                    respond(
                        content = body,
                        headers = headersOf(
                            HttpHeaders.ContentType,
                            ContentType.Application.Json.toString(),
                        ),
                    )
                },
            ),
            bytes = { barcodePng() },
        )
        openAcquireMenu()
        rule.onNodeWithTag("mealScanBarcode").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("portionDialog").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `a scanned energy drink saves its caffeine into the meal and item`() {
        val repo = repo()
        val body = """
            {"code":"9002490100070","status":"success","product":{
             "product_name":"Energy drink","brands":"Red Bull",
             "serving_size":"250 ml","serving_quantity":250,"serving_quantity_unit":"ml",
             "nutriments":{"energy-kcal_100g":45,"proteins_100g":0,
              "carbohydrates_100g":11,"fat_100g":0,
              "caffeine_100g":0.032,"caffeine_unit":"g"}}}
        """.trimIndent()
        openDialog(
            repo = repo,
            lookup = lookup(
                MockEngine {
                    respond(
                        content = body,
                        headers = headersOf(
                            HttpHeaders.ContentType,
                            ContentType.Application.Json.toString(),
                        ),
                    )
                },
            ),
            bytes = { barcodePng("9002490100070") },
        )
        openAcquireMenu()
        rule.onNodeWithTag("mealScanBarcode").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("portionDialog").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("portionCaffeine").assertTextContains("32", substring = true)
        rule.onNodeWithTag("portionAdd").performClick()
        rule.onNodeWithTag("dirtySaveBar").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { repo.meals.value.size == 1 }
        val meal = repo.meals.value.single()
        assertEquals(32.0, meal.caffeineMg!!, 0.001)
        assertEquals(32.0, repo.mealItemsFor(meal.id).single().caffeineMg!!, 0.001)
    }

    @Test
    fun `a scanned product added as two portions saves two separate rows`() {
        val repo = repo()
        val body = """
            {"code":"9002490100070","status":"success","product":{
             "product_name":"Energy drink","brands":"Red Bull",
             "serving_size":"250 ml","serving_quantity":250,"serving_quantity_unit":"ml",
             "nutriments":{"energy-kcal_100g":45,"proteins_100g":0,
              "carbohydrates_100g":11,"fat_100g":0,
              "caffeine_100g":0.032,"caffeine_unit":"g"}}}
        """.trimIndent()
        openDialog(
            repo = repo,
            lookup = lookup(
                MockEngine {
                    respond(
                        content = body,
                        headers = headersOf(
                            HttpHeaders.ContentType,
                            ContentType.Application.Json.toString(),
                        ),
                    )
                },
            ),
            bytes = { barcodePng("9002490100070") },
        )
        openAcquireMenu()
        rule.onNodeWithTag("mealScanBarcode").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("portionDialog").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("portionCountPlus").performClick()
        rule.onNodeWithTag("portionTotalGrams").assertTextContains("200 g", substring = true)
        rule.onNodeWithTag("portionKcal").assertTextContains("90 kcal", substring = true)
        rule.onNodeWithTag("portionAdd").performClick()
        rule.onNodeWithTag("dirtySaveBar").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { repo.meals.value.size == 1 }
        val meal = repo.meals.value.single()
        val items = repo.mealItemsFor(meal.id)
        assertEquals(2, items.size)
        for (item in items) {
            assertEquals(100.0, item.grams!!, 0.0)
            assertEquals(45.0, item.calories!!, 0.0)
            assertEquals(32.0, item.caffeineMg!!, 0.001)
        }
        assertEquals(64.0, meal.caffeineMg!!, 0.001)
        assertEquals("Energy drink · Red Bull ×2", meal.description)
    }

    @Test
    fun `a server error reads as a temporary outage, not a bad connection`() {
        openDialog(
            lookup = lookup(MockEngine { respond(content = "", status = HttpStatusCode.InternalServerError) }),
            bytes = { barcodePng() },
        )
        openAcquireMenu()
        rule.onNodeWithTag("mealScanBarcode").performClick()

        awaitSnackbar("Open Food Facts is temporarily unavailable. Try again later.")
    }

    @Test
    fun `an offline barcode lookup gets the reach-failure copy`() {
        openDialog(
            lookup = lookup(MockEngine { throw IOException("no network") }),
            bytes = { barcodePng() },
        )
        openAcquireMenu()
        rule.onNodeWithTag("mealScanBarcode").performClick()

        awaitSnackbar("Couldn't reach Open Food Facts. Check the connection or enter it manually.")
    }

    @Test
    fun `a genuine miss says the product is not in Open Food Facts`() {
        openDialog(
            lookup = lookup(MockEngine { respond(content = "", status = HttpStatusCode.NotFound) }),
            bytes = { barcodePng() },
        )
        openAcquireMenu()
        rule.onNodeWithTag("mealScanBarcode").performClick()

        awaitSnackbar("Product not found in Open Food Facts. Search by name or enter it manually.")
    }

    @Test
    fun `an unreadable photo reports the failed scan and logs nothing`() {
        val repo = repo()
        openDialog(
            repo = repo,
            bytes = { ByteArray(16) { 0 } },
        )
        openAcquireMenu()
        rule.onNodeWithTag("mealScanBarcode").performClick()

        awaitSnackbar("Couldn't read a barcode. Try again.")
        assertTrue(repo.meals.value.isEmpty())
    }

    // --- Surviving search path (re-homed from the removed OCR suite) ----------

    @Test
    fun `product search opens as the full-screen surface and back returns to the editor`() {
        openDialog()

        rule.onNodeWithTag("mealSearchProducts").performClick()
        rule.onNodeWithTag("foodSearchField").performTextInput("Oats")
        // The removed manual-create button used to prefill the description from the
        // query; going back now leaves the typed text behind in the search surface.
        rule.onNodeWithTag("foodSearchManual").assertDoesNotExist()

        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchField").fetchSemanticsNodes().isEmpty()
        }
        rule.onNodeWithTag("mealDescription").assertExists()
        rule.onNodeWithText("Oats").assertDoesNotExist()
    }

    @Test
    fun `the anchored search field keeps the M3 field height and opens focused`() {
        openDialog()
        rule.onNodeWithTag("mealSearchProducts").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("foodSearchField").fetchSemanticsNodes().isNotEmpty()
        }
        // The expanded field takes its height from the collapsed anchor's bounds;
        // a 48dp trigger anchor shrank it below InputFieldHeight and clipped the
        // field's text (the placeholder lost its bottom edge).
        val field = rule.onNodeWithTag("foodSearchField").fetchSemanticsNode().boundsInRoot
        assertEquals(
            "the anchored search field must keep the 56dp M3 field height",
            SearchBarDefaults.InputFieldHeight.value,
            field.height,
            0.5f,
        )
        rule.onNodeWithTag("foodSearchField").assertIsFocused()
    }
}
