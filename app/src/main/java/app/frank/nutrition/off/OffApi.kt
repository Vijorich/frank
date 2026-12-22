package app.frank.nutrition.off

import app.frank.BuildConfig
import app.frank.tools.lenientChild
import app.frank.tools.lenientText
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * The one HTTP boundary for Open Food Facts. Keeps the endpoint names, the
 * User-Agent OFF asks for, retries, Retry-After handling and the client-side
 * quota in one place so the UI, the scanner and the LLM tools cannot drift.
 */
internal class OffApi(
    private val client: HttpClient,
    private val rateLimiter: OffRateLimiter = OffRateLimiter(),
) {

    /** The one OFF failure type: the coach tools, the search surface and the
     *  scanner's snackbar all classify this, so the five causes and their
     *  user-visible messages exist once. */
    sealed class Failure(message: String) : Exception(message) {
        class RateLimited(val retryAfterSeconds: Int?) : Failure(
            "Open Food Facts rate-limited this device" +
                (retryAfterSeconds?.let { " (retry in ${it}s)" } ?: "") +
                ". Do not retry right away; fall back to estimation.",
        )

        class Timeout : Failure(
            "Open Food Facts request timed out - the network is slow or unreachable. Fall back to estimation.",
        )

        class Offline : Failure(
            "Couldn't reach Open Food Facts (network error). Fall back to estimation.",
        )

        class Http(val code: Int) : Failure(
            "Open Food Facts request failed with HTTP $code. Fall back to estimation.",
        )

        class Malformed : Failure(
            "Open Food Facts returned a response this app couldn't read (malformed or unexpected JSON). Fall back to estimation.",
        )
    }

    /** A 404/failure-status lookup is `null`; everything else is an object or a typed failure. */
    suspend fun product(barcode: String, fields: String): JsonObject? {
        val response = request(
            "$PRODUCT_ENDPOINT/$barcode?fields=${fields.encodeURLParameter()}",
            OffRateLimiter.Kind.PRODUCT,
        )
        if (response.status == HttpStatusCode.NotFound) return null
        if (response.status.value !in 200..299) throw Failure.Http(response.status.value)
        val body = parse(response.body)
        if (body.lenientText("status") == "failure") return null
        return body.lenientChild("product") ?: throw Failure.Malformed()
    }

    suspend fun search(
        query: String,
        langs: String,
        page: Int,
        pageSize: Int,
        fields: String,
    ): JsonObject {
        val url = "$SEARCH_ENDPOINT?q=${query.encodeURLParameter()}" +
            "&langs=${langs.encodeURLParameter()}" +
            "&page_size=$pageSize&page=$page" +
            "&boost_phrase=true" +
            "&fields=${fields.encodeURLParameter()}"
        val response = request(url, OffRateLimiter.Kind.SEARCH)
        if (response.status.value !in 200..299) throw Failure.Http(response.status.value)
        return parse(response.body)
    }

    private suspend fun request(url: String, kind: OffRateLimiter.Kind): Response {
        var retriedServerError = false
        while (true) {
            try {
                rateLimiter.acquire(kind)
            } catch (e: OffRateLimiter.TooLong) {
                throw Failure.RateLimited(((e.retryAfterMs + 999) / 1000).toInt())
            }
            val response = try {
                client.get(url) {
                    headers {
                        append("User-Agent", USER_AGENT)
                        append("Accept", "application/json")
                    }
                }
            } catch (e: HttpRequestTimeoutException) {
                throw Failure.Timeout()
            } catch (e: SocketTimeoutException) {
                throw Failure.Timeout()
            } catch (e: IOException) {
                throw Failure.Offline()
            }

            if (response.status == HttpStatusCode.TooManyRequests) {
                val seconds = retryAfterSeconds(response) ?: 60
                rateLimiter.penalize(seconds)
                throw Failure.RateLimited(seconds)
            }
            if (response.status.value in 500..599 && !retriedServerError) {
                // OFF can return a transient 503 under global load. One short retry
                // is enough; a long retry loop would look like abuse.
                retriedServerError = true
                response.bodyAsText()
                delay(250)
                continue
            }
            return Response(response.status, response.bodyAsText())
        }
    }

    private fun retryAfterSeconds(response: HttpResponse): Int? =
        response.headers[HttpHeaders.RetryAfter]?.trim()?.toIntOrNull()

    private fun parse(raw: String): JsonObject =
        runCatching { Json.parseToJsonElement(raw) as? JsonObject }
            .getOrNull() ?: throw Failure.Malformed()

    private data class Response(val status: HttpStatusCode, val body: String)

    companion object {
        private const val PRODUCT_ENDPOINT = "https://world.openfoodfacts.org/api/v3/product"
        private const val SEARCH_ENDPOINT = "https://search.openfoodfacts.org/search"

        /** OFF asks for `AppName/Version (contact)`; the repo URL is the contact. */
        private val USER_AGENT =
            "Frank/" + BuildConfig.VERSION_NAME + " (https://github.com/Vijorich/frank)"
    }
}
