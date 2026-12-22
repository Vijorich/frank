package app.frank.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed class ModelRef {

    @Serializable
    @SerialName("cloud")
    data class Cloud(val connId: String, val modelId: String) : ModelRef()
}
