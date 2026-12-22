package app.frank.household

import app.frank.chatvm.ToolResultData
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.nutrition.WidgetsDisplayPort
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * A household repository over a throwaway store plus the JSON argument shorthands
 * the shopping tool tests share.
 */
abstract class HouseholdShoppingHarness {

    protected val widgetsOff: WidgetsDisplayPort = object : WidgetsDisplayPort {
        override fun isEnabled(): Boolean = false
        override fun setEnabled(on: Boolean) = Unit
    }

    protected fun repo(): HouseholdRepository {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        return HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
    }

    protected suspend fun run(
        exec: HouseholdToolExecutor,
        name: String,
        args: JsonObject
    ): ToolResultData =
        exec.execute(ToolCall(id = "t1", function = FunctionCall(name, args.toString())))

    protected fun items(vararg entries: JsonObject): JsonArray =
        buildJsonArray { entries.forEach { add(it) } }

    protected fun item(name: String, quantity: Double? = null, unit: String? = null) = buildJsonObject {
        put("name", name)
        quantity?.let { put("quantity", it) }
        unit?.let { put("unit", it) }
    }

    protected fun ids(vararg values: String): JsonArray =
        buildJsonArray {
            values.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
        }
}
