package app.frank.chatvm

import app.frank.llm.ToolDef

/** The user-toggled nutrition tool subgroups (see [ChatSettings]).
 *
 *  One definition, used by both the request builder ([ToolRound.toolDefs]) and the
 *  executor gate ([ToolRound.tools] / [CompositeToolExecutor]): a name hidden by its
 *  group disappears from the request AND stops executing, so a hallucinated call for a
 *  group the user turned off lands on the unknown-tool error instead of running behind
 *  their back. Names are wire identifiers, so they are pinned by
 *  ToolSchemasPinningTest, not restated in UI copy. */
internal object ToolGroups {

    /** bulk_import_meals + export_all_data: rare, large, one-off data moves. */
    val IMPORT_EXPORT: Set<String> = setOf("bulk_import_meals", "export_all_data")

    /** Health Connect activity reads: only meaningful once the user connects it. */
    val HEALTH_READS: Set<String> = setOf("get_activity_summary", "get_energy_expenditure")

    /** Coach-memory read/write: hidden (and refused) when the Coach memory context
     *  block is off, so "off" means the coach cannot read or change memory at all. */
    val MEMORY: Set<String> = setOf(
        "remember_fact",
        "update_fact",
        "forget_fact",
        "list_memories",
    )

    /** Tools no toggle may hide: other tool descriptions point at them
     *  (get_current_time from log_meal, set_timezone, set_widget_display). */
    val ALWAYS_VISIBLE: Set<String> = setOf(
        "get_current_time",
        "set_timezone",
        "set_widget_display",
    )

    fun isHidden(
        name: String,
        importExport: Boolean,
        healthReads: Boolean,
        memoryEnabled: Boolean = true,
    ): Boolean =
        (!importExport && name in IMPORT_EXPORT) ||
            (!healthReads && name in HEALTH_READS) ||
            (!memoryEnabled && name in MEMORY)

    fun filter(
        defs: List<ToolDef>,
        importExport: Boolean,
        healthReads: Boolean,
        memoryEnabled: Boolean = true,
    ): List<ToolDef> = defs.filterNot { isHidden(it.function.name, importExport, healthReads, memoryEnabled) }

    /**
     * The request's tool list: the nutrition definitions minus the toggled-off subgroups,
     * plus the kitchen group when its toggle is on.
     *
     * One assembler for the turn ([TurnRequest.toolDefs]) and for the token account
     * ([TurnRequest.usage]): the sheet counts the definitions the request carries, not a
     * second list that drifts from it.
     *
     * [householdDefs] is a lambda so a disabled kitchen group costs no enumeration - the
     * caller decides whether a failing registry degrades or throws.
     */
    fun defsFor(
        nutrition: List<ToolDef>,
        householdDefs: () -> List<ToolDef>,
        importExport: Boolean,
        healthReads: Boolean,
        householdEnabled: Boolean,
        memoryEnabled: Boolean = true,
    ): List<ToolDef> = buildList {
        addAll(filter(nutrition, importExport = importExport, healthReads = healthReads, memoryEnabled = memoryEnabled))
        if (householdEnabled) addAll(householdDefs())
    }
}
