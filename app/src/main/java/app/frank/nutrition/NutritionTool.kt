package app.frank.nutrition

import app.frank.tools.LocalToolRegistry
import app.frank.tools.Tool
import app.frank.tools.ToolResult
import kotlinx.serialization.json.JsonObject

interface NutritionTool : Tool {
    override suspend fun execute(args: JsonObject): NutritionToolResult
}

typealias NutritionToolResult = ToolResult

typealias NutritionToolRegistry = LocalToolRegistry<NutritionTool>
