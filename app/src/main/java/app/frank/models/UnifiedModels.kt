package app.frank.models

import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection

data class UnifiedModel(
    val ref: ModelRef,
    val key: String,
    val label: String,
    val providerName: String?,
    val favorite: Boolean,
    val selected: Boolean,
)

enum class ModelFilter { ALL, FAVORITES }

fun filterModels(models: List<UnifiedModel>, filter: ModelFilter): List<UnifiedModel> =
    when (filter) {
        ModelFilter.ALL -> models
        ModelFilter.FAVORITES -> models.filter { it.favorite }
    }

fun filterModelsByQuery(models: List<UnifiedModel>, query: String): List<UnifiedModel> {
    val needle = query.trim()
    if (needle.isEmpty()) return models
    return models.filter { model ->
        model.label.contains(needle, ignoreCase = true) ||
            model.providerName?.contains(needle, ignoreCase = true) == true
    }
}

fun hasAnyFavorite(models: List<UnifiedModel>): Boolean = models.any { it.favorite }

fun fallbackFilter(filter: ModelFilter, anyFavorite: Boolean): ModelFilter =
    if (filter == ModelFilter.FAVORITES && !anyFavorite) ModelFilter.ALL else filter

fun buildUnifiedModels(
    connections: List<Pair<ProviderConnection, ConnectionStatus>>,
    current: ModelRef?,
): List<UnifiedModel> {
    val out = mutableListOf<UnifiedModel>()

    connections.forEach { (conn, status) ->
        if (status !is ConnectionStatus.Connected) return@forEach
        status.models.filterNot { it.id in conn.hiddenModels }.forEach { model ->
            val ref = ModelRef.Cloud(conn.id, model.id)
            out += UnifiedModel(
                ref = ref,
                key = "cloud/${conn.id}/${model.id}",
                label = model.id,
                providerName = conn.displayName,
                favorite = model.id in conn.favoriteModels,
                selected = current == ref,
            )
        }
    }

    val selected = out.firstOrNull { it.selected }
    return if (selected != null) listOf(selected) + out.filterNot { it.selected } else out
}
