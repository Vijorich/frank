package app.frank.context

import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.llm.ToolDef
import app.frank.models.ModelRef
import kotlin.math.roundToInt

const val CONTEXT_WARNING_PERCENT = 80

fun counterFor(
    current: ModelRef?,
    connections: List<Pair<ProviderConnection, ConnectionStatus>>,
): TokenCounter = when (current) {
    null -> TokenCounter.approximate()
    is ModelRef.Cloud -> {
        val kind = connections.firstOrNull { it.first.id == current.connId }?.first?.kind
        if (kind != null) TokenCounter.forCloud(
            current.modelId,
            kind
        ) else TokenCounter.approximate()
    }
}

data class ContextUsage(
    val personaTokens: Int,
    val blockTokens: Map<ContextBlock, Int>,
    val userTokens: Int,
    val assistantTokens: Int,
    val toolResultTokens: Int,
    val toolDefsTokens: Int,
    val imageTokens: Int,
    val total: Int,
    val budget: Int?,
    val percent: Int?,
)

data class ContextUsageMessage(
    val role: String,
    val text: String,
    val imageCount: Int,
    /** The message's image strings (data URLs), for the header-based per-image
     *  estimate — the same one the wire-estimate in MessageMapper uses. */
    val images: List<String> = emptyList(),
)

/** The context blocks whose toggle is on, read live from [settings]; null settings
 *  (previews, tests without stores) counts every block. */
fun enabledBlocksOf(settings: ContextSettings?): Set<ContextBlock> =
    if (settings == null) {
        ContextBlock.entries.toSet()
    } else {
        ContextBlock.entries.filterTo(HashSet()) { block ->
            when (block) {
                ContextBlock.SYSTEM_DATA -> settings.systemDataContextEnabled.value
                ContextBlock.PROFILE -> settings.profileContextEnabled.value
                ContextBlock.MEMORY -> settings.memoryContextEnabled.value
                ContextBlock.WEEKLY -> settings.weeklyContextEnabled.value
            }
        }
    }

fun computeContextUsage(
    counter: TokenCounter,
    personaPrompt: String,
    templates: Map<ContextBlock, String>,
    vars: PromptVariables,
    messages: List<ContextUsageMessage>,
    toolDefs: List<ToolDef>,
    budget: Int?,
    /** The blocks the user's context settings enable. [composedBlockTexts] drops the ones
     *  with nothing to say, so the sheet matches the wire instead of counting a stored
     *  template the prompt composer skips. */
    enabledBlocks: Set<ContextBlock> = ContextBlock.entries.toSet(),
): ContextUsage {
    val personaTokens = counter.count(personaPrompt)    // Counted from the composed text itself, never from the templates: the count and the
    // request cross the same seam, so an enabled-but-empty block cannot be reported as
    // tokens the model never receives.
    val composedTokens = composedBlockTexts(templates, vars, enabledBlocks)
        .associate { (block, text) -> block to counter.count(text) }
    val blockTokens = ContextBlock.entries.associateWith { composedTokens[it] ?: 0 }
    var userTokens = 0
    var assistantTokens = 0
    var toolResultTokens = 0
    var imageCount = 0
    for (message in messages) {
        when (message.role) {
            "user" -> userTokens += counter.count(message.text)
            // MessageMapper.toApi sends assistant text and tool calls only; the
            // visible reasoning transcript is not sent, while provider-signed
            // Anthropic thinking blocks replayed on tool calls ride the tool-call
            // payload and are excluded from this text-only estimate (like
            // tool-call arguments).
            "assistant" -> assistantTokens += counter.count(message.text)
            "tool" -> toolResultTokens += counter.count(message.text)
        }
        imageCount += message.imageCount
    }
    // Header-based per-image estimate (the OpenAI w*h/750 + overhead approximation
    // read off the image bytes) — the SAME estimate MessageMapper applies on the
    // wire path, so the sheet's numbers cannot disagree with the trimmer's. A string
    // that is not a parseable data URL falls back to the flat per-image constant;
    // a message carrying only a count (no image strings) falls back to flat × count.
    val imageTokens = messages.sumOf { message ->
        if (message.images.isNotEmpty()) {
            message.images.filter { it.isNotBlank() }
                .sumOf { counter.imageTokensFromDataUrl(it) }
        } else {
            counter.imageTokens(message.imageCount)
        }
    }
    val toolDefsTokens = counter.toolDefTokens(toolDefs)
    val total = personaTokens + blockTokens.values.sum() +
        userTokens + assistantTokens + toolResultTokens + toolDefsTokens + imageTokens
    // Rounded, not truncated, like every other percent in the UI (the ring and macro
    // captions): a 79.6 % load must not read "79 %" and hide that the 80 % warning
    // is about to fire. A non-positive budget has no percentage to report, and dividing
    // by it would produce NaN, which roundToInt rejects.
    val percent = budget?.takeIf { it > 0 }
        ?.let { ((total.toFloat() / it) * 100).roundToInt().coerceIn(0, 100) }
    return ContextUsage(
        personaTokens = personaTokens,
        blockTokens = blockTokens,
        userTokens = userTokens,
        assistantTokens = assistantTokens,
        toolResultTokens = toolResultTokens,
        toolDefsTokens = toolDefsTokens,
        imageTokens = imageTokens,
        total = total,
        budget = budget,
        percent = percent,
    )
}

fun shouldWarnContext(usage: ContextUsage): Boolean {
    val percent = usage.percent ?: return false
    return percent >= CONTEXT_WARNING_PERCENT
}
