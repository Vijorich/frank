package app.frank.nutrition

import app.frank.tools.ToolSchemas
import app.frank.tools.requireStr
import app.frank.tools.str
import kotlinx.serialization.json.JsonObject

class MemoryTools(repo: NutritionRepository, widgets: WidgetsDisplayPort) :
    NutritionToolGroup(repo, widgets) {

    val tools: List<NutritionTool> = listOf(
        RememberFact(), UpdateFact(), ForgetFact(), ListMemories(),
    )


    private inner class RememberFact : NutritionTool {
        override val name = "remember_fact"
        override val def = def(
            "remember_fact",
            "Store one fact about the user in the coach's memory as a short self-contained sentence under " +
                "500 characters. Returns the new entry's id; when the same fact is already stored it returns " +
                "the existing entry's id instead and changes nothing.",
            ToolSchemas.obj(
                "fact" to ToolSchemas.str("The fact to remember, a short self-contained sentence."),
                required = listOf("fact")
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val saved = repo.addMemory(requireStr(args, "fact"))
            val text =
                if (saved.duplicated) "Already remembered (id: " + saved.entry.id + "), nothing changed."
                else "Remembered (id: " + saved.entry.id + "): " + saved.entry.text
            return NutritionToolResult(text)
        }
    }

    private inner class UpdateFact : NutritionTool {
        override val name = "update_fact"
        override val def = def(
            "update_fact",
            "Replace the text of an existing memory entry without changing its id. Pass the id from the " +
                "coach-memory block of your system prompt (a short bracketed prefix is enough when unambiguous) " +
                "or from list_memories, and the full replacement text, one self-contained sentence under 500 " +
                "characters.",
            ToolSchemas.obj(
                "id" to ToolSchemas.str("Memory entry id (short prefixes shown in the memory block are accepted)"),
                "fact" to ToolSchemas.str("The full replacement text."),
                required = listOf("id", "fact"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val id = requireStr(args, "id")
            val entry =
                repo.resolveMemoryId(id) ?: throw IllegalArgumentException(repo.memoryNotFound(id))
            val updated = repo.updateMemoryText(entry.id, requireStr(args, "fact"))
            // Resolution succeeded, so a null here means the entry vanished
            // mid-flight — "not found" would point at the caller's id.
                ?: throw IllegalArgumentException(
                    "Memory entry disappeared before the update could be applied (id: " + entry.id + "); re-run list_memories.",
                )
            val text = if (updated.duplicated) {
                "Not updated: another memory already says that (id: " + updated.entry.id + ")."
            } else "Updated (id: " + updated.entry.id + "): " + updated.entry.text
            return NutritionToolResult(text)
        }
    }

    private inner class ForgetFact : NutritionTool {
        override val name = "forget_fact"
        override val def = def(
            "forget_fact",
            "Remove a memory entry by ID. Pass the bracketed short id from the coach-memory block of your " +
                "system prompt (a full id from list_memories also works). DESTRUCTIVE: ask the user first; the " +
                "call is refused without their confirmation.",
            ToolSchemas.obj(
                "id" to ToolSchemas.str("Memory entry id"),
                "confirm" to ToolSchemas.CONFIRM_DESC,
                required = listOf("id"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val id = requireStr(args, "id")
            requireConfirmed(args, "Forgetting memory entry $id")
            val entry =
                repo.resolveMemoryId(id) ?: throw IllegalArgumentException(repo.memoryNotFound(id))
            if (!repo.deleteMemory(entry.id)) {
                // The entry disappeared between the resolve snapshot and the write
                // (the same race update_fact guards against): say so, don't claim a
                // no-op delete succeeded.
                throw IllegalArgumentException(
                    "Memory entry disappeared before it could be forgotten (id: " + entry.id + "); re-run list_memories.",
                )
            }
            return NutritionToolResult("Forgotten (id: " + entry.id + ").")
        }
    }

    private inner class ListMemories : NutritionTool {
        override val name = "list_memories"
        override val def = def(
            "list_memories",
            "List the stored memory entries with their ids. Pass query to only list entries whose text " +
                "contains it (case-insensitive).",
            ToolSchemas.obj(
                "query" to ToolSchemas.str(
                    "Optional text to match against the entry text (case-insensitive substring). Omit to list every entry.",
                ),
            )
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val list = repo.memory.value
            val query = args.str("query")?.trim()?.takeIf { it.isNotBlank() }
            if (list.isEmpty()) return NutritionToolResult("The coach has no stored memories about the user yet.")
            val matched = if (query == null) list else list.filter { it.text.contains(query, ignoreCase = true) }
            if (matched.isEmpty()) {
                return NutritionToolResult("No stored memories match \"" + query + "\".")
            }
            return NutritionToolResult(matched.joinToString("\n") { m -> "- [" + m.id + "] " + m.text })
        }
    }
}
