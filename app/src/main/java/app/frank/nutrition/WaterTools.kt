package app.frank.nutrition

import app.frank.chatwidgets.BundledWidgetUris
import app.frank.tools.NullPolicy
import app.frank.tools.ToolSchemas
import app.frank.tools.arg
import app.frank.tools.i
import app.frank.tools.requireStr
import app.frank.tools.resolve
import app.frank.tools.str
import app.frank.tools.strictStringOrNull
import app.frank.widgetpayload.toStructuredContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class WaterTools(repo: NutritionRepository, widgets: WidgetsDisplayPort) :
    NutritionToolGroup(repo, widgets) {

    private companion object {
        /** The refusal every water tool throws while tracking is off. The
         *  registry is built once per process, so the tools stay advertised —
         *  but every call names the way out, and the model can relay it. */
        const val TRACKING_OFF =
            "Water tracking is turned off for this user. Do not log, edit or delete water: " +
                "ask whether they want to turn water tracking on, and if they agree call " +
                "set_water_tracking with enabled=true (existing water entries are kept and " +
                "reappear once tracking is on)."
    }

    /** Execute-time gate for every water tool: the model's tool list is fixed
     *  per process, so a mid-session toggle takes effect on the next call. */
    private fun requireWaterTracking() {
        if (!repo.settings.value.waterTrackingEnabled) throw IllegalArgumentException(TRACKING_OFF)
    }

    val tools: List<NutritionTool> = listOf(
        LogWater(), UpdateWater(), DeleteWater(),
    )


    private inner class LogWater : NutritionTool {
        override val name = "log_water"
        override val def = def(
            "log_water",
            "Log one or more hydration entries in millilitres in a single call: several drinks confirmed " +
                "together go in ONE call, never one call per drink. Maximum 50 entries per call. Atomic: if any " +
                "entry fails validation nothing is written and the error names the failing index; fix that entry " +
                "and re-send the whole array (identical retries are idempotent). The result renders the nutrition " +
                "hero card for the last affected day, whose water row shows the running total against the goal, so " +
                "a brief reply is enough.",
            ToolSchemas.obj(
                "entries" to entriesSchema(),
                required = listOf("entries"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            requireWaterTracking()
            val rows = args["entries"] as? JsonArray
                ?: throw IllegalArgumentException("Missing required field: entries")
            if (rows.isEmpty() || rows.size > 50) {
                throw IllegalArgumentException("entries must carry 1 to 50 entries")
            }

            data class Parsed(val amountMl: Int, val iso: String, val idempotencyKey: String)

            val tzNotes = LinkedHashSet<String>()
            val parsed = rows.mapIndexed { idx, el ->
                val row = el as? JsonObject
                    ?: throw IllegalArgumentException("entries[$idx] must be an object")
                try {
                    val amount = row.i("amount_ml")
                        ?: throw IllegalArgumentException("Missing required field: amount_ml")
                    if (amount !in 1..100_000) {
                        throw IllegalArgumentException("amount_ml out of range (1..100000): $amount")
                    }
                    val (iso, tzNote) = resolveLoggedAt(row.str("logged_at"))
                    if (tzNote.isNotBlank()) tzNotes += tzNote
                    Parsed(amount, iso, row.str("idempotency_key") ?: "")
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException("entries[$idx]: " + (e.message ?: "invalid entry"))
                }
            }

            // Same position-scoped retry keys as log_meals: two genuinely identical
            // drinks in one batch are separate entries, while a replayed batch
            // (same rows, same positions) dedupes and a lone first entry keeps the
            // plain content key so it still dedupes against one-tap water surfaces.
            val logged = parsed.mapIndexed { idx, p ->
                val key = p.idempotencyKey.ifBlank {
                    val base = NutritionRepository.autoWaterKey(p.amountMl, p.iso)
                    if (idx == 0) base else "$base#$idx"
                }
                repo.logWater(p.amountMl, p.iso, key)
            }

            val fresh = logged.count { !it.deduplicated }
            val dupes = logged.size - fresh
            val header = buildString {
                append("Logged ").append(fresh).append(if (fresh == 1) " water entry" else " water entries")
                if (dupes > 0) append(", ").append(dupes)
                    .append(" already logged (idempotent retry)")
                append(":")
            }
            val body = logged.joinToString("\n") { l ->
                "- " + l.entry.amountMl + " ml at " + l.entry.loggedAtIso + " [id: " + l.entry.id + "]"
            }
            val lastDate = logged.mapNotNull { dayKeyOrNull(it.entry.loggedAtIso, zone()) }.lastOrNull()
            val goalLine = lastDate?.let { date ->
                val goal = repo.goals.value.dailyWaterMl
                if (goal != null && goal > 0) {
                    val total = repo.waterOn(date).sumOf { it.amountMl }
                    val whenText = if (date == todayInTz(zone())) "today" else "on $date"
                    "\n\n" + total + " / " + goal + " ml " + whenText
                } else ""
            } ?: ""
            return NutritionToolResult(
                text = header + "\n" + body + goalLine + tzNotes.joinToString(""),
                // The card describes one day at a time: a multi-date batch reports
                // the last affected date, like log_meals.
                widgetUri = lastDate?.let { widget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI) },
                structuredContent = lastDate?.let { HeroCard.payloadFor(repo, it).toStructuredContent() },
            )
        }
    }

    private inner class UpdateWater : NutritionTool {
        override val name = "update_water"
        override val def = def(
            "update_water",
            "Correct an existing water entry: its amount and/or timestamp. Pass only the fields to " +
                "change; omitted fields keep their value and a null logged_at keeps the stored timestamp.",
            ToolSchemas.obj(
                "id" to ToolSchemas.str("The water entry id"),
                "amount_ml" to ToolSchemas.int(
                    "The corrected amount in millilitres (1 cup = 240 ml, 1 glass = 250 ml).",
                    1,
                    100_000,
                ),
                "logged_at" to ToolSchemas.str(ToolSchemas.LOGGED_AT_DESC),
                required = listOf("id"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            requireWaterTracking()
            val id = requireStr(args, "id")
            val amount = if (args.containsKey("amount_ml")) {
                args.i("amount_ml") ?: throw IllegalArgumentException("amount_ml must be a number")
            } else {
                null
            }
            if (amount != null && amount !in 1..100_000) {
                throw IllegalArgumentException("amount_ml out of range (1..100000): $amount")
            }
            // Three-way semantics like update_meal/update_weight/update_measurement: an
            // absent or explicitly null logged_at keeps the stored timestamp — only a
            // real value re-stamps it, never a silent "now".
            val (iso, tzNote) = args.arg("logged_at") { resolveLoggedAt(it.strictStringOrNull()) }
                .resolve(NullPolicy.KEEP, null to "")
            if (amount == null && iso == null) {
                throw IllegalArgumentException("Nothing to update: pass amount_ml and/or logged_at")
            }
            val updated = repo.updateWater(id, amount, iso)
                ?: throw IllegalArgumentException("Water entry not found: $id")
            // The card describes the day the entry now belongs to: a timestamp
            // correction can move the row across a day boundary.
            val cardDate = dayKeyOrNull(updated.loggedAtIso, zone())
            return NutritionToolResult(
                text = "Water updated: ${updated.amountMl} ml at ${updated.loggedAtIso} [id: ${updated.id}].$tzNote",
                widgetUri = cardDate?.let { widget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI) },
                structuredContent = cardDate?.let { HeroCard.payloadFor(repo, it).toStructuredContent() },
            )
        }
    }

    private inner class DeleteWater : NutritionTool {
        override val name = "delete_water"
        override val def = def(
            "delete_water",
            "Delete a water log entry by ID: permanent, with no undo. DESTRUCTIVE: ask the user first; the " +
                "call is refused without their confirmation.",
            ToolSchemas.obj(
                "id" to ToolSchemas.str("The water entry id"),
                "confirm" to ToolSchemas.CONFIRM_DESC,
                required = listOf("id"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            requireWaterTracking()
            val id = requireStr(args, "id")
            requireConfirmed(args, "Deleting water entry $id")
            // Capture the day before the row is gone: the card can only describe a
            // day the store still knows about.
            val cardDate = repo.water.value.firstOrNull { it.id == id }
                ?.let { dayKeyOrNull(it.loggedAtIso, zone()) }
            if (!repo.deleteWater(id)) throw IllegalArgumentException("Water entry not found: $id")
            return NutritionToolResult(
                text = "Water entry deleted (id: $id).",
                widgetUri = cardDate?.let { widget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI) },
                structuredContent = cardDate?.let { HeroCard.payloadFor(repo, it).toStructuredContent() },
            )
        }
    }

    private fun entriesSchema(): JsonObject = JsonObject(
        ToolSchemas.arr(
            "The hydration entries, in the order the user listed them. 1 to 50 per call.",
            ToolSchemas.obj(
                "amount_ml" to ToolSchemas.int(
                    "Amount in millilitres (1 cup = 240 ml, 1 glass = 250 ml, 1 L = 1000 ml, 1 fl oz = 30 ml).",
                    1,
                    100_000,
                ),
                "logged_at" to ToolSchemas.str(ToolSchemas.LOGGED_AT_DESC),
                "idempotency_key" to ToolSchemas.str(ToolSchemas.IDEMPOTENCY_DESC),
                required = listOf("amount_ml"),
            ),
        ) + ("minItems" to JsonPrimitive(1)) + ("maxItems" to JsonPrimitive(50))
    )
}
