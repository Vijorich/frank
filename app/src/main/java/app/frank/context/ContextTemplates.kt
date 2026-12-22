package app.frank.context

enum class ContextBlock { SYSTEM_DATA, PROFILE, MEMORY, WEEKLY }

internal fun templatesOf(settings: ContextSettings?): Map<ContextBlock, String> = mapOf(
    ContextBlock.SYSTEM_DATA to (settings?.systemDataTemplate?.value
        ?: ContextTemplates.SYSTEM_DATA),
    ContextBlock.PROFILE to (settings?.profileTemplate?.value ?: ContextTemplates.PROFILE),
    ContextBlock.MEMORY to (settings?.memoryTemplate?.value ?: ContextTemplates.MEMORY),
    ContextBlock.WEEKLY to (settings?.weeklyTemplate?.value ?: ContextTemplates.WEEKLY),
)

object ContextTemplates {

    /** Runaway-paste guard on user-authored prompt templates; trim, don't reject. */
    const val MAX_TEMPLATE_LENGTH = 8_000

    val SYSTEM_DATA: String = """
        Today is {{DATE}} (local date; use local time in answers and logs).
        Time zone: {{TIMEZONE}}.
        Locale: {{LOCALE}}.
        {{WIDGETS_STATUS}}
    """.trimIndent()

    val PROFILE: String = """
        About the user (from their health profile):
        - Name: {{USERNAME}}
        - Age: {{AGE}}
        - Height: {{HEIGHT_CM}} cm, Weight: {{WEIGHT_KG}} kg
        - BMI: {{BMI}}
        - Biological sex: {{SEX}}
        - Activity level: {{ACTIVITY_LEVEL}}
        - {{GOAL}}
        - Diet: {{DIET}}
        - Allergies: {{ALLERGIES}}
        - Health conditions: {{HEALTH_CONDITIONS}}
        - Foods they like: {{LIKED_FOODS}}
        - Foods they dislike: {{DISLIKED_FOODS}}
        Do not invent or assume details not listed here.
    """.trimIndent()

    val MEMORY: String = """
        What the coach remembers about the user (stored with remember_fact/update_fact; the user sees and edits this list). Treat these facts as true without re-asking. Remember only durable facts — preferences, routines, constraints and context the user wants carried forward — never single meals, daily numbers or passing remarks. Write each fact as one short self-contained sentence that makes sense on its own. If a fact already exists, update it with update_fact using the bracketed id instead of adding a duplicate; drop outdated facts with forget_fact. Allergies and medical conditions belong in the health profile, not here.
        {{MEMORY}}
    """.trimIndent()

    val WEEKLY: String = """
        Current weekly nutrition summary (computed locally from the user's nutrition log; this is a compact digest — per-day detail is available from get_nutrition_report):
        {{WEEKLY_SNAPSHOT}}
    """.trimIndent()

    fun defaultFor(block: ContextBlock): String = when (block) {
        ContextBlock.SYSTEM_DATA -> SYSTEM_DATA
        ContextBlock.PROFILE -> PROFILE
        ContextBlock.MEMORY -> MEMORY
        ContextBlock.WEEKLY -> WEEKLY
    }

    /** Tidies a resolved template: drops blank lines and the bullet lines whose only
     *  content was a placeholder that resolved to nothing ("- Allergies:", or a bare
     *  "-" from an empty {{GOAL}}) — a partial profile must not invite comments on
     *  "missing" fields.
     *
     *  [template] is the raw text [resolved] came from, and the dangling labels are
     *  derived from IT — never from the resolved text. A stored memory fact may end
     *  with a colon of its own ("- [abc123] my weekdays are:"), and dropping it here
     *  would hide user data from every composed prompt while the Memory UI still
     *  shows it as remembered. */
    fun cleanResolved(template: String, resolved: String): String {
        val dangling = mutableSetOf<String>()
        var bareBullet = false
        for (line in template.lines()) {
            val m = LABELED_PLACEHOLDER.matchEntire(line.trim()) ?: continue
            if (m.groupValues[1].isBlank()) bareBullet =
                true else dangling += "- " + m.groupValues[1].trim()
        }
        return resolved.lines()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .filterNot { (bareBullet && it == "-") || it in dangling }
            .joinToString("\n")
    }

    /** Matches a bullet line whose whole value is one placeholder: "- Label: {{VAR}}"
     *  (group 1 = "Label:") or "- {{VAR}}" (group 1 empty). */
    private val LABELED_PLACEHOLDER = Regex("""^-\s+((?:.*?:\s*)?)\{\{\s*\w+\s*\}\}$""")
}
