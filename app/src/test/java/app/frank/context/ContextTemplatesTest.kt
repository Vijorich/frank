package app.frank.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextTemplatesTest {

    private fun fullyPopulatedVars() = PromptVariables(
        date = "2026-08-28",
        timezone = "Europe/Moscow",
        locale = "en",
        username = "Alex",
        age = 30,
        heightCm = 175f,
        weightKg = 70f,
        bmi = 22.9f,
        sex = "female",
        activityLevel = "moderately active",
        goalSentence = "Goal: lose (target 65.0 kg)",
        targetWeightKg = 65f,
        allergies = listOf("peanuts"),
        healthConditions = listOf("asthma"),
        likedFoods = listOf("oatmeal"),
        dislikedFoods = listOf("broccoli"),
        memoryBlock = "- [a1] Likes coffee.",
        weeklySnapshot = "Average calories: 1900 kcal.",
        widgetsStatus = "User enabled in-chat widgets: render ui cards",
    )

    @Test
    fun `system data default carries the documented variables`() {
        val t = ContextTemplates.SYSTEM_DATA
        assertTrue(t.contains("Today is {{DATE}}"))
        assertTrue(t.contains("{{TIMEZONE}}"))
        assertTrue(t.contains("{{LOCALE}}"))
        // Widget mode is session-surface data: it must not ride in the WEEKLY
        // block, whose toggle would silently drop it.
        assertTrue(t.contains("{{WIDGETS_STATUS}}"))
        assertFalse(ContextTemplates.WEEKLY.contains("{{WIDGETS_STATUS}}"))
    }

    @Test
    fun `profile default reproduces the profile block in variables`() {
        val t = ContextTemplates.PROFILE
        assertTrue(t.contains("About the user (from their health profile):"))
        assertTrue(t.contains("- Name: {{USERNAME}}"))
        assertTrue(t.contains("- Age: {{AGE}}"))
        assertTrue(t.contains("- Height: {{HEIGHT_CM}} cm, Weight: {{WEIGHT_KG}} kg"))
        assertTrue(t.contains("- BMI: {{BMI}}"))
        assertTrue(t.contains("- Biological sex: {{SEX}}"))
        assertTrue(t.contains("- Activity level: {{ACTIVITY_LEVEL}}"))
        assertTrue(t.contains("- {{GOAL}}"))
        assertTrue(t.contains("- Allergies: {{ALLERGIES}}"))
        assertTrue(t.contains("- Health conditions: {{HEALTH_CONDITIONS}}"))
        assertTrue(t.contains("- Foods they like: {{LIKED_FOODS}}"))
        assertTrue(t.contains("- Foods they dislike: {{DISLIKED_FOODS}}"))
        assertTrue(t.contains("Do not invent or assume details not listed here."))
    }

    @Test
    fun `memory default carries the current header verbatim plus the variable`() {
        val t = ContextTemplates.MEMORY
        assertTrue(t.contains("What the coach remembers about the user"))
        assertTrue(t.contains("stored with remember_fact/update_fact"))
        // The MEMORY template is the single home for memory policy; the tool
        // descriptions carry mechanics only.
        assertTrue(t.contains("only durable facts"))
        assertTrue(t.contains("one short self-contained sentence"))
        assertTrue(t.contains("instead of adding a duplicate"))
        assertTrue(t.contains("Allergies and medical conditions belong in the health profile, not here."))
        assertTrue(t.contains("{{MEMORY}}"))
    }

    @Test
    fun `weekly default carries the weekly variables`() {
        val t = ContextTemplates.WEEKLY
        assertTrue(t.contains("Current weekly nutrition summary (computed locally from the user's nutrition log"))
        // The snapshot is a digest; per-day detail lives behind a tool.
        assertTrue(t.contains("compact digest"))
        assertTrue(t.contains("get_nutrition_report"))
        assertTrue(t.contains("{{WEEKLY_SNAPSHOT}}"))
    }

    @Test
    fun `defaults resolve to non-blank text with a populated sample`() {
        val vars = fullyPopulatedVars()

        val system = ContextTemplates.cleanResolved(
            ContextTemplates.SYSTEM_DATA,
            PromptVariables.resolve(ContextTemplates.SYSTEM_DATA, vars),
        )
        assertTrue(system.contains("Today is 2026-08-28"))
        assertTrue(system.contains("Europe/Moscow"))
        assertTrue(system.contains("Locale: en."))

        val profile = ContextTemplates.cleanResolved(
            ContextTemplates.PROFILE,
            PromptVariables.resolve(ContextTemplates.PROFILE, vars),
        )
        assertTrue(profile.contains("About the user (from their health profile):"))
        assertTrue(profile.contains("- Name: Alex"))
        assertTrue(profile.contains("- Height: 175 cm, Weight: 70 kg"))
        assertTrue(profile.contains("- BMI: 22.9"))
        assertTrue(profile.contains("- Biological sex: female"))
        assertTrue(profile.contains("- Activity level: moderately active"))
        assertTrue(profile.contains("- Goal: lose (target 65.0 kg)"))
        assertTrue(profile.contains("- Allergies: peanuts"))
        assertTrue(profile.contains("- Health conditions: asthma"))
        assertTrue(profile.contains("- Foods they like: oatmeal"))
        assertTrue(profile.contains("- Foods they dislike: broccoli"))
        assertTrue(profile.contains("Do not invent or assume details not listed here."))

        val memory = ContextTemplates.cleanResolved(
            ContextTemplates.MEMORY,
            PromptVariables.resolve(ContextTemplates.MEMORY, vars),
        )
        assertTrue(memory.contains("What the coach remembers about the user"))
        assertTrue(memory.contains("- [a1] Likes coffee."))

        val weekly = ContextTemplates.cleanResolved(
            ContextTemplates.WEEKLY,
            PromptVariables.resolve(ContextTemplates.WEEKLY, vars),
        )
        assertTrue(weekly.contains("Current weekly nutrition summary"))
        assertTrue(weekly.contains("Average calories: 1900 kcal."))

        val systemData = ContextTemplates.cleanResolved(
            ContextTemplates.SYSTEM_DATA,
            PromptVariables.resolve(ContextTemplates.SYSTEM_DATA, vars),
        )
        assertTrue(systemData.contains("render ui cards"))
    }

    @Test
    fun `null weekly snapshot collapses its line`() {
        val vars = PromptVariables(weeklySnapshot = null, widgetsStatus = "widgets OFF")
        val weekly = ContextTemplates.cleanResolved(
            ContextTemplates.WEEKLY,
            PromptVariables.resolve(ContextTemplates.WEEKLY, vars),
        )
        assertFalse(weekly.contains("\n\n"))
        // The widget line lives in SYSTEM_DATA now: a missing weekly snapshot
        // drops the whole weekly block without taking widget knowledge with it.
        assertFalse(weekly.contains("widgets OFF"))
        val systemData = ContextTemplates.cleanResolved(
            ContextTemplates.SYSTEM_DATA,
            PromptVariables.resolve(ContextTemplates.SYSTEM_DATA, vars),
        )
        assertTrue(systemData.contains("widgets OFF"))
    }

    @Test
    fun `cleanResolved drops blank lines and keeps content`() {
        assertEquals("a\nb", ContextTemplates.cleanResolved("a\n\n   \nb", "a\n\n   \nb"))
        assertEquals("", ContextTemplates.cleanResolved("  \n\n ", "  \n\n "))
        assertEquals("a\nb", ContextTemplates.cleanResolved("a  \nb", "a  \nb"))
    }

    @Test
    fun `dangling labels are dropped but user data ending with a colon survives`() {
        val template = "- Allergies: {{ALLERGIES}}\n- {{GOAL}}\n{{MEMORY}}"
        val vars = PromptVariables(memoryBlock = "- [a1] my weekdays are:")
        val cleaned =
            ContextTemplates.cleanResolved(template, PromptVariables.resolve(template, vars))
        assertFalse(cleaned.contains("Allergies:"))
        assertFalse(cleaned.lines().any { it == "-" })
        // A stored fact may end with a colon of its own; it must survive every compose.
        assertTrue(cleaned.contains("- [a1] my weekdays are:"))
    }

    @Test
    fun `defaultFor maps every block`() {
        assertEquals(
            ContextTemplates.SYSTEM_DATA,
            ContextTemplates.defaultFor(ContextBlock.SYSTEM_DATA)
        )
        assertEquals(ContextTemplates.PROFILE, ContextTemplates.defaultFor(ContextBlock.PROFILE))
        assertEquals(ContextTemplates.MEMORY, ContextTemplates.defaultFor(ContextBlock.MEMORY))
        assertEquals(ContextTemplates.WEEKLY, ContextTemplates.defaultFor(ContextBlock.WEEKLY))
    }
}
