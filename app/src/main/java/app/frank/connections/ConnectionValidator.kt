package app.frank.connections

import android.content.Context
import app.frank.R
import app.frank.llm.LlmClient
import app.frank.llm.LlmModel
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.IOException

@Serializable
private data class ModelsResponse(val data: List<ModelEntry> = emptyList())

@Serializable
private data class ModelEntry(
    val id: String,
    @SerialName("context_length") val contextLength: Long? = null,
)

/** Gemini's /models shape: `models` with `models/<id>` names and per-model limits. */
@Serializable
private data class GeminiModelsResponse(val models: List<GeminiModelEntry> = emptyList())

@Serializable
private data class GeminiModelEntry(
    val name: String = "",
    @SerialName("inputTokenLimit") val inputTokenLimit: Long? = null,
    @SerialName("supportedGenerationMethods") val methods: List<String> = emptyList(),
)

private fun ModelEntry.toLlmModel() = LlmModel(
    id = id,
    context = contextLength?.takeIf { it > 0 }?.toInt(),
)

private fun GeminiModelEntry.toLlmModel(): LlmModel? {
    if ("generateContent" !in methods) return null
    val id = name.removePrefix("models/")
    if (id.isBlank()) return null
    return LlmModel(id = id, context = inputTokenLimit?.takeIf { it > 0 }?.toInt())
}

/**
 * Localized error detail for the error UI, mirroring [chipLabel]'s resolve-at-render
 * style: fixed validator messages resolve through string resources, and anything
 * else (server bodies, exception messages) falls back to a generic localized
 * sentence instead of leaking raw English or stack text into the UI. Null for
 * non-error statuses.
 */
fun ConnectionStatus.errorDetail(ctx: Context): String? = when (this) {
    is ConnectionStatus.HttpError -> when (msg) {
        ConnectionValidator.MSG_NO_BASE_URL -> ctx.getString(R.string.status_no_base_url)
        ConnectionValidator.MSG_INVALID_MODELS_RESPONSE -> ctx.getString(R.string.status_invalid_models_response)
        ConnectionValidator.MSG_INVALID_KEY -> ctx.getString(R.string.status_invalid_api_key)
        ConnectionValidator.MSG_NO_MODELS_ENDPOINT -> ctx.getString(R.string.status_no_models_endpoint)
        else -> ctx.getString(R.string.status_request_rejected)
    }

    is ConnectionStatus.NetworkError -> when (msg) {
        ConnectionValidator.MSG_CLEARTEXT_BLOCKED -> ctx.getString(R.string.status_cleartext_blocked)
        ConnectionValidator.MSG_UNREACHABLE -> ctx.getString(R.string.status_unreachable)
        ConnectionValidator.MSG_REQUEST_FAILED -> ctx.getString(R.string.status_request_failed)
        ConnectionValidator.MSG_REFRESH_FAILED -> ctx.getString(R.string.status_refresh_failed)
        else -> ctx.getString(R.string.status_connection_failed)
    }

    else -> null
}

class ConnectionValidator(
    // The shared LlmClient engine, not a second OkHttp instance per validator:
    // one-off clients leaked dispatcher threads and connection pools (the same
    // reason LlmClient shares one). Tests inject a MockEngine here.
    private val http: HttpClient = LlmClient.defaultClient(),
) {
    suspend fun validate(
        kind: ProviderKind,
        baseUrlOverride: String?,
        apiKey: String
    ): ConnectionStatus {
        val base = baseUrlOverride ?: kind.defaultBaseUrl
        ?: return ConnectionStatus.HttpError(0, MSG_NO_BASE_URL)
        val key = apiKey.trim()
        return try {
            val response = when (kind) {
                ProviderKind.GEMINI_COMPAT -> http.get(
                    base.trimEnd('/') + "/models?pageSize=1000"
                ) {
                    // A keyless endpoint (the loopback server case) gets no
                    // auth header at all: strict local servers reject empty
                    // credentials instead of ignoring them.
                    if (key.isNotEmpty()) header("x-goog-api-key", key)
                }

                ProviderKind.ANTHROPIC_COMPAT -> http.get(base.trimEnd('/') + "/models") {
                    if (key.isNotEmpty()) header("x-api-key", key)
                    header("anthropic-version", "2023-06-01")
                }

                else -> http.get(base.trimEnd('/') + "/models") {
                    if (key.isNotEmpty()) header(HttpHeaders.Authorization, "Bearer $key")
                }
            }
            when {
                response.status.isSuccess() -> {
                    val models = when (kind) {
                        ProviderKind.GEMINI_COMPAT ->
                            runCatching {
                                response.body<GeminiModelsResponse>().models
                                    .mapNotNull { it.toLlmModel() }
                            }

                        else ->
                            runCatching {
                                response.body<ModelsResponse>().data.map { it.toLlmModel() }
                            }
                    }.getOrElse {
                        return ConnectionStatus.HttpError(
                            response.status.value,
                            MSG_INVALID_MODELS_RESPONSE
                        )
                    }
                    ConnectionStatus.Connected(models)
                }

                response.status.value in setOf(401, 403) ->
                    ConnectionStatus.HttpError(response.status.value, MSG_INVALID_KEY)

                response.status.value == 404 ->
                    ConnectionStatus.HttpError(404, MSG_NO_MODELS_ENDPOINT)

                else ->
                    ConnectionStatus.HttpError(
                        response.status.value,
                        response.bodyAsText().take(200)
                    )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            // OkHttp wraps the cleartext-blocked IOException (RouteException etc.), so
            // the whole cause chain is searched, not just the outermost message.
            val cleartext = generateSequence(e as Throwable?) { it.cause }
                .any { it.message?.contains("CLEARTEXT") == true }
            if (cleartext) {
                ConnectionStatus.NetworkError(MSG_CLEARTEXT_BLOCKED)
            } else {
                ConnectionStatus.NetworkError(MSG_UNREACHABLE)
            }
        } catch (e: Exception) {
            ConnectionStatus.NetworkError(e.message?.take(200) ?: MSG_REQUEST_FAILED)
        }
    }

    companion object {
        // Fixed messages, mapped to localized text by [errorDetail] at render time.
        // The values are the API surface asserted by tests; dynamic text (server
        // bodies, exception messages) passes through [ConnectionStatus] unchanged.
        const val MSG_NO_BASE_URL = "No base URL"
        const val MSG_INVALID_MODELS_RESPONSE = "invalid /models response"
        const val MSG_INVALID_KEY = "Invalid API key"
        const val MSG_NO_MODELS_ENDPOINT = "No /models endpoint"
        const val MSG_CLEARTEXT_BLOCKED = "cleartext HTTP blocked by network policy; use https://"
        const val MSG_UNREACHABLE = "unreachable"
        const val MSG_REQUEST_FAILED = "request failed"

        /** Emitted by ConnectionRegistry's background refresh, not by [validate]. */
        const val MSG_REFRESH_FAILED = "refresh failed"
    }
}
