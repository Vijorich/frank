package app.frank.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.R
import app.frank.chatvm.ChatRuntime
import app.frank.context.ContextSettings
import app.frank.health.ActivityLevel
import app.frank.health.DietStyle
import app.frank.health.GoalDirection
import app.frank.health.Sex
import app.frank.health.activityLabelRes
import app.frank.health.dietStyleLabelRes
import app.frank.health.goalLabelRes
import app.frank.health.sexLabelRes
import app.frank.nutrition.MemoryPromptComposer
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.WeightStats
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.formatWeight
import app.frank.nutrition.maxByLoggedAt
import app.frank.nutrition.unitLabels
import app.frank.ui.AppTextButton
import app.frank.ui.Dimens
import app.frank.ui.LabelValueRow
import app.frank.ui.uiLocale
import java.time.LocalDate

internal data class KnowledgeSectionHeaderSpec(
    val title: String,
    val actionLabel: String? = null,
    val actionTag: String? = null,
    val onAction: (() -> Unit)? = null,
    val tag: String,
)

/**
 * The shared "What the coach knows" content, hosted by the chat overflow sheet.
 * Content only: the host owns the scroll/sheet wrapper, the "What the coach knows"
 * title and its own section-header primitive (so each screen keeps one gutter
 * owner).
 */
@Composable
internal fun CoachKnowledgeContent(
    runtime: ChatRuntime,
    modifier: Modifier = Modifier,
    chatPersonaId: String? = null,
    horizontalPadding: Dp = Dimens.space24,
    onOpenProfile: () -> Unit = {},
    onOpenGoals: () -> Unit = {},
    onOpenMemory: () -> Unit = {},
    onOpenContextInfo: () -> Unit = {},
) {
    val profile = runtime.healthProfileRepo.profile.collectAsStateWithLifecycle().value
    val goals = runtime.nutritionRepo.goals.collectAsStateWithLifecycle().value
    val memory = runtime.nutritionRepo.memory.collectAsStateWithLifecycle().value
    // The sheet mirrors the app's unit preferences, not fixed cm/kg, and reads the
    // values from their flows so a settings or weight change re-renders the rows.
    val locale = uiLocale()
    val labels = unitLabels()
    val settings = runtime.nutritionRepo.settings.collectAsStateWithLifecycle().value
    val lengthUnit = NutritionFormats.lengthUnit(settings.lengthUnit, locale)
    val weightUnit = settings.weightUnit ?: "kg"
    val weights = runtime.nutritionRepo.weight.collectAsStateWithLifecycle().value
    val latestWeightG = weights.maxByLoggedAt { it.loggedAtIso }?.weightG
    val diaryZone = runtime.nutritionRepo.zone()
    val contextSettings = runtime.contextSettings
    val systemPromptOn =
        runtime.chatSettings.systemPromptEnabled.collectAsStateWithLifecycle().value
    val blocks = blockEnabledFlags(contextSettings)
    val personas = runtime.personaRepo.personas.collectAsStateWithLifecycle().value
    val selectedPersonaId = runtime.personaRepo.selected.collectAsStateWithLifecycle().value
    // Same resolution the chat uses: a chat's own persona when it still exists,
    // else the current default selection for new chats.
    val activePersona = remember(personas, selectedPersonaId, chatPersonaId) {
        chatPersonaId?.let { runtime.personaRepo.find(it) } ?: runtime.personaRepo.current()
    }

    Column(modifier.fillMaxWidth()) {
        KnowledgeRow(
            stringResource(R.string.knowledge_active_persona),
            "${activePersona.emoji} ${activePersona.name}",
            horizontalPadding,
            Modifier.testTag("knowledgeActivePersona"),
        )

        if (!profile.isEmpty) {
            DefaultKnowledgeSectionHeader(
                KnowledgeSectionHeaderSpec(
                    title = stringResource(R.string.context_info_health_profile),
                    actionLabel = stringResource(R.string.action_edit),
                    actionTag = "knowledgeEditProfile",
                    onAction = onOpenProfile,
                    tag = "knowledgeSectionProfile",
                ),
                horizontalPadding,
            )
            if (profile.name.isNotBlank()) {
                KnowledgeRow(stringResource(R.string.profile_name), profile.name, horizontalPadding)
            }
            // What the model is told: the age computed from the birth date in
            // the diary zone, matching the AGE prompt variable.
            profile.ageAt(LocalDate.now(diaryZone))?.let {
                KnowledgeRow(
                    stringResource(R.string.profile_age),
                    it.toString(),
                    horizontalPadding,
                )
            }
            profile.sex?.let { sex ->
                KnowledgeRow(stringResource(R.string.profile_sex), sexLabel(sex), horizontalPadding)
            }
            profile.heightCm?.let { cm ->
                KnowledgeRow(
                    stringResource(R.string.profile_height),
                    NutritionFormats.formatHeightRuler(
                        NutritionFormats.heightRulerValue(cm, lengthUnit),
                        lengthUnit,
                        locale,
                        labels,
                    ),
                    horizontalPadding,
                )
            }
            latestWeightG?.let {
                KnowledgeRow(
                    stringResource(R.string.profile_weight),
                    formatWeight(it, weightUnit, locale, labels, settings.weightPrecision),
                    horizontalPadding,
                )
            }
            if (profile.heightCm != null && latestWeightG != null) {
                WeightStats.bmi(latestWeightG, profile.heightCm.toDouble())?.let { bmi ->
                    KnowledgeRow(
                        stringResource(R.string.knowledge_bmi),
                        formatQuantity(bmi, locale, decimals = 1),
                        horizontalPadding,
                        Modifier.testTag("knowledgeBmi"),
                    )
                }
            }
            profile.activityLevel?.let {
                KnowledgeRow(stringResource(R.string.profile_activity), activityLabel(it), horizontalPadding)
            }
            profile.goalDirection?.let {
                KnowledgeRow(stringResource(R.string.profile_goal), goalLabel(it), horizontalPadding)
            }
            profile.dietStyle?.let {
                KnowledgeRow(stringResource(R.string.profile_diet), dietLabel(it), horizontalPadding)
            }
            profile.allergies.takeIf { it.isNotEmpty() }?.let {
                KnowledgeRow(
                    stringResource(R.string.profile_allergies),
                    it.joinToString(", "),
                    horizontalPadding,
                )
            }
            profile.diseases.takeIf { it.isNotEmpty() }?.let {
                KnowledgeRow(
                    stringResource(R.string.profile_diseases),
                    it.joinToString(", "),
                    horizontalPadding,
                )
            }
            profile.likedFoods.takeIf { it.isNotEmpty() }?.let {
                KnowledgeRow(
                    stringResource(R.string.profile_liked_foods),
                    it.joinToString(", "),
                    horizontalPadding,
                )
            }
            profile.dislikedFoods.takeIf { it.isNotEmpty() }?.let {
                KnowledgeRow(
                    stringResource(R.string.profile_disliked_foods),
                    it.joinToString(", "),
                    horizontalPadding,
                )
            }
            Spacer(Modifier.height(Dimens.space16))
        }

        if (!goals.isEmpty) {
            DefaultKnowledgeSectionHeader(
                KnowledgeSectionHeaderSpec(
                    title = stringResource(R.string.knowledge_goals_title),
                    actionLabel = stringResource(R.string.action_edit),
                    actionTag = "knowledgeEditGoals",
                    onAction = onOpenGoals,
                    tag = "knowledgeSectionGoals",
                ),
                horizontalPadding,
            )
            goals.dailyCalories?.let {
                KnowledgeRow(
                    stringResource(R.string.knowledge_goal_calories),
                    stringResource(R.string.value_kcal, formatQuantity(it, locale, decimals = 0)),
                    horizontalPadding,
                )
            }
            goals.dailyProteinG?.let {
                KnowledgeRow(
                    stringResource(R.string.knowledge_goal_protein),
                    stringResource(R.string.value_grams, formatQuantity(it, locale, decimals = 1)),
                    horizontalPadding,
                )
            }
            // Water is opt-in: its goal row is hidden while tracking is off.
            if (settings.waterTrackingEnabled) {
                goals.dailyWaterMl?.let {
                    KnowledgeRow(
                        stringResource(R.string.knowledge_goal_water),
                        stringResource(R.string.value_ml, it.toString()),
                        horizontalPadding,
                    )
                }
            }
            goals.targetWeightG?.let {
                KnowledgeRow(
                    stringResource(R.string.knowledge_goal_target_weight),
                    formatWeight(it, weightUnit, locale, labels, settings.weightPrecision),
                    horizontalPadding,
                )
            }
            Spacer(Modifier.height(Dimens.space16))
        }

        if (memory.isNotEmpty()) {
            DefaultKnowledgeSectionHeader(
                KnowledgeSectionHeaderSpec(
                    title = stringResource(R.string.memory_title),
                    actionLabel = stringResource(R.string.knowledge_manage),
                    actionTag = "knowledgeManageMemory",
                    onAction = onOpenMemory,
                    tag = "knowledgeSectionMemory",
                ),
                horizontalPadding,
            )
            Text(
                pluralStringResource(R.plurals.knowledge_facts, memory.size, memory.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = horizontalPadding),
            )
            val sentCount = MemoryPromptComposer.sentCount(memory)
            if (sentCount < memory.size) {
                Spacer(Modifier.height(Dimens.space4))
                Text(
                    stringResource(
                        R.string.memory_prompt_limited,
                        sentCount,
                        memory.size,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier
                        .padding(horizontal = horizontalPadding)
                        .testTag("knowledgeMemoryLimited"),
                )
            }
            Spacer(Modifier.height(Dimens.space4))
            // Capped for compactness in the sheet; the sheet links to
            // CoachMemoryScreen for the full editable list.
            memory.take(10).forEachIndexed { index, entry ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPadding, vertical = Dimens.space4)
                        .testTag("knowledgeFact$index"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        entry.text,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(Dimens.space8))
                    Text(
                        stringResource(
                            if (entry.createdByUser) R.string.memory_source_you
                            else R.string.memory_source_coach,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(Dimens.space16))
        }

        DefaultKnowledgeSectionHeader(
            KnowledgeSectionHeaderSpec(
                title = stringResource(R.string.knowledge_blocks_title),
                tag = "knowledgeSectionBlocks",
            ),
            horizontalPadding,
        )
        SettingsRow(
            stringResource(R.string.context_info_sys_prompt_toggle),
            systemPromptOn,
            tag = "knowledgeBlockSystemPrompt",
            horizontalPadding = horizontalPadding,
        )
        SettingsRow(
            stringResource(R.string.context_info_system_data),
            blocks.systemData,
            tag = "knowledgeBlockSystemData",
            horizontalPadding = horizontalPadding,
        )
        SettingsRow(
            stringResource(R.string.context_info_health_profile),
            blocks.profile,
            tag = "knowledgeBlockProfile",
            horizontalPadding = horizontalPadding,
        )
        SettingsRow(
            stringResource(R.string.context_info_coach_memory),
            blocks.memory,
            tag = "knowledgeBlockMemory",
            horizontalPadding = horizontalPadding,
        )
        SettingsRow(
            stringResource(R.string.context_info_weekly_summary),
            blocks.weekly,
            tag = "knowledgeBlockWeekly",
            horizontalPadding = horizontalPadding,
        )
        AppTextButton(
            onClick = onOpenContextInfo,
            modifier = Modifier
                .padding(horizontal = horizontalPadding)
                .testTag("knowledgeOpenContextInfo"),
        ) { Text(stringResource(R.string.context_info_title)) }
    }
}

@Composable
private fun DefaultKnowledgeSectionHeader(
    spec: KnowledgeSectionHeaderSpec,
    horizontalPadding: Dp,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = Dimens.space4)
            .semantics { this.heading() }
            .testTag(spec.tag),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(spec.title, style = MaterialTheme.typography.titleSmall)
        val actionLabel = spec.actionLabel
        val actionTag = spec.actionTag
        val onAction = spec.onAction
        if (actionLabel != null && onAction != null && actionTag != null) {
            AppTextButton(
                onClick = onAction,
                modifier = Modifier.testTag(actionTag),
            ) { Text(actionLabel) }
        }
    }
}

private data class BlockFlags(
    val systemData: Boolean,
    val profile: Boolean,
    val memory: Boolean,
    val weekly: Boolean,
)

@Composable
private fun blockEnabledFlags(settings: ContextSettings): BlockFlags =
    BlockFlags(
        systemData = settings.systemDataContextEnabled.collectAsStateWithLifecycle().value,
        profile = settings.profileContextEnabled.collectAsStateWithLifecycle().value,
        memory = settings.memoryContextEnabled.collectAsStateWithLifecycle().value,
        weekly = settings.weeklyContextEnabled.collectAsStateWithLifecycle().value,
    )

@Composable
private fun KnowledgeRow(
    label: String,
    value: String,
    horizontalPadding: Dp,
    modifier: Modifier = Modifier,
) {
    LabelValueRow(
        label = label,
        value = value,
        valueMaxLines = 2,
        modifier = modifier,
        horizontalPadding = horizontalPadding,
    )
}

@Composable
private fun sexLabel(sex: Sex): String = stringResource(sexLabelRes(sex))

@Composable
private fun activityLabel(level: ActivityLevel): String = stringResource(activityLabelRes(level))

@Composable
private fun goalLabel(direction: GoalDirection): String = stringResource(goalLabelRes(direction))

@Composable
private fun dietLabel(style: DietStyle): String = stringResource(dietStyleLabelRes(style))
