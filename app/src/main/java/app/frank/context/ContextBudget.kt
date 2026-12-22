package app.frank.context

import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.models.ModelRef

fun budgetFor(
    current: ModelRef?,
    connections: List<Pair<ProviderConnection, ConnectionStatus>>,
): Int? = when (current) {
    null -> null
    is ModelRef.Cloud -> {
        val status = connections.firstOrNull { it.first.id == current.connId }?.second
        if (status is ConnectionStatus.Connected) {
            status.models.firstOrNull { it.id == current.modelId }?.context
        } else {
            null
        }
    }
}
