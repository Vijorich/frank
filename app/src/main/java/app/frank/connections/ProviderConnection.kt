package app.frank.connections

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class ProviderConnection(
    val id: String = UUID.randomUUID().toString(),
    val kind: ProviderKind,
    val displayName: String,
    val baseUrlOverride: String? = null,
    val modelId: String? = null,
    val hiddenModels: Set<String> = emptySet(),
    val favoriteModels: Set<String> = emptySet(),
) {
    val baseUrl: String? get() = baseUrlOverride ?: kind.defaultBaseUrl
}