package app.frank.context

/**
 * The context blocks the system prompt actually carries, resolved and cleaned, in wire
 * order.
 *
 * One function for the wire ([app.frank.chatvm.SystemPromptComposer]) and for the token
 * account ([computeContextUsage]): a block that is enabled but has nothing to say is
 * dropped here, so the context sheet cannot report tokens for a header the request never
 * carries.
 */
fun composedBlockTexts(
    templates: Map<ContextBlock, String>,
    vars: PromptVariables,
    enabled: Set<ContextBlock>,
): List<Pair<ContextBlock, String>> = BLOCK_ORDER
    .filter { it in enabled && hasContent(it, vars) }
    .mapNotNull { block ->
        val template = templates[block] ?: ContextTemplates.defaultFor(block)
        ContextTemplates.cleanResolved(template, PromptVariables.resolve(template, vars))
            .ifBlank { null }
            ?.let { text -> block to text }
    }

/**
 * Ordering inside the composed system prompt (after the persona): cache-stable
 * blocks first, volatile last. Comprehension order does not depend on it, but a
 * provider's prefix cache does: everything before the first changed byte stays
 * cached, and SYSTEM_DATA (the date) is the only block that goes stale without
 * any user action, so it goes last.
 */
private val BLOCK_ORDER = listOf(
    ContextBlock.PROFILE,
    ContextBlock.MEMORY,
    ContextBlock.WEEKLY,
    ContextBlock.SYSTEM_DATA,
)

/**
 * A block whose template would render inert on the current data: an empty memory list or
 * an all-empty profile would otherwise ship a header with no facts under it.
 */
private fun hasContent(block: ContextBlock, vars: PromptVariables): Boolean = when (block) {
    ContextBlock.MEMORY -> vars.memoryBlock.isNotBlank()
    ContextBlock.PROFILE -> hasProfileData(vars)
    else -> true
}

private fun hasProfileData(vars: PromptVariables): Boolean =
    vars.username.isNotBlank() || vars.age != null || vars.heightCm != null || vars.weightKg != null ||
        vars.sex.isNotBlank() || vars.activityLevel.isNotBlank() || vars.goalSentence != null ||
        vars.targetWeightKg != null || vars.diet.isNotBlank() || vars.allergies.isNotEmpty() ||
        vars.healthConditions.isNotEmpty() || vars.likedFoods.isNotEmpty() ||
        vars.dislikedFoods.isNotEmpty()
