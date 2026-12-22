package app.frank.nutritionui

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf

/** One loggable Search-a-licious hit (per-100 g values, no serving). */
internal fun searchHitsBody() = """
    {"hits":[{"code":"3017620422003","product_name":"Oats","brands":["Farm"],
     "nutriments":{"energy-kcal_100g":380,"proteins_100g":13,
      "carbohydrates_100g":67,"fat_100g":7}}]}
""".trimIndent()

/** One search page: [codes] as hits plus the raw total the endpoint reports. */
internal fun pageBody(codes: List<String>, count: Int? = null): String {
    val hits = codes.joinToString(",") { code ->
        """{"code":"$code","product_name":"Oats $code","brands":["Farm"],
            "nutriments":{"energy-kcal_100g":380}}"""
    }
    val countField = count?.let { "\"count\":$it," } ?: ""
    return """{$countField"hits":[$hits]}"""
}

internal fun jsonHeaders() =
    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
