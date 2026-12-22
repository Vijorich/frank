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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Product lookup: barcode normalization, the v3 request, per-serving vs
 * per-100 g mapping, derived nutrients, entity decoding and the LLM summary.
 * Search behaviour lives in [BarcodeLookupSearchTest], ranking in
 * [FoodSearchRankingTest], transport failures in [BarcodeLookupFailureTest] and
 * caching in [BarcodeLookupCacheTest].
 */
class BarcodeLookupProductTest {

    @Test
    fun `normalizeBarcode keeps leading zero and strips formatting`() {
        assertEquals("0748927024234", normalizeBarcode("0 748927 024234"))
        assertEquals("0748927024234", normalizeBarcode("0748927024234"))
        assertEquals("748927024234", normalizeBarcode("748927024234"))
        assertNull(normalizeBarcode("abc"))
        assertNull(normalizeBarcode("123"))
        assertNull(normalizeBarcode(null))
    }

    @Test
    fun `lookup calls the v3 product endpoint with a compliant User-Agent`() = runTest {
        val capture = mutableListOf<String>()
        client(
            """{"status":"success","product":{}}""",
            HttpStatusCode.OK,
            capture
        ).lookup("0748927024234")

        val request = capture.first { it.startsWith("GET ") }
        assertTrue(
            request,
            request.startsWith("GET https://world.openfoodfacts.org/api/v3/product/0748927024234")
        )
        assertTrue(request, request.contains("fields=code%2Cproduct_name"))

        val ua = capture.first { it.startsWith("UA=") }.removePrefix("UA=")
        assertTrue(ua, ua.matches(Regex("Frank/\\d+\\.\\d+\\.\\d+ .*")))
    }

    @Test
    fun `lookup parses numeric nutriments into serving values`() = runTest {
        val body = """
            {
              "code": "0748927024237",
              "status": "success",
              "result": { "id": "product_found", "name": "Product found" },
              "product": {
                "product_name": "100% Casein",
                "brands": "Optimum Nutrition",
                "serving_size": "1 scoop (34 g)",
                "serving_quantity": 34,
                "serving_quantity_unit": "g",
                "nutriments": {
                  "energy-kcal_serving": 120,
                  "energy-kcal_100g": 352.941176470588,
                  "proteins_serving": 24,
                  "proteins_100g": 70.5882352941177,
                  "carbohydrates_serving": 4,
                  "carbohydrates_100g": 11.7647058823529,
                  "fat_serving": 1,
                  "fat_100g": 2.94117647058824,
                  "fiber_serving": 1,
                  "fiber_100g": 2.94117647058824,
                  "sugars_serving": 1,
                  "sugars_100g": 2.94117647058824
                }
              }
            }
        """.trimIndent()

        val food = client(body).lookup("0748927024237")

        assertNotNull(food)
        assertEquals("100% Casein", food!!.name)
        assertEquals("Optimum Nutrition", food.brand)
        assertEquals("1 scoop (34 g)", food.serving)
        // Per-serving values are expressed per serving, not per 100 g.
        assertEquals(34.0, food.basisGrams, 0.0001)
        assertEquals(120.0, food.calories!!, 0.0001)
        assertEquals(24.0, food.proteinG!!, 0.0001)
        assertEquals(4.0, food.carbsG!!, 0.0001)
        assertEquals(1.0, food.fatG!!, 0.0001)
        assertEquals(1.0, food.fiberG!!, 0.0001)
        assertEquals(1.0, food.sugarG!!, 0.0001)
        assertEquals("0748927024237", food.barcode)
    }

    @Test
    fun `lookup falls back to per-100g when there is no serving`() = runTest {
        val body = """
            {
              "code": "0748927024235",
              "status": "success",
              "product": {
                "product_name": "Whole Milk",
                "brands": "",
                "nutriments": {
                  "energy-kcal_100g": 42,
                  "proteins_100g": 3.4,
                  "carbohydrates_100g": 5,
                  "fat_100g": 1,
                  "fiber_100g": 0
                }
              }
            }
        """.trimIndent()

        val food = client(body).lookup("0748927024235")

        assertNotNull(food)
        assertEquals("Whole Milk", food!!.name)
        assertEquals("100 g", food.serving)
        assertEquals(42.0, food.calories!!, 0.0001)
        assertEquals(3.4, food.proteinG!!, 0.0001)
        assertEquals(5.0, food.carbsG!!, 0.0001)
        assertEquals(1.0, food.fatG!!, 0.0001)
        assertNull(food.sugarG)
    }

    @Test
    fun `lookup sets basisGrams from the numeric serving_quantity`() = runTest {
        val food = client(servingBody("1 scoop (34 g)", servingQuantity = "34"))
            .lookup("0748927024237")

        assertNotNull(food)
        assertEquals(34.0, food!!.basisGrams, 0.0001)
        assertEquals("1 scoop (34 g)", food.serving)
        assertEquals(120.0, food.calories!!, 0.0001)
        assertEquals(85.0, food.sodiumMg!!, 0.001)
    }

    @Test
    fun `lookup parses the serving weight out of the serving_size label`() = runTest {
        // No numeric serving_quantity: the weight has to come from the human label.
        listOf(
            "34 g" to 34.0,
            "(34 g)" to 34.0,
            "34g" to 34.0,
            "1 scoop (34.5 g)" to 34.5,
        ).forEach { (label, expectedGrams) ->
            val food = client(servingBody(label)).lookup("0748927024237")
            assertNotNull("serving_size=$label", food)
            assertEquals("serving_size=$label", expectedGrams, food!!.basisGrams, 0.0001)
            // Serving values were chosen, so the label must stay the human one.
            assertEquals("serving_size=$label", label, food.serving)
            assertEquals("serving_size=$label", 120.0, food.calories!!, 0.0001)
        }
    }

    @Test
    fun `lookup falls back to per-100g when the serving weight is unparseable`() = runTest {
        val food = client(servingBody("1 scoop")).lookup("0748927024237")

        assertNotNull(food)
        // Serving values were offered but no weight could be read: use the 100 g fields.
        assertEquals(100.0, food!!.basisGrams, 0.0001)
        assertEquals("100 g", food.serving)
        assertEquals(352.9, food.calories!!, 0.0001)
        assertEquals(70.6, food.proteinG!!, 0.0001)
        assertEquals(250.0, food.sodiumMg!!, 0.001)
    }

    @Test
    fun `brands parse from a comma string and from a JSON array`() = runTest {
        val commaBody = """
            {"status":"success","product":{"product_name":"Spread","brands":"Ferrero, Nutella",
             "nutriments":{"energy-kcal_100g":539}}}
        """.trimIndent()
        assertEquals("Ferrero", client(commaBody).lookup("3017620422003")?.brand)

        val arrayBody = """
            {"status":"success","product":{"product_name":"Spread","brands":["Ferrero","Nutella"],
             "nutriments":{"energy-kcal_100g":539}}}
        """.trimIndent()
        assertEquals("Ferrero", client(arrayBody).lookup("3017620422003")?.brand)

        // Search used to accept only an array; a comma string must work there too.
        val searchBody = """
            {"hits":[{"code":"3017620422003","product_name":"Spread","brands":"Ferrero, Nutella",
             "nutriments":{"energy-kcal_100g":539}}]}
        """.trimIndent()
        assertEquals("Ferrero", client(searchBody).search("spread").single().brand)
    }

    @Test
    fun `lookup treats nutriment-less stub as a miss`() = runTest {
        val body = """
            {"code":"0748927024236","status":"success","product":{"product_name":"Unknown","nutriments":{}}}
        """.trimIndent()
        assertNull(client(body).lookup("0748927024236"))
    }

    @Test
    fun `lookup converts Open Food Facts sodium grams into milligrams`() = runTest {
        // The v3 API serves sodium in GRAMS (sodium_100g 0.0428 == 42.8 mg/100 g).
        val body = """
            {"code":"3017620422003","status":"success","product":{"product_name":"Spread",
             "nutriments":{"energy-kcal_100g":539,"sodium_100g":0.0428,"salt_100g":0.107}}}
        """.trimIndent()
        val food = client(body).lookup("3017620422003")
        assertNotNull(food)
        assertEquals(42.8, food!!.sodiumMg!!, 0.001)
    }

    @Test
    fun `lookup derives calories from kJ and sodium from salt`() = runTest {
        val body = """
            {"code":"000000000114","status":"success","product":{"product_name":"Chocolate",
             "nutriments":{"energy-kj_100g":2415,"salt_100g":0.61,"proteins_100g":7.1,
              "carbohydrates_100g":30,"fat_100g":44}}}
        """.trimIndent()
        val food = client(body).lookup("000000000114")

        assertNotNull(food)
        assertEquals(577.2, food!!.calories!!, 0.1)
        assertEquals(244.0, food.sodiumMg!!, 0.1)
        assertEquals(0.61, food.saltG!!, 0.0001)
    }

    @Test
    fun `lookup reads caffeine in milligrams and keeps fiber and sugar`() = runTest {
        val body = """
            {"code":"000000000115","status":"success","product":{"product_name":"Energy drink",
             "nutriments":{"energy-kcal_100g":42,"caffeine_100g":32,"caffeine_unit":"mg",
              "fiber_100g":0,"sugars_100g":10.5,"sodium_100g":0.04}}}
        """.trimIndent()
        val food = client(body).lookup("000000000115")

        assertNotNull(food)
        assertEquals(32.0, food!!.caffeineMg!!, 0.0001)
        assertEquals(0.0, food.fiberG!!, 0.0001)
        assertEquals(10.5, food.sugarG!!, 0.0001)
        assertEquals(40.0, food.sodiumMg!!, 0.0001)
    }

    @Test
    fun `lookup converts gram caffeine and tolerates a missing unit`() = runTest {
        // Live Red Bull data carries caffeine_100g=0.032 with caffeine_unit="g".
        val gramsBody = """
            {"code":"9002490100070","status":"success","product":{"product_name":"Energy drink",
             "nutriments":{"energy-kcal_100g":45,"caffeine_100g":0.032,"caffeine_unit":"g"}}}
        """.trimIndent()
        assertEquals(32.0, client(gramsBody).lookup("9002490100070")!!.caffeineMg!!, 0.0001)

        // Some entries omit the unit; a sub-1 value is grams, not milligrams.
        val noUnit = """
            {"code":"9002490100070","status":"success","product":{"product_name":"Energy drink",
             "nutriments":{"energy-kcal_100g":45,"caffeine_100g":0.032}}}
        """.trimIndent()
        assertEquals(32.0, client(noUnit).lookup("9002490100070")!!.caffeineMg!!, 0.0001)
    }

    @Test
    fun `a multi-pack serving quantity yields the whole serving weight`() = runTest {
        val food = client(servingBody("2 x 30 g", servingQuantity = "\"2 x 30 g\""))
            .lookup("0748927024237")

        assertNotNull(food)
        assertEquals(60.0, food!!.basisGrams, 0.0001)
        assertEquals(120.0, food.calories!!, 0.0001)
    }

    @Test
    fun `barcode name follows the user language with a base fallback`() = runTest {
        val body = """
            {"status":"success","product":{"product_name":"Milk","product_name_ru":"Молоко",
             "nutriments":{"energy-kcal_100g":42}}}
        """.trimIndent()
        val engine = MockEngine { request ->
            respond(
                body,
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val ru = BarcodeLookup(
            HttpClient(engine) { expectSuccess = false },
            searchLangs = { "ru,en" },
            rateLimiter = OffRateLimiter.Unlimited,
            language = { "ru" },
        )

        assertEquals("Молоко", ru.lookup("12345678")?.name)
    }

    @Test
    fun `formatFoodResult prints whole calories without a decimal`() {
        val food = FoodResult(
            name = "100% Casein",
            brand = "Optimum Nutrition",
            serving = "1 scoop (34 g)",
            calories = 120.0,
            proteinG = 24.0,
            carbsG = 4.0,
            fatG = 1.0,
            fiberG = 1.0,
            sugarG = 1.0,
            sodiumMg = 85.0,
            basisGrams = 34.0,
            barcode = "0748927024234",
        )
        val text = formatFoodResult(food)
        assertEquals(
            "100% Casein (Optimum Nutrition)\n" +
                "Basis: per serving (1 scoop (34 g))\n" +
                "Calories: 120 kcal · Protein: 24 g · Carbs: 4 g · Fat: 1 g\n" +
                "Fiber: 1 g · Sugar (total): 1 g · Sodium: 85 mg\n" +
                "Community data may be incomplete; allergens are a hint, not a safety guarantee.\n" +
                "Source: Open Food Facts (ODbL, barcode 0748927024234)",
            text,
        )
    }

    @Test
    fun `formatFoodResult flags missing sodium as missing data not zero`() {
        val food = FoodResult(
            name = "Casein",
            brand = null,
            serving = "100 g",
            calories = 120.0,
            proteinG = 24.0,
            carbsG = 4.0,
            fatG = 1.0,
            fiberG = null,
            sugarG = null,
            barcode = "0748927024234",
        )
        val text = formatFoodResult(food)
        assertTrue(text.contains("Sodium: n/a"))
        assertTrue(text.contains("Open Food Facts has no fiber or sugar or sodium figure"))
    }

    @Test
    fun `search strips the language prefix off a taxonomy brand`() = runTest {
        val body = """
            {"hits":[{"code":"3017620422003","product_name":"Sausage","brands":["xx:Irmen"],
             "nutriments":{"energy-kcal_100g":300}}]}
        """.trimIndent()
        assertEquals("Irmen", client(body).search("sausage").single().brand)

        // The v3 comma-string shape goes through the same cleanup.
        val v3 = """
            {"status":"success","product":{"product_name":"Sausage","brands":"xx:Irmen, Other",
             "nutriments":{"energy-kcal_100g":300}}}
        """.trimIndent()
        assertEquals("Irmen", client(v3).lookup("3017620422003")?.brand)
    }

    @Test
    fun `lookup decodes the HTML entities OFF stores in a product name and brand`() = runTest {
        // OFF keeps free-text fields HTML-escaped, so the live name reads
        // `Monarch &quot;Латте&quot; ...`; the app renders plain text.
        val body = """
            {"status":"success","product":{
              "product_name":"Monarch &quot;Латте&quot; &amp; co &#39;x&#x27;",
              "brands":"Monarch &amp; Sons",
              "nutriments":{"energy-kcal_100g":42}}}
        """.trimIndent()

        val food = client(body).lookup("12345678")

        assertNotNull(food)
        assertEquals("Monarch \"Латте\" & co 'x'", food!!.name)
        assertEquals("Monarch & Sons", food.brand)
        // The LLM-facing summary is formatted from these same fields.
        assertTrue(formatFoodResult(food), formatFoodResult(food).startsWith("Monarch \"Латте\""))
    }

    @Test
    fun `a serving_size label with an escaped quote decodes and keeps its weight`() = runTest {
        val food = client(servingBody("1 &quot;пак&quot; (34 g)"))
            .lookup("0748927024237")

        assertNotNull(food)
        assertEquals("1 \"пак\" (34 g)", food!!.serving)
        // The label still yields the serving weight, so the per-serving values win.
        assertEquals(34.0, food.basisGrams, 0.0001)
        assertEquals(120.0, food.calories!!, 0.0001)
    }

    @Test
    fun `entities the app does not know pass through unchanged`() = runTest {
        val body = """
            {"status":"success","product":{"product_name":"Caf&eacute; &unknown; &amp; A & B&nbsp;ok",
             "nutriments":{"energy-kcal_100g":42}}}
        """.trimIndent()

        // `&eacute;` is not in OFF data (it stores UTF-8), `&unknown;` is not a real
        // entity, the bare `&` has no terminator, and `&nbsp;` is a non-breaking space.
        assertEquals(
            "Caf&eacute; &unknown; & A & B\u00A0ok",
            client(body).lookup("12345678")?.name,
        )
    }

    @Test
    fun `one decode pass is correct for a doubly escaped value`() = runTest {
        // `&amp;quot;` is a literal ampersand followed by the text "quot;" escaped one
        // level: the product's own name contains the characters `&quot;`, so a single
        // pass - which yields them - is what the data means.
        val body = """
            {"status":"success","product":{"product_name":"&amp;quot;Latte&amp;quot;",
             "nutriments":{"energy-kcal_100g":42}}}
        """.trimIndent()

        assertEquals("&quot;Latte&quot;", client(body).lookup("12345678")?.name)
    }

    @Test
    fun `the taxonomy prefix strip runs before entities are decoded`() = runTest {
        val body = """
            {"hits":[{"code":"3017620422003","product_name":"Sausage","brands":["xx:Irmen &amp; Sons"],
             "nutriments":{"energy-kcal_100g":300}}]}
        """.trimIndent()
        assertEquals("Irmen & Sons", client(body).search("sausage").single().brand)

        // Order matters only for an entity-built prefix, and the documented order
        // leaves it alone: the strip sees the raw text, so this is not a brand prefix.
        val encodedPrefix = """
            {"hits":[{"code":"3017620422003","product_name":"Sausage","brands":["&#120;&#120;:Irmen"],
             "nutriments":{"energy-kcal_100g":300}}]}
        """.trimIndent()
        assertEquals("xx:Irmen", client(encodedPrefix).search("sausage").single().brand)
    }

    @Test
    fun `the aggregated nutrient set fills a product whose flat per-100 values are empty`() =
        runTest {
            val body = """
                {"status":"success","product":{"product_name":"Sparse label",
                 "nutrition":{"aggregated_set":{"per":"100g","nutrients":{
                   "energy-kcal":{"value":250,"unit":"kcal"},
                   "proteins":{"value":12,"unit":"g"},
                   "sodium":{"value":400,"unit":"mg"},
                   "saturated-fat":{"value":1.2,"unit":"g","modifier":"<"}}}}}}
            """.trimIndent()
            val food = client(body).lookup("12345678")

            assertNotNull(food)
            assertEquals(250.0, food!!.calories!!, 0.0001)
            assertEquals(12.0, food.proteinG!!, 0.0001)
            assertEquals(400.0, food.sodiumMg!!, 0.0001)
            assertEquals(1.2, food.saturatedFatG!!, 0.0001)
            assertEquals("<", food.modifierOf(FoodAmount.SATURATED_FAT))
        }


    @Test
    fun `label modifiers survive into the UI and the LLM summary`() = runTest {
        val body = """
            {"status":"success","product":{"product_name":"Spread",
             "nutriments":{"energy-kcal_100g":100,"sodium_100g":0.05,"sodium_modifier":"~",
              "added-sugars_100g":3.2,"added-sugars_modifier":"<",
              "saturated-fat_100g":1.0,"saturated-fat_modifier":"~"}}}
        """.trimIndent()
        val food = client(body).lookup("12345678")

        assertNotNull(food)
        assertEquals("~", food!!.modifierOf(FoodAmount.SODIUM))
        assertEquals("<", food.modifierOf(FoodAmount.ADDED_SUGAR))
        val text = formatFoodResult(food)
        assertTrue(text, text.contains("Sodium: ≈50 mg"))
        assertTrue(text, text.contains("Added sugar: <3.2 g"))
        assertTrue(text, text.contains("Sat fat: ≈1 g"))
    }
}
