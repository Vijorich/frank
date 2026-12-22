package app.frank.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.App
import app.frank.R
import app.frank.chatvm.ChatRuntime
import app.frank.chatvm.TurnRequest
import app.frank.context.ContextBlock
import app.frank.context.ContextUsage
import app.frank.context.counterFor
import app.frank.ui.AppAdaptiveSheet
import app.frank.ui.AppLoadingIndicator
import app.frank.ui.Dimens
import app.frank.ui.heading
import app.frank.ui.uiLocale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ContextInfoSheetDeps(
    val runtime: ChatRuntime,
    /** This chat's own persona: the context-usage sheet must account the same persona
     *  prompt the turn actually resolves (ChatRouter), not the global selection. */
    val chatPersonaId: String? = null,
    val usageDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    companion object {
        /** Production's one [ChatRuntime], read through the graph's accessor so the
         *  sheet accounts the same persona prompt and budgets the turn resolves. */
        fun fromGraph(chatPersonaId: String? = null): ContextInfoSheetDeps =
            ContextInfoSheetDeps(
                runtime = App.graph.chatRuntime,
                chatPersonaId = chatPersonaId,
            )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContextInfoSheet(
    messages: List<StoredMessage>,
    onDismiss: () -> Unit,
    /** Transcript revision: the counts depend on the transcript's content, not on
     *  the list instance a streamed token replaces. Callers with a fixed transcript
     *  (tests) leave it at 0. */
    revision: Long = 0L,
    /** True while a turn streams. The revision bumps on every token flush, so the
     *  first pass computes the opening snapshot and later flushes are skipped until
     *  the settle pass recomputes the final transcript. */
    streaming: Boolean = false,
    sessionSummary: String? = null,
    deps: ContextInfoSheetDeps = ContextInfoSheetDeps.fromGraph(),
) {
    val runtime = deps.runtime
    val systemPromptOn =
        runtime.chatSettings.systemPromptEnabled.collectAsStateWithLifecycle().value
    val maxTokensOverride =
        runtime.chatSettings.maxTokens.collectAsStateWithLifecycle().value
    val currentModel = runtime.modelSelection.current.collectAsStateWithLifecycle().value
    val connectionsList = runtime.registry.connections.collectAsStateWithLifecycle().value

    val contextSettings = runtime.contextSettings
    val systemDataOn =
        contextSettings.systemDataContextEnabled.collectAsStateWithLifecycle().value
    val profileOn =
        contextSettings.profileContextEnabled.collectAsStateWithLifecycle().value
    val memoryOn =
        contextSettings.memoryContextEnabled.collectAsStateWithLifecycle().value
    val weeklyOn =
        contextSettings.weeklyContextEnabled.collectAsStateWithLifecycle().value
    // The tool-group toggles gate what the request carries, so the sheet must count the
    // same set: an off group costs zero definitions here too.
    val householdToolsOn =
        runtime.chatSettings.householdTools.collectAsStateWithLifecycle().value
    val importExportToolsOn =
        runtime.chatSettings.importExportTools.collectAsStateWithLifecycle().value
    val healthReadsOn =
        runtime.chatSettings.healthReads.collectAsStateWithLifecycle().value

    // The rows label each figure as exact or approximate, which is the counter's
    // property, not the total's.
    val counter =
        remember(currentModel, connectionsList) { counterFor(currentModel, connectionsList) }

    // jtokkit BPE over the whole transcript is too heavy for composition: compute off
    // the main thread and keep numeric rows hidden until the first result lands.
    // Keyed on [revision], not on [messages]: a streamed token publishes a fresh list
    // instance whose structural equals walks every message, while the revision is one
    // Long. A live stream bumps the revision on every token flush, so only the sheet's
    // opening pass computes; the settle pass (streaming false) recomputes the final
    // transcript instead of running the BPE once per token.
    //
    // The account itself comes from [TurnRequest.usage] - the same call the warning
    // banner makes - so the two cannot report different totals for the same transcript.
    var usage by remember { mutableStateOf<ContextUsage?>(null) }
    LaunchedEffect(
        revision,
        streaming,
        currentModel,
        connectionsList,
        systemPromptOn,
        maxTokensOverride,
        systemDataOn,
        profileOn,
        memoryOn,
        weeklyOn,
        householdToolsOn,
        importExportToolsOn,
        healthReadsOn,
    ) {
        if (streaming && usage != null) return@LaunchedEffect
        usage = null
        usage = withContext(deps.usageDispatcher) {
            TurnRequest.usage(
                runtime = deps.runtime,
                chatPersonaId = deps.chatPersonaId,
                messages = messages,
                householdEnabled = householdToolsOn,
                importExport = importExportToolsOn,
                healthReads = healthReadsOn,
                memoryEnabled = memoryOn,
                systemPromptEnabled = systemPromptOn,
            )
        }
    }

    val currentUsage = usage

    AppAdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                stringResource(R.string.context_info_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = Dimens.space24, vertical = Dimens.space8)
                    .heading(),
            )

            if (currentUsage == null) {
                val loadingLabel = stringResource(R.string.loading_context_usage)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.space24, vertical = Dimens.space16)
                        .testTag("contextUsageLoading"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space16),
                ) {
                    AppLoadingIndicator(
                        Modifier.size(Dimens.progressIndicatorSize),
                        contentDescription = loadingLabel,
                    )
                    Text(loadingLabel, style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                ContextUsageHeader(
                    budget = currentUsage.budget,
                    percent = currentUsage.percent,
                    total = currentUsage.total,
                )
            }

            // The rolling fold TurnRunner maintains: shown so its presence and size
            // are inspectable, like every other prompt block (README promise).
            if (!sessionSummary.isNullOrBlank()) {
                Text(
                    stringResource(R.string.context_info_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .padding(horizontal = Dimens.space24, vertical = Dimens.space8)
                        .testTag("contextRowSummary"),
                )
                Text(
                    sessionSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Dimens.space24),
                )
            }

            Spacer(Modifier.height(Dimens.space16))

            if (currentUsage != null) {
                val blockTokens = currentUsage.blockTokens
                val imageCount = messages.sumOf { it.images.size }
                InfoRow(
                    stringResource(R.string.context_info_persona),
                    currentUsage.personaTokens,
                    approximate = !counter.isExact,
                    tag = "contextRowPersona",
                )
                InfoRow(
                    stringResource(R.string.context_info_system_data),
                    blockTokens.getValue(ContextBlock.SYSTEM_DATA),
                    approximate = !counter.isExact,
                    disabled = !systemPromptOn || !systemDataOn,
                    tag = "contextRowSystemData",
                )
                InfoRow(
                    stringResource(R.string.context_info_health_profile),
                    blockTokens.getValue(ContextBlock.PROFILE),
                    approximate = !counter.isExact,
                    disabled = !systemPromptOn || !profileOn,
                    tag = "contextRowProfile",
                )
                InfoRow(
                    stringResource(R.string.context_info_coach_memory),
                    blockTokens.getValue(ContextBlock.MEMORY),
                    approximate = !counter.isExact,
                    disabled = !systemPromptOn || !memoryOn,
                    tag = "contextRowMemory",
                )
                InfoRow(
                    stringResource(R.string.context_info_weekly_summary),
                    blockTokens.getValue(ContextBlock.WEEKLY),
                    approximate = !counter.isExact,
                    disabled = !systemPromptOn || !weeklyOn,
                    tag = "contextRowWeekly",
                )
                val userCount = messages.count { it.role == "user" }
                val assistantCount = messages.count { it.role == "assistant" }
                val toolCount = messages.count { it.role == "tool" }
                InfoRow(
                    stringResource(R.string.context_info_user_messages),
                    currentUsage.userTokens,
                    detail = pluralStringResource(R.plurals.chat_msg_count, userCount, userCount),
                    approximate = !counter.isExact,
                    tag = "contextRowUser",
                )
                InfoRow(
                    stringResource(R.string.context_info_assistant),
                    currentUsage.assistantTokens,
                    detail = pluralStringResource(
                        R.plurals.chat_msg_count,
                        assistantCount,
                        assistantCount
                    ),
                    approximate = !counter.isExact,
                    tag = "contextRowAssistant",
                )
                InfoRow(
                    stringResource(R.string.context_info_tool_results),
                    currentUsage.toolResultTokens,
                    detail = pluralStringResource(R.plurals.chat_msg_count, toolCount, toolCount),
                    approximate = !counter.isExact,
                    tag = "contextRowTools",
                )
                InfoRow(
                    stringResource(R.string.context_info_tool_defs),
                    currentUsage.toolDefsTokens,
                    approximate = !counter.isExact,
                    tag = "contextRowToolDefs",
                )
                InfoRow(
                    stringResource(R.string.context_info_images),
                    currentUsage.imageTokens,
                    detail = pluralStringResource(
                        R.plurals.context_info_image_count,
                        imageCount,
                        imageCount
                    ),
                    approximate = !counter.isExact,
                    tag = "contextRowImages",
                )
            }
            val lastActualUsage =
                remember(messages) { messages.lastOrNull { it.usage != null }?.usage }
            if (lastActualUsage != null) {
                InfoRow(
                    stringResource(R.string.context_info_actual_usage),
                    lastActualUsage.totalInputTokens,
                    detail = actualUsageDetail(lastActualUsage),
                    tag = "contextRowActualUsage",
                )
            }
            // Billed at the selected model's price across the whole session; chats that
            // switched models mid-way are still estimated at this model. Labelled an
            // estimate — the token counts are real, the price table may be stale.
            val selectedModelId = (currentModel as? app.frank.models.ModelRef.Cloud)?.modelId
            val sessionCost = remember(messages, selectedModelId) {
                selectedModelId?.let { id ->
                    app.frank.models.ModelPrices.sessionCostUsd(
                        id,
                        messages.mapNotNull { it.usage },
                    )
                }
            }
            if (sessionCost != null && sessionCost > 0.0) {
                // The template carries the currency sign; formatUsd returns the bare
                // number in the app language. A cost below the 4-digit resolution would
                // round to "$0.0000", so it is shown as a bound instead.
                val belowResolution = sessionCost < 0.00005
                val locale = uiLocale()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.space24, vertical = Dimens.space8)
                        .testTag("contextRowCost"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.coach_cost_session),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(
                            if (belowResolution) R.string.coach_cost_estimate_below
                            else R.string.coach_cost_estimate,
                            app.frank.models.ModelPrices.formatUsd(
                                if (belowResolution) 0.0001 else sessionCost,
                                locale,
                            )
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            Spacer(Modifier.height(Dimens.space24))

            Text(
                stringResource(R.string.context_info_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Dimens.space24, vertical = Dimens.space16),
            )
        }
    }
}

@Composable
private fun actualUsageDetail(usage: MessageUsage): String? =
    listOfNotNull(
        if (usage.cachedReadTokens > 0) {
            stringResource(R.string.context_info_actual_cached, usage.cachedReadTokens)
        } else {
            null
        },
        if (usage.cacheWriteTokens > 0) {
            stringResource(R.string.context_info_actual_cache_write, usage.cacheWriteTokens)
        } else {
            null
        },
        if (usage.outputTokens > 0) {
            stringResource(R.string.context_info_actual_out, usage.outputTokens)
        } else {
            null
        },
    ).joinToString(" · ").ifBlank { null }
