package app.frank.connections

import android.content.Context
import app.frank.R
import app.frank.llm.LlmModel

sealed interface ConnectionStatus {
    data object Disconnected : ConnectionStatus
    data object Validating : ConnectionStatus
    data class Connected(val models: List<LlmModel>) : ConnectionStatus {
        val modelIds: List<String> get() = models.map { it.id }
    }

    data class HttpError(val code: Int, val msg: String) : ConnectionStatus
    data class NetworkError(val msg: String) : ConnectionStatus
}

fun ConnectionStatus.chipLabel(ctx: Context): String = when (this) {
    is ConnectionStatus.Disconnected -> ctx.getString(R.string.status_disconnected)
    is ConnectionStatus.Validating -> ctx.getString(R.string.status_validating)
    is ConnectionStatus.Connected -> ctx.getString(R.string.status_connected)
    is ConnectionStatus.HttpError -> ctx.getString(R.string.status_http, code)
    is ConnectionStatus.NetworkError -> ctx.getString(R.string.status_network_error)
}
