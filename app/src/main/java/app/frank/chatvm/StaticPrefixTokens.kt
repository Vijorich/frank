package app.frank.chatvm

import app.frank.llm.ToolDef

/**
 * The static-prefix token count of one turn: the composed system prompt plus every tool
 * definition, tokenized once per turn instead of once per round.
 *
 * The memo is keyed by BOTH inputs, not by the turn alone. Before this, only the first
 * round was counted: a mid-turn `remember_fact` or a weekly-snapshot refresh rewrites
 * the prompt (and a toggled group changes the tool set), leaving the history trimmer to
 * size the request against a count that no longer describes the request.
 */
internal class StaticPrefixTokens {

    private var tokens = 0
    private var prompt: String? = null
    private var toolNames: List<String> = emptyList()

    /** The turn owner starts each turn fresh: nothing carries across user messages. */
    fun reset() {
        tokens = 0
        prompt = null
        toolNames = emptyList()
    }

    /** [compute] runs only when nothing was counted yet or one of the inputs changed;
     *  the comparison itself is a string check plus a name-list check. */
    suspend fun count(
        promptText: String,
        defs: List<ToolDef>,
        compute: suspend (String, List<ToolDef>) -> Int,
    ): Int {
        val names = defs.map { it.function.name }
        if (tokens == 0 || promptText != prompt || names != toolNames) {
            tokens = compute(promptText, defs)
            prompt = promptText
            toolNames = names
        }
        return tokens
    }
}
