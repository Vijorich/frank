package app.frank.nutrition

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.notify.MealReminder
import app.frank.notify.ReminderSettings
import app.frank.notify.ReminderSettingsStore
import app.frank.tools.ToolResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReminderToolsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var store: ReminderSettingsStore
    private lateinit var tools: Map<String, NutritionTool>

    /** Every re-arm the tools asked for, with the zone they asked it in. */
    private val rearrms = mutableListOf<Pair<ReminderSettings, ZoneId>>()

    @Before
    fun setUp() {
        // Same reset the store's own test uses: the DataStore file outlives a test.
        ReminderSettingsStore(context) { _, _ -> }.restore(ReminderSettings())
        // No real scheduler callback: JVM tests must not touch AlarmManager.
        store = ReminderSettingsStore(context) { _, _ -> }

        val group = ReminderTools(
            repo = TestRepos.nutrition()
                // The reminders output covers the water lines: a tracking surface.
                .apply { updateSettings { it.copy(waterTrackingEnabled = true) } },
            widgets = object : WidgetsDisplayPort {
                override fun isEnabled(): Boolean = false
                override fun setEnabled(on: Boolean) {}
            },
            reminders = StoreReminderSettingsPort(store) { settings, zone ->
                rearrms += settings to zone
            },
        )
        tools = group.tools.associateBy { it.name }
    }

    private fun defaultSettings() = ReminderSettings()

    private suspend fun run(name: String, args: JsonObject): ToolResult =
        tools.getValue(name).execute(args)

    @Test
    fun `get returns the seeded configuration`() = runTest {
        val res = run("get_reminders", buildJsonObject {})

        val text = res.text
        assertTrue(text, text.contains("Reminders follow the wall clock in " + store.settings.value.zone().id))
        assertTrue(text, text.contains("Meal reminders: disabled — breakfast 08:00, lunch 13:00, dinner 19:00"))
        assertTrue(text, text.contains("Water reminders: disabled — 10:00, 14:00, 17:00, 20:00"))
        assertTrue(text, text.contains("Smart water schedule: enabled — awake 08:00, bedtime 22:00"))
        assertTrue(text, text.contains("Weekly check-in: disabled — Saturday 09:00"))
        assertTrue(text, text.contains("Meal reminder message: not set."))
        assertTrue(text, text.contains("One-time reminders: none pending."))
        assertTrue(text, !text.contains("Evening reminder"))
        assertTrue(text, !text.contains("Weekly summary"))
        assertTrue(text, !text.contains("Evening reminder message"))
    }

    @Test
    fun `set updates each group and re-arms the scheduler`() = runTest {
        val res = run(
            "set_reminders",
            buildJsonObject {
                putJsonObject("meal") {
                    put("enabled", true)
                    put(
                        "times",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("type", MealReminder.TYPE_BREAKFAST)
                                    put("hour", 7)
                                    put("minute", 15)
                                }
                            )
                            add(
                                buildJsonObject {
                                    put("type", MealReminder.TYPE_SNACK)
                                    put("hour", 16)
                                    put("minute", 45)
                                }
                            )
                        },
                    )
                }
                putJsonObject("water") {
                    put("enabled", true)
                    put(
                        "hours",
                        buildJsonArray { add(JsonPrimitive(9)); add(JsonPrimitive(13)); add(JsonPrimitive(18)) },
                    )
                    put("smart", false)
                    put("wake", 7)
                    put("sleep", 21)
                }
                putJsonObject("measurement") {
                    put("enabled", true)
                    put("day", 5)
                    put("hour", 11)
                    put("minute", 45)
                }
                put("chat_prompt", "How am I doing?")
            },
        )

        assertTrue(res.text, res.text.startsWith("Reminders updated."))

        val stored = store.settings.value
        assertTrue(stored.mealEnabled)
        assertEquals(
            listOf(
                MealReminder(MealReminder.TYPE_BREAKFAST, 7, 15),
                MealReminder(MealReminder.TYPE_SNACK, 16, 45),
            ),
            stored.mealTimes,
        )
        assertTrue(stored.waterEnabled)
        assertEquals(listOf(9, 13, 18), stored.waterHours)
        assertEquals(false, stored.waterSmartEnabled)
        assertEquals(7, stored.waterWakeHour)
        assertEquals(21, stored.waterSleepHour)
        assertTrue(stored.measurementEnabled)
        assertEquals(5, stored.measurementDayOfWeek)
        assertEquals(11, stored.measurementHour)
        assertEquals(45, stored.measurementMinute)
        assertEquals("How am I doing?", stored.chatPrompt)

        // The alarms are re-armed from exactly what was stored, in the snapshot's
        // own zone (App.kt's startup pass).
        assertEquals(1, rearrms.size)
        assertEquals(stored, rearrms.single().first)
        assertEquals(stored.zone(), rearrms.single().second)
    }

    @Test
    fun `an omitted group keeps its stored values`() = runTest {
        run(
            "set_reminders",
            buildJsonObject {
                putJsonObject("meal") { put("enabled", true) }
                putJsonObject("water") { put("enabled", true) }
            },
        )
        run("set_reminders", buildJsonObject { putJsonObject("measurement") { put("enabled", true) } })

        val stored = store.settings.value
        assertTrue(stored.mealEnabled)
        assertTrue(stored.waterEnabled)
        assertTrue(stored.measurementEnabled)
        assertEquals(defaultSettings().mealTimes, stored.mealTimes)
    }

    @Test
    fun `null resets a field to its default`() = runTest {
        run(
            "set_reminders",
            buildJsonObject {
                putJsonObject("meal") { put("enabled", true) }
                putJsonObject("water") {
                    put("hours", buildJsonArray { add(JsonPrimitive(6)); add(JsonPrimitive(23)) })
                    put("smart", false)
                    put("sleep", 20)
                }
                putJsonObject("measurement") {
                    put("enabled", true)
                    put("hour", 22)
                    put("minute", 45)
                }
                put("chat_prompt", "Draft")
            },
        )

        val res = run(
            "set_reminders",
            buildJsonObject {
                putJsonObject("meal") { put("enabled", JsonNull) }
                putJsonObject("water") {
                    put("hours", JsonNull)
                    put("smart", JsonNull)
                    put("sleep", JsonNull)
                }
                putJsonObject("measurement") { put("enabled", JsonNull); put("hour", JsonNull) }
                put("chat_prompt", JsonNull)
            },
        )

        assertTrue(res.text, res.text.startsWith("Reminders updated."))
        val stored = store.settings.value
        val defaults = defaultSettings()
        assertEquals(defaults.mealEnabled, stored.mealEnabled)
        assertEquals(defaults.waterHours, stored.waterHours)
        assertEquals(defaults.waterSmartEnabled, stored.waterSmartEnabled)
        assertEquals(defaults.waterSleepHour, stored.waterSleepHour)
        assertEquals(defaults.measurementEnabled, stored.measurementEnabled)
        assertEquals(defaults.measurementHour, stored.measurementHour)
        assertEquals(defaults.chatPrompt, stored.chatPrompt)
        // Absent fields keep their stored value: measurement.minute was never
        // passed, so it kept the value it started with rather than being reset.
        assertEquals(45, stored.measurementMinute)
        assertEquals(2, rearrms.size)
    }

    @Test
    fun `a null group resets every field in it`() = runTest {
        run(
            "set_reminders",
            buildJsonObject {
                putJsonObject("meal") {
                    put("enabled", true)
                    put(
                        "times",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("type", MealReminder.TYPE_SNACK)
                                    put("hour", 15)
                                    put("minute", 30)
                                }
                            )
                        },
                    )
                }
            },
        )
        assertTrue(store.settings.value.mealTimes != defaultSettings().mealTimes)

        run("set_reminders", buildJsonObject { put("meal", JsonNull) })
        assertEquals(defaultSettings(), store.settings.value)
    }

    @Test
    fun `the enabled flags accept an explicit null in the schema`() {
        val parameters = tools.getValue("set_reminders").def.function.parameters
        val properties = parameters.getValue("properties").jsonObject
        listOf("meal", "water", "measurement").forEach { group ->
            val groupSchema = properties.getValue(group).jsonObject
            val groupTypes = groupSchema.getValue("type").jsonArray.map { it.jsonPrimitive.content }
            assertEquals(group, listOf("object", "null"), groupTypes)
            val enabled = groupSchema.getValue("properties").jsonObject.getValue("enabled").jsonObject
            val types = enabled.getValue("type").jsonArray.map { it.jsonPrimitive.content }
            assertEquals("$group.enabled", listOf("boolean", "null"), types)
        }
        // The removed evening and weekly groups are gone from the schema.
        assertEquals(null, properties["evening"])
        assertEquals(null, properties["weekly"])
    }

    @Test
    fun `a null water smart resets it to on`() = runTest {
        run("set_reminders", buildJsonObject { putJsonObject("water") { put("smart", false) } })
        assertEquals(false, store.settings.value.waterSmartEnabled)
        run("set_reminders", buildJsonObject { putJsonObject("water") { put("smart", JsonNull) } })
        assertTrue(defaultSettings().waterSmartEnabled)
        assertTrue(store.settings.value.waterSmartEnabled)
    }

    @Test
    fun `a call with no groups is rejected`() = runTest {
        try {
            run("set_reminders", buildJsonObject {})
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().startsWith("Nothing to update"))
        }
        assertEquals(0, rearrms.size)
        assertEquals(defaultSettings(), store.settings.value)
    }

    @Test
    fun `removed evening and weekly groups are not accepted`() = runTest {
        for (group in listOf("evening", "weekly")) {
            try {
                run("set_reminders", buildJsonObject { put(group, JsonNull) })
                fail("expected IllegalArgumentException for $group")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty(), e.message.orEmpty().startsWith("Nothing to update"))
            }
        }
        assertEquals(0, rearrms.size)
        assertEquals(defaultSettings(), store.settings.value)
    }

    @Test
    fun `an out-of-range hour is rejected instead of silently dropped`() = runTest {
        try {
            run("set_reminders", buildJsonObject { putJsonObject("measurement") { put("hour", 24) } })
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("measurement.hour out of range"))
        }
        assertEquals(
            defaultSettings().measurementHour,
            store.settings.value.measurementHour,
        )
        assertEquals(0, rearrms.size)
    }

    @Test
    fun `a non-object group is rejected`() = runTest {
        try {
            run("set_reminders", buildJsonObject { put("meal", 7) })
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals("meal must be an object or null", e.message)
        }
        assertEquals(0, rearrms.size)
    }

    @Test
    fun `set updates the measurement group and the pause`() = runTest {
        run(
            "set_reminders",
            buildJsonObject {
                putJsonObject("measurement") {
                    put("enabled", true)
                    put("day", 1)
                    put("hour", 8)
                    put("minute", 30)
                }
                put("pause_until", "2027-01-05")
            },
        )
        val stored = store.settings.value
        assertTrue(stored.measurementEnabled)
        assertEquals(1, stored.measurementDayOfWeek)
        assertEquals(8, stored.measurementHour)
        assertEquals(30, stored.measurementMinute)
        assertEquals("2027-01-05", stored.pausedUntil)

        val text = run("get_reminders", buildJsonObject {}).text
        assertTrue(text, text.contains("Paused: recurring reminders resume on 2027-01-05"))
        assertTrue(text, text.contains("Weekly check-in: enabled — Monday 08:30"))

        // Null clears the pause.
        run("set_reminders", buildJsonObject { put("pause_until", JsonNull) })
        assertEquals(null, store.settings.value.pausedUntil)
    }

    @Test
    fun `an invalid pause date is rejected`() = runTest {
        try {
            run("set_reminders", buildJsonObject { put("pause_until", "2027-13-99") })
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(
                e.message.orEmpty(),
                e.message.orEmpty().contains("pause_until must be a real calendar date"),
            )
        }
        assertEquals(null, store.settings.value.pausedUntil)
    }

    @Test
    fun `chat_prompt overrides the meal message`() = runTest {
        run("set_reminders", buildJsonObject { put("chat_prompt", "Wrap up the day") })
        assertEquals("Wrap up the day", store.settings.value.chatPrompt)

        run("set_reminders", buildJsonObject { put("chat_prompt", JsonNull) })
        assertEquals(defaultSettings().chatPrompt, store.settings.value.chatPrompt)
    }

    @Test
    fun `add_reminder schedules a one-shot and cancel_reminder retires it`() = runTest {
        val zone = store.settings.value.zone()
        val date = java.time.LocalDate.now(zone).plusDays(1).toString()
        val res = run(
            "add_reminder",
            buildJsonObject {
                put("message", "Take vitamins")
                put("date", date)
                put("time", "09:30")
            },
        )
        assertTrue(res.text, res.text.startsWith("One-time reminder added"))

        val stored = store.settings.value
        assertEquals(1, stored.oneShots.size)
        assertEquals("Take vitamins", stored.oneShots.single().message)
        val at = java.time.LocalDate.parse(date).atTime(9, 30).atZone(zone).toInstant().toEpochMilli()
        assertEquals(at, stored.oneShots.single().atEpochMs)

        val text = run("get_reminders", buildJsonObject {}).text
        assertTrue(text, text.contains("Take vitamins"))

        val id = stored.oneShots.single().id
        val cancelRes = run("cancel_reminder", buildJsonObject { put("id", id.take(8)) })
        assertTrue(cancelRes.text, cancelRes.text.startsWith("One-time reminder cancelled"))
        assertTrue(store.settings.value.oneShots.isEmpty())
    }

    @Test
    fun `cancel_reminder accepts the id token exactly as get_reminders lists it`() = runTest {
        val zone = store.settings.value.zone()
        run(
            "add_reminder",
            buildJsonObject {
                put("message", "Call the pharmacy")
                put("date", java.time.LocalDate.now(zone).plusDays(2).toString())
                put("time", "10:00")
            },
        )
        // The listed token carries the truncation ellipsis; a model copying it
        // verbatim must not fail on the decoration.
        val listed = run("get_reminders", buildJsonObject {}).text
        val token = Regex("\\(id (\\w{8}…)\\)").find(listed)!!.groupValues[1]
        val cancelRes = run("cancel_reminder", buildJsonObject { put("id", token) })
        assertTrue(cancelRes.text, cancelRes.text.startsWith("One-time reminder cancelled"))
        assertTrue(store.settings.value.oneShots.isEmpty())
    }

    @Test
    fun `chat_prompt over the limit is rejected`() = runTest {
        val long = "x".repeat(ReminderSettings.MAX_CHAT_PROMPT_CHARS + 1)
        try {
            run("set_reminders", buildJsonObject { put("chat_prompt", long) })
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("chat_prompt is longer"))
        }
    }

    @Test
    fun `add_reminder rejects a past date and a bad time`() = runTest {
        try {
            run(
                "add_reminder",
                buildJsonObject {
                    put("message", "Too late")
                    put("date", "2020-01-01")
                    put("time", "09:30")
                },
            )
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("date is in the past"))
        }

        try {
            run(
                "add_reminder",
                buildJsonObject {
                    put("message", "Vitamins")
                    put("date", java.time.LocalDate.now(store.settings.value.zone()).plusDays(1).toString())
                    put("time", "9.5")
                },
            )
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("time must be 24-hour HH:MM"))
        }
        assertEquals(0, store.settings.value.oneShots.size)
    }

    @Test
    fun `cancel_reminder rejects an unknown id`() = runTest {
        try {
            run("cancel_reminder", buildJsonObject { put("id", "nope") })
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(
                e.message.orEmpty(),
                e.message.orEmpty().contains("No pending one-time reminder"),
            )
        }
    }
}
