package app.frank.nutrition

import app.frank.nutrition.off.OffRateLimiter
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import io.ktor.http.headersOf
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay

/**
 * Shared construction and payload helpers for the [BarcodeLookup] suites: the
 * mock-engine client, the product payload shapes, the request counters and the
 * search URL probe. Keeping them here lets the product, search, ranking,
 * failure and cache suites stay one concern each.
 */
internal fun client(
    body: String,
    status: HttpStatusCode = HttpStatusCode.OK,
    capture: MutableList<String> = mutableListOf(),
    langs: () -> String = { "en" },
): BarcodeLookup {
    val engine = MockEngine { request ->
        capture.add("${request.method} ${request.url}")
        capture.add("UA=${request.headers[HttpHeaders.UserAgent]}")
        respond(
            body,
            status,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        )
    }
    // A fixed `langs` keeps these plain-JVM tests off the app-locale resolver,
    // whose answer follows the machine's default locale.
    return BarcodeLookup(
        HttpClient(engine) { expectSuccess = false },
        searchLangs = langs,
        rateLimiter = OffRateLimiter.Unlimited,
        language = { "en" },
    )
}

/**
 * A v3 product body whose nutrients carry BOTH per-serving and per-100 g values,
 * so a test can tell which basis the lookup chose.
 */
internal fun servingBody(
    servingSize: String,
    servingQuantity: String? = null,
) = """
    {
      "code": "0748927024237",
      "status": "success",
      "product": {
        "product_name": "100% Casein",
        "brands": "Optimum Nutrition",
        "serving_size": "$servingSize",
        ${if (servingQuantity != null) "\"serving_quantity\": $servingQuantity," else ""}
        "nutriments": {
          "energy-kcal_serving": 120,
          "energy-kcal_100g": 352.9,
          "proteins_serving": 24,
          "proteins_100g": 70.6,
          "sodium_serving": 0.085,
          "sodium_100g": 0.25
        }
      }
    }
""".trimIndent()

internal fun productBody(name: String = "Product") =
    """{"status":"success","product":{"product_name":"$name","nutriments":{"energy-kcal_100g":42}}}"""

internal fun notFoundBody() =
    """{"status":"failure","result":{"id":"product_not_found"}}"""

internal fun countingEngine(
    requests: AtomicInteger,
    body: String = productBody(),
    status: HttpStatusCode = HttpStatusCode.OK,
    responseDelayMs: Long = 0,
) = MockEngine { request ->
    requests.incrementAndGet()
    if (responseDelayMs > 0) delay(responseDelayMs)
    respond(
        body,
        status,
        headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    )
}

internal fun lookupOf(
    engine: MockEngine,
    cacheFile: File? = null,
    now: () -> Long = System::currentTimeMillis,
    langs: () -> String = { "en" },
) =
    BarcodeLookup(
        HttpClient(engine) { expectSuccess = false },
        cacheFile,
        now,
        langs,
        rateLimiter = OffRateLimiter.Unlimited,
        language = { "en" },
    )

internal fun tempCacheFile(): File =
    File(System.getProperty("java.io.tmpdir"), "barcode-test-${System.nanoTime()}/cache.json")

/** One minimally valid search hit, so a test can count requests instead of parsing. */
internal val searchHits = """
    {"hits":[{"code":"3017620422003","product_name":"Oats","brands":["Farm"],
     "nutriments":{"energy-kcal_100g":380,"proteins_100g":13}}]}
""".trimIndent()

/** Runs one search and returns its URL, decoded (so `q`/`langs` are compared raw). */
internal suspend fun searchUrl(
    query: String,
    langs: String = "en",
    limit: Int = 10,
): io.ktor.http.Url {
    var url: io.ktor.http.Url? = null
    val engine = MockEngine { request ->
        url = request.url
        respond(
            searchHits,
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
        )
    }
    BarcodeLookup(
        HttpClient(engine) { expectSuccess = false },
        searchLangs = { langs },
        rateLimiter = OffRateLimiter.Unlimited,
        language = { "en" },
    ).search(query, limit = limit)
    return url!!
}

/** One minimally valid search hit for a page's body. */
internal fun pageHit(code: String) = """
    {"code":"$code","product_name":"Oats $code",
     "nutriments":{"energy-kcal_100g":380}}
""".trimIndent()
