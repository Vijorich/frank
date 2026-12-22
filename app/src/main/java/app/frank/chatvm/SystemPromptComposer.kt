package app.frank.chatvm

import app.frank.context.ContextBlock
import app.frank.context.PromptVariables
import app.frank.context.composedBlockTexts

object SystemPromptComposer {

    /**
     * The blocks appended after the persona prompt, joined in wire order.
     *
     * Which blocks survive and how each renders live in [composedBlockTexts], shared with
     * the context sheet's token account: the sheet can only ever count what this sends.
     */
    fun compose(
        templates: Map<ContextBlock, String>,
        vars: PromptVariables,
        enabled: Set<ContextBlock>,
    ): String = composedBlockTexts(templates, vars, enabled)
        .joinToString("\n\n") { (_, text) -> text }
}
