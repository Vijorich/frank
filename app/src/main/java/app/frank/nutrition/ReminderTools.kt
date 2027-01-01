package app.frank.nutrition

import app.frank.notify.DEFAULT_WATER_HOURS
import app.frank.notify.MealReminder
import app.frank.notify.OneShotReminder
import app.frank.notify.ReminderSettings
import app.frank.notify.ReminderSettingsStore
import app.frank.tools.NullPolicy
import app.frank.tools.ToolSchemas
import app.frank.tools.arg
import app.frank.tools.i
import app.frank.tools.required
import app.frank.tools.resolve
import app.frank.tools.str
import app.frank.tools.strictBooleanOrNull
import app.frank.tools.strictIntOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

/**
 * The reminder subsystem as the coach tools see it: the current snapshot and a
 * whole-snapshot write. [save] persists through the store AND re-arms the alarms,
 * so an edit is live before the call returns. A seam because the real scheduler
 * needs a Context and AlarmManager, which a JVM test must not touch.
 */
interface ReminderSettingsPort {
    /** Current settings. The store seeds this in its constructor, so it is always
     *  readable — there is no readiness gate to await (unlike the Room stores). */
    fun current(): ReminderSettings

    /** Persists [next] (normalized by the store) and re-arms the alarms.
     *  Returns what was actually stored. */
    fun save(next: ReminderSettings): ReminderSettings
}

/** Arms the reminder alarms. The app binds the real [app.frank.notify.ReminderScheduler];
 *  tests record calls instead of touching AlarmManager. */
fun interface ReminderRearm {
    fun rearm(settings: ReminderSettings, zone: ZoneId)
}

/**
 * Production binding: writes through [ReminderSettingsStore] and re-arms exactly the
 * way App.kt's startup pass does (`ReminderScheduler.schedule(settings, settings.zone())`).
 * The store also replays every change through its own `onSettingsChanged` callback;
 * `schedule()` cancels everything before it arms, so the second pass is idempotent.
 */
class StoreReminderSettingsPort(
    private val store: ReminderSettingsStore,
    private val rearm: ReminderRearm,
) : ReminderSettingsPort {

    override fun current(): ReminderSettings = store.settings.value

    override fun save(next: ReminderSettings): ReminderSettings {
        // restore() is the store's whole-snapshot write: it normalizes the incoming
        // fields (out-of-range hours, unknown meal types) before persisting, which is
        // exactly the guarantee a model-authored snapshot needs.
        store.restore(next)
        val stored = store.settings.value
        rearm.rearm(stored, stored.zone())
        return stored
    }
}

class ReminderTools(
    repo: NutritionRepository,
    widgets: WidgetsDisplayPort,
    private val reminders: ReminderSettingsPort,
) : NutritionToolGroup(repo, widgets) {

    val tools: List<NutritionTool> =
        listOf(GetReminders(), SetReminders(), AddReminder(), CancelReminder())

    private inner class GetReminders : NutritionTool {
        override val name = "get_reminders"
        override val def = def(
            "get_reminders",
            "Get the user's reminder configuration: which reminder groups are enabled " +
                "(meal reminders, water reminders, evening reminder, weekly summary, weekly measurement " +
                "check-in), the wall-clock times each group fires at, the smart water schedule window, " +
                "the draft messages attached to reminder notifications, pending one-time reminders " +
                "with their ids, and whether recurring reminders are paused.",
            ToolSchemas.obj(),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult =
            NutritionToolResult(
                format(reminders.current()) +
                    "\n\nChange them with set_reminders; times are local wall clock.",
            )
    }

    /** A group argument is tri-state: absent keeps the stored group, an explicit
     *  null resets the whole group to its defaults, and an object updates the
     *  fields it carries (each of which may itself be null to reset it). */
    private sealed interface GroupArg {
        data object Reset : GroupArg
        data class Set(val fields: JsonObject) : GroupArg
    }

    private inner class SetReminders : NutritionTool {
        override val name = "set_reminders"
        override val def = def(
            "set_reminders",
            "Update the user's recurring reminders by group: meal, water, evening reminder, weekly summary " +
                "and weekly measurement check-in, or pause every recurring group until a date. " +
                "Pass only the groups you want to change; an omitted group keeps its current values. " +
                "Inside a group, an omitted field keeps its current value and an explicit null resets that " +
                "field to its default; passing null for the whole group resets every field in it. Times are " +
                "24-hour wall-clock (hour 0-23, minute 0-59) in the user's diary timezone. Enabling a group " +
                "arms its alarms immediately; setting times for a disabled group does not enable it. " +
                "Reversible, so no confirmation is needed. One-time reminders are added with add_reminder.",
            ToolSchemas.obj(
                "meal" to group(
                    "Meal reminders. Null resets the whole group to its defaults: disabled, " +
                        "breakfast 08:00, lunch 13:00, dinner 19:00.",
                    "enabled" to ToolSchemas.nullableBool(
                        "Whether the meal reminders are armed. Null resets to off.",
                    ),
                    "times" to ToolSchemas.nullableArr(
                        "Meal reminder times in firing order, each {type, hour, minute}. Null " +
                            "resets to the defaults: breakfast 08:00, lunch 13:00, dinner 19:00.",
                        ToolSchemas.obj(
                            "type" to ToolSchemas.str(
                                "Which meal the reminder is for.",
                                enum = MealReminder.KNOWN_TYPES.sorted(),
                            ),
                            "hour" to ToolSchemas.int("Hour, 0-23.", minimum = 0, maximum = 23),
                            "minute" to ToolSchemas.int("Minute, 0-59.", minimum = 0, maximum = 59),
                            required = listOf("type", "hour", "minute"),
                        ),
                        maxItems = MealReminder.MAX_TIMES,
                    ),
                ),
                "water" to group(
                    "Water reminders, including the smart schedule window. Null resets the whole group " +
                        "to its defaults: disabled, hours 10, 14, 17 and 20, smart schedule on 08:00-22:00.",
                    "enabled" to ToolSchemas.nullableBool(
                        "Whether the water reminders are armed. Null resets to off.",
                    ),
                    "hours" to ToolSchemas.nullableArr(
                        "Hours (0-23) the water reminders fire at, one reminder per hour. Null " +
                            "resets to the defaults: 10, 14, 17 and 20.",
                        ToolSchemas.int("Hour of the day, 0-23.", minimum = 0, maximum = 23),
                        maxItems = 24,
                    ),
                    "smart" to ToolSchemas.nullableBool(
                        "Whether the water schedule is spread automatically between the wake " +
                            "and bedtime hours. Null resets to on.",
                    ),
                    "wake" to ToolSchemas.nullableInt(
                        "Wake-up hour (0-23) the smart water schedule spreads from. Null resets to 8.",
                        maximum = 23,
                        exclusiveMinimum = -1,
                    ),
                    "sleep" to ToolSchemas.nullableInt(
                        "Bedtime hour (0-23) the smart water schedule spreads to. Null resets to 22.",
                        maximum = 23,
                        exclusiveMinimum = -1,
                    ),
                ),
                "evening" to group(
                    "Evening reminder. Null resets the whole group to its defaults: disabled, 20:30, " +
                        "no custom message.",
                    "enabled" to ToolSchemas.nullableBool(
                        "Whether the evening reminder is armed. Null resets to off.",
                    ),
                    "hour" to ToolSchemas.nullableInt(
                        "Hour the evening reminder fires at (0-23). Null resets to 20.",
                        maximum = 23,
                        exclusiveMinimum = -1,
                    ),
                    "minute" to ToolSchemas.nullableInt(
                        "Minute the evening reminder fires at (0-59). Null resets to 30.",
                        maximum = 59,
                        exclusiveMinimum = -1,
                    ),
                    "chat_prompt" to ToolSchemas.nullableStr(
                        "Text shown in the evening reminder notification (up to " +
                            ReminderSettings.MAX_CHAT_PROMPT_CHARS + " characters); empty or null resets to " +
                            "the default reminder text.",
                    ),
                ),
                "weekly" to group(
                    "Weekly summary reminder. Null resets the whole group to its defaults: disabled, " +
                        "Sunday 19:00.",
                    "enabled" to ToolSchemas.nullableBool(
                        "Whether the weekly summary reminder is armed. Null resets to off.",
                    ),
                    "day" to ToolSchemas.nullableInt(
                        "ISO weekday the weekly summary fires on: 1 = Monday through 7 = Sunday. " +
                            "Null resets to 7 (Sunday).",
                        maximum = 7,
                        exclusiveMinimum = 0,
                    ),
                    "hour" to ToolSchemas.nullableInt(
                        "Hour the weekly summary fires at (0-23). Null resets to 19.",
                        maximum = 23,
                        exclusiveMinimum = -1,
                    ),
                ),
                "measurement" to group(
                    "Weekly measurement check-in. Null resets the whole group to its defaults: " +
                        "disabled, Saturday 09:00.",
                    "enabled" to ToolSchemas.nullableBool(
                        "Whether the weekly measurement check-in is armed. Null resets to off.",
                    ),
                    "day" to ToolSchemas.nullableInt(
                        "ISO weekday the check-in fires on: 1 = Monday through 7 = Sunday. " +
                            "Null resets to 6 (Saturday).",
                        maximum = 7,
                        exclusiveMinimum = 0,
                    ),
                    "hour" to ToolSchemas.nullableInt(
                        "Hour the check-in fires at (0-23). Null resets to 9.",
                        maximum = 23,
                        exclusiveMinimum = -1,
                    ),
                    "minute" to ToolSchemas.nullableInt(
                        "Minute the check-in fires at (0-59). Null resets to 0.",
                        maximum = 59,
                        exclusiveMinimum = -1,
                    ),
                ),
                "chat_prompt" to ToolSchemas.nullableStr(
                    "Text shown in the meal reminder notification body when AI features are on " +
                        "(up to ${ReminderSettings.MAX_CHAT_PROMPT_CHARS} characters); empty or null " +
                        "leaves the notification title-only. The evening reminder has its own " +
                        "chat_prompt inside the evening group.",
                ),
                "pause_until" to ToolSchemas.nullableStr(
                    "YYYY-MM-DD date recurring reminders resume on: while today is earlier, no " +
                        "recurring reminder fires and one resume alarm is armed. Null clears the pause. " +
                        "One-time reminders ignore the pause.",
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            if (GROUPS.none { args.containsKey(it) } &&
                !args.containsKey("chat_prompt") && !args.containsKey("pause_until")
            ) {
                throw IllegalArgumentException(
                    "Nothing to update: pass at least one reminder group (" +
                        GROUPS.joinToString(", ") + "), chat_prompt or pause_until.",
                )
            }
            val current = reminders.current()
            var next = current
            next = applyMeal(next, args)
            next = applyWater(next, args)
            next = applyEvening(next, args)
            next = applyWeekly(next, args)
            next = applyMeasurement(next, args)
            next = applyPause(next, args)
            next = next.copy(chatPrompt = chatPromptOrReset(args, "chat_prompt", "chat_prompt", next.chatPrompt))
            val stored = reminders.save(next)
            return NutritionToolResult("Reminders updated.\n" + format(stored))
        }

        private fun applyMeal(current: ReminderSettings, args: JsonObject): ReminderSettings =
            when (val group = groupArg(args, "meal")) {
                null -> current
                GroupArg.Reset -> current.copy(
                    mealEnabled = DEFAULTS.mealEnabled,
                    mealTimes = DEFAULTS.mealTimes,
                )

                is GroupArg.Set -> current.copy(
                    mealEnabled = boolOrReset(
                        group.fields, "enabled", "meal.enabled", current.mealEnabled, DEFAULTS.mealEnabled,
                    ),
                    mealTimes = mealTimesOrReset(group.fields, current.mealTimes),
                )
            }

        private fun applyWater(current: ReminderSettings, args: JsonObject): ReminderSettings =
            when (val group = groupArg(args, "water")) {
                null -> current
                GroupArg.Reset -> current.copy(
                    waterEnabled = DEFAULTS.waterEnabled,
                    waterHours = DEFAULTS.waterHours,
                    waterSmartEnabled = DEFAULTS.waterSmartEnabled,
                    waterWakeHour = DEFAULTS.waterWakeHour,
                    waterSleepHour = DEFAULTS.waterSleepHour,
                )

                is GroupArg.Set -> current.copy(
                    waterEnabled = boolOrReset(
                        group.fields, "enabled", "water.enabled", current.waterEnabled, DEFAULTS.waterEnabled,
                    ),
                    waterHours = waterHoursOrReset(group.fields, current.waterHours),
                    waterSmartEnabled = boolOrReset(
                        group.fields, "smart", "water.smart", current.waterSmartEnabled, DEFAULTS.waterSmartEnabled,
                    ),
                    waterWakeHour = intOrReset(
                        group.fields, "wake", "water.wake", current.waterWakeHour, DEFAULTS.waterWakeHour, 0..23,
                    ),
                    waterSleepHour = intOrReset(
                        group.fields, "sleep", "water.sleep", current.waterSleepHour, DEFAULTS.waterSleepHour, 0..23,
                    ),
                )
            }

        private fun applyEvening(current: ReminderSettings, args: JsonObject): ReminderSettings =
            when (val group = groupArg(args, "evening")) {
                null -> current
                GroupArg.Reset -> current.copy(
                    eveningEnabled = DEFAULTS.eveningEnabled,
                    eveningHour = DEFAULTS.eveningHour,
                    eveningMinute = DEFAULTS.eveningMinute,
                )

                is GroupArg.Set -> current.copy(
                    eveningEnabled = boolOrReset(
                        group.fields, "enabled", "evening.enabled", current.eveningEnabled, DEFAULTS.eveningEnabled,
                    ),
                    eveningHour = intOrReset(
                        group.fields, "hour", "evening.hour", current.eveningHour, DEFAULTS.eveningHour, 0..23,
                    ),
                    eveningMinute = intOrReset(
                        group.fields, "minute", "evening.minute", current.eveningMinute, DEFAULTS.eveningMinute, 0..59,
                    ),
                    eveningChatPrompt = chatPromptOrReset(
                        group.fields, "chat_prompt", "evening.chat_prompt",
                        current.eveningChatPrompt,
                    ),
                )
            }

        private fun applyWeekly(current: ReminderSettings, args: JsonObject): ReminderSettings =
            when (val group = groupArg(args, "weekly")) {
                null -> current
                GroupArg.Reset -> current.copy(
                    weeklyEnabled = DEFAULTS.weeklyEnabled,
                    weeklyDayOfWeek = DEFAULTS.weeklyDayOfWeek,
                    weeklyHour = DEFAULTS.weeklyHour,
                )

                is GroupArg.Set -> current.copy(
                    weeklyEnabled = boolOrReset(
                        group.fields, "enabled", "weekly.enabled", current.weeklyEnabled, DEFAULTS.weeklyEnabled,
                    ),
                    weeklyDayOfWeek = intOrReset(
                        group.fields, "day", "weekly.day", current.weeklyDayOfWeek, DEFAULTS.weeklyDayOfWeek, 1..7,
                    ),
                    weeklyHour = intOrReset(
                        group.fields, "hour", "weekly.hour", current.weeklyHour, DEFAULTS.weeklyHour, 0..23,
                    ),
                )
            }

        private fun applyMeasurement(current: ReminderSettings, args: JsonObject): ReminderSettings =
            when (val group = groupArg(args, "measurement")) {
                null -> current
                GroupArg.Reset -> current.copy(
                    measurementEnabled = DEFAULTS.measurementEnabled,
                    measurementDayOfWeek = DEFAULTS.measurementDayOfWeek,
                    measurementHour = DEFAULTS.measurementHour,
                    measurementMinute = DEFAULTS.measurementMinute,
                )

                is GroupArg.Set -> current.copy(
                    measurementEnabled = boolOrReset(
                        group.fields, "enabled", "measurement.enabled",
                        current.measurementEnabled, DEFAULTS.measurementEnabled,
                    ),
                    measurementDayOfWeek = intOrReset(
                        group.fields, "day", "measurement.day",
                        current.measurementDayOfWeek, DEFAULTS.measurementDayOfWeek, 1..7,
                    ),
                    measurementHour = intOrReset(
                        group.fields, "hour", "measurement.hour",
                        current.measurementHour, DEFAULTS.measurementHour, 0..23,
                    ),
                    measurementMinute = intOrReset(
                        group.fields, "minute", "measurement.minute",
                        current.measurementMinute, DEFAULTS.measurementMinute, 0..59,
                    ),
                )
            }

        /** The pause is not a group: absent keeps it, explicit null clears it, a
         *  YYYY-MM-DD string sets the resume date. */
        private fun applyPause(current: ReminderSettings, args: JsonObject): ReminderSettings =
            current.copy(
                pausedUntil = args.arg("pause_until") { element ->
                    val date = (element as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?: throw IllegalArgumentException("pause_until must be a YYYY-MM-DD string or null")
                    if (!ReminderSettings.isValidLocalDate(date)) {
                        throw IllegalArgumentException("pause_until must be a real calendar date, YYYY-MM-DD: $date")
                    }
                    date
                }.resolve(NullPolicy.CLEAR, current.pausedUntil, null),
            )
    }

    /** Schedules a one-time reminder: fires once, shows the message, and is gone.
     *  Written through the same whole-snapshot port as set_reminders, so the
     *  store's normalization (stale-drop, message cap, list cap) guards it. */
    private inner class AddReminder : NutritionTool {
        override val name = "add_reminder"
        override val def = def(
            "add_reminder",
            "Schedule a one-time reminder: it fires once at the given date and time (24-hour wall clock in " +
                "the user's diary timezone) and shows the message as the notification body; tapping it opens " +
                "the coach chat with the message drafted. Use it for dated commitments like \"remind me to " +
                "take my vitamins tomorrow at 09:00\". It is not part of the recurring groups, ignores a " +
                "pause, and leaves the list once it has fired. The date must be today or later, and at most " +
                "a year out; a time that has already passed today is refused.",
            ToolSchemas.obj(
                "message" to ToolSchemas.str(
                    "The reminder text, up to ${OneShotReminder.MAX_MESSAGE_CHARS} characters.",
                ),
                "date" to ToolSchemas.str(
                    "Calendar date the reminder fires on, YYYY-MM-DD (the diary's dates, not UTC).",
                ),
                "time" to ToolSchemas.str(
                    "Local time it fires at, 24-hour HH:MM (for example 09:30).",
                ),
                required = listOf("message", "date", "time"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val message = args.stringOrThrow("message").trim()
            if (message.isEmpty()) throw IllegalArgumentException("message must not be empty")
            if (message.length > OneShotReminder.MAX_MESSAGE_CHARS) {
                throw IllegalArgumentException(
                    "message is longer than ${OneShotReminder.MAX_MESSAGE_CHARS} characters: ${message.length}",
                )
            }
            val dateRaw = args.stringOrThrow("date")
            if (!ReminderSettings.isValidLocalDate(dateRaw)) {
                throw IllegalArgumentException("date must be a real calendar date, YYYY-MM-DD: $dateRaw")
            }
            val timeRaw = args.stringOrThrow("time")
            val time = runCatching { LocalTime.parse(timeRaw) }.getOrElse {
                throw IllegalArgumentException("time must be 24-hour HH:MM, for example 09:30: $timeRaw")
            }
            val zone = repo.zone()
            val today = LocalDate.now(zone)
            val date = LocalDate.parse(dateRaw)
            if (date.isBefore(today)) {
                throw IllegalArgumentException(
                    "date is in the past ($dateRaw, today is $today); one-time reminders need today or later",
                )
            }
            if (date.isAfter(today.plusYears(1))) {
                throw IllegalArgumentException("date is more than a year out: $dateRaw")
            }
            val at = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
            if (at <= System.currentTimeMillis()) {
                throw IllegalArgumentException("that time has already passed today ($timeRaw); pass a later time")
            }
            val current = reminders.current()
            if (current.oneShots.size >= OneShotReminder.MAX_ONE_SHOTS) {
                throw IllegalArgumentException(
                    "at most ${OneShotReminder.MAX_ONE_SHOTS} one-time reminders can be pending; " +
                        "cancel one with cancel_reminder first",
                )
            }
            reminders.save(current.copy(oneShots = current.oneShots + OneShotReminder(UUID.randomUUID().toString(), at, message)))
            val stored = reminders.current()
            return NutritionToolResult(
                "One-time reminder added for " + oneshotWhen(at, zone) + ".\n" + format(stored),
            )
        }
    }

    /** Retires a pending one-time reminder by id (full id or an unambiguous
     *  prefix, as listed by get_reminders). */
    private inner class CancelReminder : NutritionTool {
        override val name = "cancel_reminder"
        override val def = def(
            "cancel_reminder",
            "Cancel a pending one-time reminder by its id (the full id or an unambiguous prefix, exactly " +
                "as get_reminders lists it). Recurring reminder groups are changed with set_reminders.",
            ToolSchemas.obj(
                "id" to ToolSchemas.str("The id get_reminders listed for the reminder."),
                required = listOf("id"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            // get_reminders decorates the listed id with a truncation ellipsis;
            // a model copying the listed token verbatim must not fail on it.
            val id = args.stringOrThrow("id").trim().trimEnd('…', '.').trim()
            val current = reminders.current()
            val matches = current.oneShots.filter { it.id == id || it.id.startsWith(id) }
            return when {
                matches.isEmpty() -> throw IllegalArgumentException(
                    "No pending one-time reminder matches '$id'. get_reminders lists the pending ids.",
                )

                matches.size > 1 -> throw IllegalArgumentException(
                    "id prefix '$id' matches several reminders (" +
                        matches.joinToString(", ") { it.id } + "). Pass a longer prefix.",
                )

                else -> {
                    val zone = repo.zone()
                    val reminder = matches.first()
                    reminders.save(current.copy(oneShots = current.oneShots - reminder))
                    NutritionToolResult(
                        "One-time reminder cancelled: " + oneshotWhen(reminder.atEpochMs, zone) +
                            " — \"" + reminder.message + "\".",
                    )
                }
            }
        }
    }

    private fun group(desc: String, vararg props: Pair<String, JsonObject>): JsonObject =
        buildJsonObject {
            putJsonArray("type") { add(JsonPrimitive("object")); add(JsonPrimitive("null")) }
            put("description", desc)
            putJsonObject("properties") { props.forEach { (key, value) -> put(key, value) } }
        }

    private fun groupArg(args: JsonObject, key: String): GroupArg? =
        args.arg(key) { element ->
            GroupArg.Set(
                element as? JsonObject
                    ?: throw IllegalArgumentException("$key must be an object or null"),
            )
        }.resolve<GroupArg?>(NullPolicy.RESET, null, GroupArg.Reset)

    /** Absent keeps the stored value, an explicit null resets to [default], anything
     *  else must be the field's type — the set_units nullable convention. */
    private fun boolOrReset(
        args: JsonObject,
        key: String,
        label: String,
        current: Boolean,
        default: Boolean,
    ): Boolean =
        args.arg(key) {
            it.strictBooleanOrNull() ?: throw IllegalArgumentException("$label must be a boolean")
        }.resolve(NullPolicy.RESET, current, default)

    /** Absent keeps the stored value, an explicit null clears to "", anything
     *  else must be a string within the prompt limit — over-length is rejected,
     *  never silently trimmed, so the model knows to shorten it. The same
     *  contract for every prompt-bearing field. */
    private fun chatPromptOrReset(
        args: JsonObject,
        key: String,
        label: String,
        current: String,
    ): String =
        args.arg(key) { element ->
            val primitive = element as? JsonPrimitive
            if (primitive == null || !primitive.isString) {
                throw IllegalArgumentException("$label must be a string")
            }
            val text = primitive.content
            if (text.length > ReminderSettings.MAX_CHAT_PROMPT_CHARS) {
                throw IllegalArgumentException(
                    "$label is longer than ${ReminderSettings.MAX_CHAT_PROMPT_CHARS} " +
                        "characters: ${text.length}",
                )
            }
            text
        }.resolve(NullPolicy.CLEAR, current, "")

    private fun intOrReset(
        args: JsonObject,
        key: String,
        label: String,
        current: Int,
        default: Int,
        range: IntRange,
    ): Int =
        args.arg(key) { element ->
            val value = element.strictIntOrNull()
                ?: throw IllegalArgumentException("$label must be an integer")
            if (value !in range) {
                throw IllegalArgumentException(
                    "$label out of range (${range.first}..${range.last}): $value",
                )
            }
            value
        }.resolve(NullPolicy.RESET, current, default)

    private fun mealTimesOrReset(
        args: JsonObject,
        current: List<MealReminder>,
    ): List<MealReminder> =
        args.arg("times") { element ->
            val array = element as? JsonArray
                ?: throw IllegalArgumentException("times must be an array of {type, hour, minute} objects")
            if (array.isEmpty()) {
                throw IllegalArgumentException(
                    "times must not be empty: pass null to reset to the default meal times",
                )
            }
            if (array.size > MealReminder.MAX_TIMES) {
                throw IllegalArgumentException(
                    "times accepts at most ${MealReminder.MAX_TIMES} entries: ${array.size}",
                )
            }
            array.map { entry ->
                val fields = entry as? JsonObject
                    ?: throw IllegalArgumentException("Each times entry must be a {type, hour, minute} object")
                val type = fields.str("type")
                    ?: throw IllegalArgumentException("Each times entry needs a type")
                if (type !in MealReminder.KNOWN_TYPES) {
                    throw IllegalArgumentException(
                        "Invalid times type: $type (expected " +
                            MealReminder.KNOWN_TYPES.sorted().joinToString(", ") + ")",
                    )
                }
                val hour = fields.i("hour")
                    ?: throw IllegalArgumentException("Each times entry needs an integer hour")
                if (hour !in 0..23) throw IllegalArgumentException("times hour out of range (0..23): $hour")
                val minute = fields.i("minute")
                    ?: throw IllegalArgumentException("Each times entry needs an integer minute")
                if (minute !in 0..59) {
                    throw IllegalArgumentException("times minute out of range (0..59): $minute")
                }
                MealReminder(type, hour, minute)
            }
        }.resolve(NullPolicy.RESET, current, DEFAULTS.mealTimes)

    private fun waterHoursOrReset(args: JsonObject, current: List<Int>): List<Int> =
        args.arg("hours") { element ->
            val array = element as? JsonArray
                ?: throw IllegalArgumentException("hours must be an array of hours")
            if (array.isEmpty()) {
                throw IllegalArgumentException(
                    "hours must not be empty: pass null to reset to the default hours",
                )
            }
            array.map { hourElement ->
                val hour = hourElement.strictIntOrNull()
                    ?: throw IllegalArgumentException("hours must contain integers")
                if (hour !in 0..23) throw IllegalArgumentException("hours out of range (0..23): $hour")
                hour
            }.distinct().sorted()
        }.resolve(NullPolicy.RESET, current, DEFAULT_WATER_HOURS)

    private fun format(s: ReminderSettings): String = buildString {
        append("Reminders follow the wall clock in ").append(s.zone().id).append('.')
        append('\n')

        append("Meal reminders: ").append(onOff(s.mealEnabled)).append(" — ")
        if (s.mealTimes.isEmpty()) append("no times") else append(
            s.mealTimes.joinToString(", ") { it.type + " " + clock(it.hour, it.minute) },
        )
        append('\n')

        // Water reminders do not exist for the coach while tracking is off:
        // the alarms are not armed and the reminders screen hides the section.
        if (repo.settings.value.waterTrackingEnabled) {
            append("Water reminders: ").append(onOff(s.waterEnabled)).append(" — ")
            if (s.waterHours.isEmpty()) append("no times") else append(
                s.waterHours.joinToString(", ") { clock(it, 0) },
            )
            append('\n')

            append("Smart water schedule: ").append(onOff(s.waterSmartEnabled)).append(" — awake ")
                .append(clock(s.waterWakeHour, 0)).append(", bedtime ")
                .append(clock(s.waterSleepHour, 0))
            append('\n')
        }

        append("Evening reminder: ").append(onOff(s.eveningEnabled)).append(" — ")
            .append(clock(s.eveningHour, s.eveningMinute))
        append('\n')

        append("Weekly summary: ").append(onOff(s.weeklyEnabled)).append(" — ")
            .append(DayOfWeek.of(s.weeklyDayOfWeek.coerceIn(1, 7)).getDisplayName(TextStyle.FULL, Locale.ENGLISH))
            .append(' ').append(clock(s.weeklyHour, 0))
        append('\n')

        append("Weekly check-in: ").append(onOff(s.measurementEnabled)).append(" — ")
            .append(DayOfWeek.of(s.measurementDayOfWeek.coerceIn(1, 7)).getDisplayName(TextStyle.FULL, Locale.ENGLISH))
            .append(' ').append(clock(s.measurementHour, s.measurementMinute))
        append('\n')

        val zone = s.zone()
        if (s.isPausedAt(ZonedDateTime.now(zone))) {
            append("Paused: recurring reminders resume on ").append(s.pausedUntil).append('\n')
        }

        append("Meal reminder message: ")
        if (s.chatPrompt.isBlank()) append("not set.") else append('"').append(s.chatPrompt).append('"')
        append('\n')

        append("Evening reminder message: ")
        if (s.eveningChatPrompt.isBlank()) {
            append("default reminder text.")
        } else {
            append('"').append(s.eveningChatPrompt).append('"')
        }
        append('\n')

        append("One-time reminders: ")
        if (s.oneShots.isEmpty()) {
            append("none pending.")
        } else {
            append('\n')
            // Firing order, like the settings screen's list: the soonest
            // commitment is the one worth acting on first.
            s.oneShots.sortedBy { it.atEpochMs }.forEach { r ->
                append("- ").append(oneshotWhen(r.atEpochMs, zone)).append(" — \"")
                    .append(r.message).append("\" (id ").append(r.id.take(8)).append("…)")
                append('\n')
            }
        }
    }

    /** Local wall-clock rendering of a one-shot instant in the diary zone. */
    private fun oneshotWhen(atEpochMs: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(atEpochMs).atZone(zone).format(ONESHOT_FORMAT)

    private fun onOff(enabled: Boolean): String = if (enabled) "enabled" else "disabled"

    private fun clock(hour: Int, minute: Int): String =
        hour.toString().padStart(2, '0') + ":" + minute.toString().padStart(2, '0')

    /** A required string argument: present and a string, never null. */
    private fun JsonObject.stringOrThrow(key: String): String =
        arg(key) { element ->
            (element as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw IllegalArgumentException("$key must be a string")
        }.required { "$key is required" }

    private companion object {
        /** The reset targets for explicit nulls, straight from the model's defaults. */
        val DEFAULTS = ReminderSettings()

        val GROUPS = listOf("meal", "water", "evening", "weekly", "measurement")

        private val ONESHOT_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }
}
