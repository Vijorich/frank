package app.frank.personas

import androidx.room3.Entity
import kotlinx.serialization.Serializable

/** Fallback avatar when a persona carries no emoji; shared by the seed and the editor. */
const val DEFAULT_EMOJI = "🥗"

@Serializable
@Entity(tableName = "personas", primaryKeys = ["id"])
data class Persona(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val emoji: String = DEFAULT_EMOJI,
    val systemPrompt: String,
    val isDefault: Boolean = false,
)