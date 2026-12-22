package app.frank.nutrition

import app.frank.context.sanitizeLine

object MemoryPromptComposer {

    /** The rendered block plus how many stored facts it actually carries. */
    data class Rendered(
        val text: String,
        val sentCount: Int,
        val totalCount: Int,
    )

    /**
     * Renders the fact lines; the surrounding instructions live once in
     * [app.frank.context.ContextTemplates] MEMORY so the composed system prompt
     * never carries them twice. Facts past [MAX_ITEMS] or the [MAX_TOTAL_LEN]
     * budget are dropped, so callers that show the stored list also read
     * [Rendered.sentCount] to surface that truncation.
     */
    fun render(memory: List<MemoryEntry>): Rendered {
        if (memory.isEmpty()) return Rendered("", 0, 0)
        var used = 0
        val lines = buildList {
            for (m in memory.take(MAX_ITEMS)) {
                val text = sanitize(m.text)
                if (text.isEmpty()) continue
                val line = "- [" + m.shortId + "] " + text
                if (used + line.length > MAX_TOTAL_LEN) break
                used += line.length + 1
                add(line)
            }
        }
        val text = if (lines.isEmpty()) "" else lines.joinToString("\n")
        return Rendered(text, lines.size, memory.size)
    }

    fun compose(memory: List<MemoryEntry>): String = render(memory).text

    /** Number of facts that actually reach the composed prompt for [memory]. */
    fun sentCount(memory: List<MemoryEntry>): Int = render(memory).sentCount

    private fun sanitize(value: String): String =
        sanitizeLine(value).replace(WS_RUN, " ").trim().take(MAX_VALUE_LEN)

    private val WS_RUN = Regex("\\s+")

    private const val MAX_VALUE_LEN = 500
    private const val MAX_ITEMS = 50
    private const val MAX_TOTAL_LEN = 4000
}
