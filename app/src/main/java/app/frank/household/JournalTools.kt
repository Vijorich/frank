package app.frank.household

import app.frank.tools.ToolSchemas
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The session journal readers: what this run of the app changed and how to undo
 * the newest step. The journal is deliberately never persisted ([ChangeOp]), so
 * both tools describe an empty journal after a restart.
 */
class JournalTools(private val repo: HouseholdRepository) {

    val tools: List<HouseholdTool> = listOf(GetRecentChanges(), UndoRecentChange())

    private fun describe(op: ChangeOp): String = when (op) {
        is ChangeOp.AddItem -> "Added «${op.productName}» to the Shopping list"
        is ChangeOp.UpdateItemQuantity -> "Changed «${op.productName}» on the Shopping list to " +
            qtyText(op.newQuantity, op.newUnit)

        is ChangeOp.PurchaseItem -> "Marked «${op.productName}» as Purchased"
        is ChangeOp.ReturnItem -> "Returned «${op.productName}» to the Shopping list"
        is ChangeOp.RemoveItem -> "Removed «${op.productName}» from the Shopping list"
        is ChangeOp.MergeProducts -> "Merged the product «${op.source.name}» into «${op.targetName}»"
        is ChangeOp.AddRecipe -> "Saved the recipe «${op.recipe.title}»"
        is ChangeOp.UpdateRecipe -> "Edited the recipe «${op.after.title}»"
        is ChangeOp.RemoveRecipe -> "Deleted the recipe «${op.recipe.title}»"
        is ChangeOp.SetPlanSlot -> {
            val after = op.after
            when {
                after.isCompleted && op.before?.isCompleted != true ->
                    "Closed ${after.date} ${after.slot.mealType} («${op.title}») as completed"

                op.before == null ->
                    "Planned ${after.date} ${after.slot.mealType} as «${op.title}»"

                else -> "Re-planned ${after.date} ${after.slot.mealType} as «${op.title}»"
            }
        }

        is ChangeOp.ClearPlanSlot -> "Cleared ${op.slot.date} ${op.slot.slot.mealType} («${op.title}»)"
    }

    private inner class GetRecentChanges : HouseholdTool {
        override val name = "get_recent_changes"
        override val def = def(
            "get_recent_changes",
            "Read the changes made in this app session, newest first, each with what changed, when and the " +
                "recorded reason. The journal is session-scoped: it lives only in the running app and is never " +
                "saved, so it is empty after a restart. Use undo_recent_change to roll back the newest entry.",
            ToolSchemas.obj(
                "limit" to ToolSchemas.int(
                    "How many recent entries to read (default $DEFAULT_LIMIT, max $MAX_LIMIT)",
                    1,
                    MAX_LIMIT,
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val limit = args["limit"]?.jsonPrimitive?.intOrNull ?: DEFAULT_LIMIT
            if (limit !in 1..MAX_LIMIT) {
                throw IllegalArgumentException("limit out of range (1..$MAX_LIMIT): $limit")
            }
            val entries = repo.journal.value.takeLast(limit).asReversed()
            if (entries.isEmpty()) {
                return HouseholdToolResult(
                    "No changes in this app session. The change journal is session-scoped, so it is empty after " +
                        "a restart.",
                )
            }
            val lines = entries.mapIndexed { index, entry ->
                val who = if (entry.actor == HouseholdActor.COACH) "coach" else "you"
                val reason = entry.reason?.takeIf { it.isNotBlank() } ?: "no reason recorded"
                "${index + 1}. ${describe(entry.op)} · ${entry.createdAtIso} · by $who · reason: $reason"
            }
            return HouseholdToolResult(
                "Recent changes (${entries.size}, newest first; the journal is session-scoped):\n" +
                    lines.joinToString("\n"),
            )
        }
    }

    private inner class UndoRecentChange : HouseholdTool {
        override val name = "undo_recent_change"
        override val def = def(
            "undo_recent_change",
            "Undo the most recent change in this app session, restoring exactly what that journal entry changed. " +
                "The journal is session-scoped: it exists only in the running app and is never saved, so after a " +
                "restart there is nothing to undo. Use get_recent_changes first to see what would be undone.",
            ToolSchemas.obj(),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val last = repo.journal.value.lastOrNull()
                ?: return HouseholdToolResult(
                    "Nothing to undo: the change journal is empty (it is session-scoped and never survives a " +
                        "restart).",
                )
            val what = describe(last.op)
            val result = repo.rollbackRange(last.seq - 1, last.seq)
            return when (result) {
                is HouseholdRepository.RollbackResult.RolledBack ->
                    HouseholdToolResult("Undid: $what.")

                HouseholdRepository.RollbackResult.BeyondWindow ->
                    throw IllegalArgumentException(
                        "That change is no longer in the journal: it was already undone or replaced. Call " +
                            "get_recent_changes to see the current entries.",
                    )

                is HouseholdRepository.RollbackResult.Failed ->
                    throw IllegalArgumentException(
                        "Undoing «$what» failed while saving; nothing changed. Retry, or undo it from the app.",
                    )
            }
        }
    }

    companion object {
        private const val DEFAULT_LIMIT = 20
        private const val MAX_LIMIT = 100
    }
}
