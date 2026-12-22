package app.frank.tools

import app.frank.llm.ToolDef
import kotlinx.serialization.json.JsonObject

/** The common shape of a tool result: text plus optional widget/structured payload. */
data class ToolResult(
    val text: String,
    val widgetUri: String? = null,
    val structuredContent: JsonObject? = null,
)

/** One callable tool exposed to the model. */
interface Tool {
    val name: String
    val def: ToolDef
    suspend fun execute(args: JsonObject): ToolResult
}

class LocalToolRegistry<out T : Tool>(private val tools: List<T>) {
    private val byName: Map<String, T> = tools.associateBy { it.name }

    fun toolFor(name: String): T? = byName[name]

    fun defs(): List<ToolDef> = tools.map { it.def }

    fun handles(name: String): Boolean = byName.containsKey(name)
}
