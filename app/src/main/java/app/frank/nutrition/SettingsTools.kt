package app.frank.nutrition

import app.frank.tools.NullPolicy
import app.frank.tools.ToolSchemas
import app.frank.tools.arg
import app.frank.tools.requireStr
import app.frank.tools.resolve
import app.frank.tools.strictBooleanOrNull
import kotlinx.serialization.json.JsonObject
import java.time.ZoneId

class SettingsTools(repo: NutritionRepository, widgets: WidgetsDisplayPort) :
    NutritionToolGroup(repo, widgets) {

    private companion object {
        /** Renamed ids whose NEW spelling (the one the tool description advertises)
         *  exists only in tzdata 2022b+; an API-28 device knows the old spelling.
         *  Both directions are listed and every candidate is validated before use,
         *  so newer tzdata keeps winning. */
        val TZ_ALIASES = mapOf(
            "Europe/Kyiv" to "Europe/Kiev",
            "Europe/Kiev" to "Europe/Kyiv",
        )
    }

    val tools: List<NutritionTool> = listOf(
        SetTimezone(), GetCurrentTime(), SetWidgetDisplay(), SetWaterTracking(),
    )


    private inner class SetTimezone : NutritionTool {
        override val name = "set_timezone"
        override val def = def(
            "set_timezone",
            "Set the user's IANA timezone (e.g. 'Europe/Kyiv'). Changing the zone re-attributes which diary " +
                "day already-stored water, weight and measurement entries fall on: their timestamps are " +
                "unchanged, but day-based totals and lists move to the new zone. Logged meals keep the " +
                "diary day they were logged on — a meal's day is pinned to the zone it was logged in, so " +
                "past meals do not move.",
            ToolSchemas.obj(
                "timezone" to ToolSchemas.str("IANA timezone identifier"),
                required = listOf("timezone")
            )
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val requested = requireStr(args, "timezone")
            val tz = requested.takeIf { isValidTimeZone(it) }
                ?: TZ_ALIASES[requested]?.takeIf { isValidTimeZone(it) }
                ?: throw IllegalArgumentException("Unknown timezone: $requested")
            repo.updateSettings { it.copy(timezone = tz) }
            return NutritionToolResult("Timezone set to " + tz + ". " + formatClockLine(ZoneId.of(tz)))
        }
    }

    private inner class GetCurrentTime : NutritionTool {
        override val name = "get_current_time"
        override val def = def(
            "get_current_time",
            "Get the current date and time in the user's timezone (its configured zone id is part of the answer), plus the UTC instant. Use this to resolve relative times ('this morning', 'last Monday') and to know what 'today' means for the user.",
            ToolSchemas.obj(),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult =
            NutritionToolResult(formatClockLine(zone()))
    }

    private inner class SetWidgetDisplay : NutritionTool {
        override val name = "set_widget_display"
        override val def = def(
            "set_widget_display",
            "Enable or disable the in-chat visual widgets (dashboards, rings, charts); enabled by default. " +
                "Omit enabled (or pass null) to only read the current state: nothing is written and the " +
                "result echoes it.",
            ToolSchemas.obj(
                "enabled" to ToolSchemas.nullableBool(
                    "Whether to show in-chat widgets. Omit or pass null to read the current state without changing it.",
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val enabled = args.arg("enabled") {
                it.strictBooleanOrNull() ?: throw IllegalArgumentException("enabled must be a boolean")
            }.resolve<Boolean?>(NullPolicy.KEEP, null)
                ?: return NutritionToolResult(
                    "In-chat widgets are " + (if (widgets.isEnabled()) "enabled" else "disabled") + ".",
                )
            widgets.setEnabled(enabled)
            return NutritionToolResult("In-chat widgets " + (if (enabled) "enabled" else "disabled") + ".")
        }
    }

    private inner class SetWaterTracking : NutritionTool {
        override val name = "set_water_tracking"
        override val def = def(
            "set_water_tracking",
            "Enable or disable the user's water tracking; disabled by default. While it is off every water " +
                "surface is hidden (the diary and hub water rows, the water goal, water reminders, the water " +
                "lines in reports and cards) and log_water/update_water/delete_water refuse. Existing water " +
                "entries are kept and reappear when it is turned back on. Omit enabled (or pass null) to only " +
                "read the current state: nothing is written and the result echoes it. Turning it on also " +
                "re-arms the user's water reminders if they have any enabled.",
            ToolSchemas.obj(
                "enabled" to ToolSchemas.nullableBool(
                    "Whether to track water. Omit or pass null to read the current state without changing it.",
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val enabled = args.arg("enabled") {
                it.strictBooleanOrNull() ?: throw IllegalArgumentException("enabled must be a boolean")
            }.resolve<Boolean?>(NullPolicy.KEEP, null)
                ?: return NutritionToolResult(
                    "Water tracking is " +
                        (if (repo.settings.value.waterTrackingEnabled) "enabled" else "disabled") +
                        ".",
                )
            repo.updateSettings { it.copy(waterTrackingEnabled = enabled) }
            return NutritionToolResult(
                "Water tracking " + (if (enabled) "enabled" else "disabled") + "." +
                    (if (!enabled) " Existing entries are kept and return once it is back on." else ""),
            )
        }
    }
}
