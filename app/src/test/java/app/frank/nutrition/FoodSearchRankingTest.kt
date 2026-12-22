package app.frank.nutrition

import app.frank.nutrition.off.FoodSearchRanker
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Ranking and row collapsing: the local reranker over the server pool and the
 * collapse rule that keeps one printed row per distinct set of figures.
 */
class FoodSearchRankingTest {

    @Test
    fun `search reranks an exact popular name above a raw relevance hit`() = runTest {
        val body = """
            {"hits":[
              {"code":"000000000024","product_name":"Croccante con pistacchi e miele",
               "brands":["xx:nutella"],"nutriments":{"energy-kcal_100g":500},"_score":12.0},
              {"code":"80177173","product_name":"Nutella","brands":["xx:ferrero"],
               "nutriments":{"energy-kcal_100g":539},"unique_scans_n":918,"_score":1.0},
              {"code":"3017620422003","product_name":"Nutella","brands":["xx:ferrero"],
               "nutriments":{"energy-kcal_100g":539},"unique_scans_n":838,"_score":1.0}
            ]}
        """.trimIndent()
        val results = client(body).search("nutella", limit = 3)

        assertEquals("80177173", results.first().barcode)
    }

    @Test
    fun `search keeps one row per printed row, not one per OFF record`() = runTest {
        // `q=nutella` in the live endpoint: four records that all render
        // "Nutella · Ferrero / 539 kcal · P 6.3 · C 57.5 · F 30.9" because they
        // differ only by the package size the row does not show. The third record
        // prints other macros, so it stays a row of its own.
        val body = """
            {"hits":[
              {"code":"1111111111111","product_name":"Nutella","brands":["xx:ferrero"],
               "product_quantity":400,"product_quantity_unit":"g","unique_scans_n":900,
               "nutriments":{"energy-kcal_100g":539,"proteins_100g":6.3,
                 "carbohydrates_100g":57.5,"fat_100g":30.9},"_score":1.0},
              {"code":"2222222222222","product_name":"Nutella","brands":["xx:ferrero"],
               "product_quantity":825,"product_quantity_unit":"g","unique_scans_n":300,
               "nutriments":{"energy-kcal_100g":539,"proteins_100g":6.3,
                 "carbohydrates_100g":57.5,"fat_100g":30.9},"_score":1.0},
              {"code":"3333333333333","product_name":"Nutella","brands":["xx:ferrero"],
               "product_quantity":630,"product_quantity_unit":"g","unique_scans_n":200,
               "nutriments":{"energy-kcal_100g":539,"proteins_100g":6,
                 "carbohydrates_100g":57.3,"fat_100g":30.7},"_score":1.0}
            ]}
        """.trimIndent()

        val results = client(body).search("nutella", limit = 10)

        // The top-ranked 400 g record wins the collapsed pair.
        assertEquals(listOf("1111111111111", "3333333333333"), results.map { it.barcode })
    }

    @Test
    fun `search keeps the package-size variants for a caller that prints them`() = runTest {
        // The coach's search_food prints the package size, the remaining nutrients,
        // the allergens and the barcode, so records the screen merges are still
        // different variants there.
        val body = """
            {"hits":[
              {"code":"1111111111111","product_name":"Nutella","brands":["xx:ferrero"],
               "product_quantity":400,"product_quantity_unit":"g","unique_scans_n":900,
               "nutriments":{"energy-kcal_100g":539,"proteins_100g":6.3,
                 "carbohydrates_100g":57.5,"fat_100g":30.9},"_score":1.0},
              {"code":"2222222222222","product_name":"Nutella","brands":["xx:ferrero"],
               "product_quantity":825,"product_quantity_unit":"g","unique_scans_n":300,
               "nutriments":{"energy-kcal_100g":539,"proteins_100g":6.3,
                 "carbohydrates_100g":57.5,"fat_100g":30.9},"_score":1.0}
            ]}
        """.trimIndent()

        val results = client(body).search("nutella", limit = 10, collapseIdenticalRows = false)

        assertEquals(listOf("1111111111111", "2222222222222"), results.map { it.barcode })
    }

    @Test
    fun `collapse keeps figures printed the same and rows that print a basis apart`() {
        fun food(barcode: String, kcal: Double, basis: Double = 100.0) = FoodResult(
            name = "Nutella",
            brand = "Ferrero",
            serving = null,
            calories = kcal,
            proteinG = 6.3,
            carbsG = 57.5,
            fatG = 30.9,
            fiberG = null,
            sugarG = null,
            basisGrams = basis,
            barcode = barcode,
        )

        // 539.0 and 539.04 both print "539 kcal", so they are one row.
        assertEquals(
            listOf("1"),
            FoodSearchRanker.collapseIdentical(listOf(food("1", 539.0), food("2", 539.04)))
                .map { it.barcode },
        )
        // A 30 g basis folds "/30 g" into the energy token: a different row.
        assertEquals(
            listOf("1", "3"),
            FoodSearchRanker
                .collapseIdentical(listOf(food("1", 539.0), food("3", 539.0, basis = 30.0)))
                .map { it.barcode },
        )
    }
}
