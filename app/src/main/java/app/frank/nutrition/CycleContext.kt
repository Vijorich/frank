package app.frank.nutrition

/**
 * Read-only opt-in cycle context for the coach's insight lines. Wired from the
 * Health Connect prefs that own the stored dates; an unwired or opted-out app
 * reports nothing. Nutrition owns this port so the repository does not depend
 * on the Health Connect package, and the prefs implement it.
 */
interface CycleContext {
    /** Period starts (YYYY-MM-DD, ascending). Empty = tracking off or no data. */
    fun periodStarts(): List<String>

    /** Flow entries ("YYYY-MM-DD|level", ascending). Empty = no flow log. */
    fun flowLog(): List<String>

    companion object {
        val Empty: CycleContext = object : CycleContext {
            override fun periodStarts(): List<String> = emptyList()
            override fun flowLog(): List<String> = emptyList()
        }
    }
}
