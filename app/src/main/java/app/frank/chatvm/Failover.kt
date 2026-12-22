package app.frank.chatvm

import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.models.ModelRef

/** One one-tap failover target: a Connected provider other than the selected one,
 *  with the model its retry would run on. The ACTION is always an explicit user
 *  tap on the turn-error row ("Continue on <provider>") — there is no automatic
 *  routing, so cost and privacy stay transparent. */
data class FailoverChoice(
    val connId: String,
    val providerName: String,
    val modelId: String,
)

/** Derived from state the chat screen already holds — no vault reads: the key is
 *  resolved by [ToolRound.resolveReadyBackend] when the retry actually dispatches. */
fun failoverChoices(
    current: ModelRef?,
    connections: List<Pair<ProviderConnection, ConnectionStatus>>,
): List<FailoverChoice> = connections.mapNotNull { (conn, status) ->
    if (status !is ConnectionStatus.Connected) return@mapNotNull null
    if (current is ModelRef.Cloud && conn.id == current.connId) return@mapNotNull null
    val modelId = conn.favoriteModels.firstOrNull()
        ?: conn.modelId
        ?: status.models.firstOrNull()?.id
    modelId?.let { FailoverChoice(conn.id, conn.displayName, it) }
}
