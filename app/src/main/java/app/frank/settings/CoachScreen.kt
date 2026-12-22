package app.frank.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.R
import app.frank.chatvm.ChatSettings
import app.frank.context.ContextBlock
import app.frank.context.ContextTemplates
import app.frank.health.formatDecimal
import app.frank.nutrition.parseLocalizedNumber
import app.frank.ui.AppButton
import app.frank.ui.AppIconButton
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.AppTextFieldSize
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveFormRow
import app.frank.ui.ExpressiveListItemModel
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.ExpressiveStackedList
import app.frank.ui.ExpressiveToggleItem
import app.frank.ui.screenGutter
import app.frank.ui.SectionHeader
import app.frank.ui.StackedListItemPosition
import app.frank.ui.WriteFailureBanner
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.drop

@Composable
fun CoachScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onOpenPersonas: () -> Unit = {},
    onOpenCoachMemory: () -> Unit = {},
    deps: CoachScreenDeps = CoachScreenDeps.fromGraph(),
    vm: CoachViewModel = viewModel(initializer = { CoachViewModel(deps, createSavedStateHandle()) }),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val customSuggestions by deps.chatSettings.customSuggestions.collectAsStateWithLifecycle()
    var suggestionsOpen by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_coach_section)) },
                navigationIcon = {
                    AppIconButton(onClick = onBack) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            CoachContent(
                state = state,
                onOpenPersonas = onOpenPersonas,
                onOpenCoachMemory = onOpenCoachMemory,
                onEditSuggestions = { suggestionsOpen = true },
                onSetSystemPrompt = vm::setSystemPrompt,
                onSetHouseholdTools = vm::setHouseholdTools,
                onSetImportExportTools = vm::setImportExportTools,
                onSetHealthReads = vm::setHealthReads,
                onSetWidgetsEnabled = vm::setWidgetsEnabled,
                onSetTemperature = vm::setTemperature,
                onSetMaxTokens = vm::setMaxTokens,
                onSetMaxTurnTokens = vm::setMaxTurnTokens,
                onSetBlockEnabled = vm::setBlockEnabled,
                onSetBlockTemplate = vm::setBlockTemplate,
                onOpenEditor = vm::openEditor,
                onDismissEditor = vm::dismissEditor,
                onRetryPersist = vm::retryPersist,
                modifier = Modifier
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding(),
            )
        }
    }
    if (suggestionsOpen) {
        ChatSuggestionsDialog(
            initial = customSuggestions,
            onDismiss = { suggestionsOpen = false },
            onSave = {
                deps.chatSettings.setCustomSuggestions(it)
                suggestionsOpen = false
            },
        )
    }
}

@Composable
internal fun CoachContent(
    state: CoachUiState,
    onOpenPersonas: () -> Unit,
    onOpenCoachMemory: () -> Unit,
    onSetSystemPrompt: (Boolean) -> Unit,
    onSetHouseholdTools: (Boolean) -> Unit,
    onSetImportExportTools: (Boolean) -> Unit,
    onSetHealthReads: (Boolean) -> Unit,
    onSetWidgetsEnabled: (Boolean) -> Unit,
    onSetTemperature: (Float?) -> Unit,
    onSetMaxTokens: (Int?) -> Unit,
    onSetMaxTurnTokens: (Long?) -> Unit,
    onSetBlockEnabled: (ContextBlock, Boolean) -> Unit,
    onSetBlockTemplate: (ContextBlock, String) -> Unit,
    onOpenEditor: (ContextBlock) -> Unit,
    onDismissEditor: () -> Unit,
    modifier: Modifier = Modifier,
    onEditSuggestions: () -> Unit = {},
    onRetryPersist: () -> Unit = {},
) {
    // The temperature field and its range hint are display numbers: seeded and
    // shown in the app language's separator (the row's parser accepts both).
    val locale = uiLocale()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .contentColumn()
                .fillMaxSize()
                .then(modifier)
                .verticalScroll(rememberScrollState()),
        ) {
            WriteFailureBanner(
                failed = state.writeFailed,
                onRetry = onRetryPersist,
                modifier = Modifier.padding(
                    start = screenGutter(),
                    end = screenGutter(),
                    top = Dimens.space16,
                ),
            )
            SectionHeader(
                stringResource(R.string.settings_group_behavior),
                // Aligns with the group's card gutter below it.
                horizontalPadding = screenGutter(),
            )
            ExpressiveStackedList(
                items = listOf(
                    ExpressiveListItemModel(
                        headline = stringResource(R.string.personas_title),
                        supportingText = stringResource(R.string.setting_personas_sub),
                        leadingIcon = ImageVector.vectorResource(R.drawable.face),
                        trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                        onClick = onOpenPersonas,
                    ),
                    ExpressiveListItemModel(
                        headline = stringResource(R.string.memory_title),
                        leadingIcon = ImageVector.vectorResource(R.drawable.memory),
                        trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                        onClick = onOpenCoachMemory,
                        testTag = "settingsCoachMemoryLink",
                    ),
                    ExpressiveListItemModel(
                        headline = stringResource(R.string.setting_chat_suggestions),
                        supportingText = stringResource(R.string.setting_chat_suggestions_sub),
                        leadingIcon = ImageVector.vectorResource(R.drawable.lightbulb),
                        trailingIcon = ImageVector.vectorResource(R.drawable.edit),
                        onClick = onEditSuggestions,
                        testTag = "settingsChatSuggestionsLink",
                    ),
                ).toImmutableList(),
                modifier = Modifier.padding(horizontal = screenGutter()),
            )

            SectionHeader(
                stringResource(R.string.settings_group_model),
                horizontalPadding = screenGutter(),
            )
            ExpressiveStackedGroup(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = screenGutter()),
            ) {
                ExpressiveToggleItem(
                    title = stringResource(R.string.setting_system_prompt),
                    subtitle = stringResource(R.string.setting_system_prompt_sub),
                    checked = state.systemPromptOn,
                    onCheckedChange = onSetSystemPrompt,
                    modifier = Modifier.testTag("settingsSystemPromptRow"),
                    position = stackedListItemPosition(0, 8),
                )

                ExpressiveToggleItem(
                    title = stringResource(R.string.coach_household_tools),
                    subtitle = stringResource(R.string.coach_household_tools_sub),
                    checked = state.householdTools,
                    onCheckedChange = onSetHouseholdTools,
                    modifier = Modifier.testTag("settingsHouseholdToolsRow"),
                    position = stackedListItemPosition(1, 8),
                )

                ExpressiveToggleItem(
                    title = stringResource(R.string.coach_import_export_tools),
                    checked = state.importExportTools,
                    onCheckedChange = onSetImportExportTools,
                    modifier = Modifier.testTag("settingsImportExportToolsRow"),
                    position = stackedListItemPosition(2, 8),
                )

                ExpressiveToggleItem(
                    title = stringResource(R.string.coach_health_reads),
                    checked = state.healthReads,
                    onCheckedChange = onSetHealthReads,
                    modifier = Modifier.testTag("settingsHealthReadsRow"),
                    position = stackedListItemPosition(3, 8),
                )

                ExpressiveToggleItem(
                    title = stringResource(R.string.setting_widgets),
                    checked = state.widgetsEnabled,
                    onCheckedChange = onSetWidgetsEnabled,
                    modifier = Modifier.testTag("settingsWidgetsRow"),
                    position = stackedListItemPosition(4, 8),
                )

                // The numeric rows join the same stacked group so the whole model
                // section reads as one merged card; each row carries its own field.
                SettingsNumberRow(
                    title = stringResource(R.string.setting_temperature),
                    subtitle = stringResource(R.string.setting_temperature_sub),
                    value = state.temperature?.let { formatDecimal(it, locale) } ?: "",
                    placeholder = stringResource(R.string.settings_field_default),
                    // The bounds come FROM ChatSettings, so the row can never accept a
                    // value the store would silently clamp to something else.
                    parse = {
                        parseLocalizedNumber(it)?.toFloat()
                            ?.takeIf { f -> f in ChatSettings.TEMPERATURE_MIN..ChatSettings.TEMPERATURE_MAX }
                    },
                    errorMessage = stringResource(
                        R.string.settings_number_range_between,
                        formatDecimal(ChatSettings.TEMPERATURE_MIN, locale),
                        formatDecimal(ChatSettings.TEMPERATURE_MAX, locale),
                    ),
                    onValueChange = onSetTemperature,
                    keyboardType = KeyboardType.Decimal,
                    testTag = "settingsTemperatureRow",
                    position = stackedListItemPosition(5, 8),
                )

                SettingsNumberRow(
                    title = stringResource(R.string.setting_max_tokens),
                    subtitle = stringResource(R.string.setting_max_tokens_sub),
                    value = state.maxTokens?.toString() ?: "",
                    placeholder = stringResource(R.string.settings_field_default),
                    // Non-positive values are sanitized to "unset" by ChatSettings; reject
                    // them here so the field never shows a value that is not actually set.
                    parse = { it.toIntOrNull()?.takeIf { v -> v > 0 } },
                    errorMessage = stringResource(R.string.settings_number_positive),
                    onValueChange = onSetMaxTokens,
                    keyboardType = KeyboardType.Number,
                    testTag = "settingsMaxTokensRow",
                    position = stackedListItemPosition(6, 8),
                )

                SettingsNumberRow(
                    title = stringResource(R.string.settings_token_budget_title),
                    value = state.maxTurnTokens?.toString() ?: "",
                    placeholder = stringResource(R.string.settings_field_unlimited),
                    parse = { it.toLongOrNull()?.takeIf { v -> v > 0 } },
                    errorMessage = stringResource(R.string.settings_number_positive),
                    onValueChange = onSetMaxTurnTokens,
                    keyboardType = KeyboardType.Number,
                    testTag = "settingsTokenBudgetRow",
                    position = stackedListItemPosition(7, 8),
                )
            }

            // TalkBack reads the row intent (not a phantom clickable icon): the Edit
            // glyph is display-only, the row's click opens the editor, and the outer
            // semantics supplies the click label while the row's own clickable (now
            // ExpressiveListItem's, which ExpressiveToggleItem delegates to) keeps the
            // real action.
            val editTemplateLabel = stringResource(R.string.context_editor_show_template)
            // Deliberately iconless: switch + chevron already spend most of a 360dp
            // row's trailing width; adding the 20dp leading glyph would ellipsize
            // every Russian title. The whole group shares that choice (DESIGN.md §5.2).
            SectionHeader(
                stringResource(R.string.settings_group_context),
                horizontalPadding = screenGutter(),
            )
            ExpressiveStackedGroup(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = screenGutter()),
            ) {
                ExpressiveToggleItem(
                    title = stringResource(R.string.settings_system_data_context),
                    subtitle = stringResource(R.string.settings_system_data_context_desc),
                    checked = state.systemDataContext,
                    onCheckedChange = { onSetBlockEnabled(ContextBlock.SYSTEM_DATA, it) },
                    onClick = { onOpenEditor(ContextBlock.SYSTEM_DATA) },
                    modifier = Modifier
                        .testTag("contextSystemDataRow")
                        .semantics { onClick(label = editTemplateLabel, action = null) },
                    position = stackedListItemPosition(0, 4),
                )

                ExpressiveToggleItem(
                    title = stringResource(R.string.settings_profile_context),
                    checked = state.profileContext,
                    onCheckedChange = { onSetBlockEnabled(ContextBlock.PROFILE, it) },
                    onClick = { onOpenEditor(ContextBlock.PROFILE) },
                    modifier = Modifier
                        .testTag("contextProfileRow")
                        .semantics { onClick(label = editTemplateLabel, action = null) },
                    position = stackedListItemPosition(1, 4),
                )

                ExpressiveToggleItem(
                    title = stringResource(R.string.settings_memory_context),
                    checked = state.memoryContext,
                    onCheckedChange = { onSetBlockEnabled(ContextBlock.MEMORY, it) },
                    onClick = { onOpenEditor(ContextBlock.MEMORY) },
                    modifier = Modifier
                        .testTag("contextMemoryRow")
                        .semantics { onClick(label = editTemplateLabel, action = null) },
                    position = stackedListItemPosition(2, 4),
                )

                ExpressiveToggleItem(
                    title = stringResource(R.string.settings_weekly_context),
                    checked = state.weeklyContext,
                    onCheckedChange = { onSetBlockEnabled(ContextBlock.WEEKLY, it) },
                    onClick = { onOpenEditor(ContextBlock.WEEKLY) },
                    modifier = Modifier
                        .testTag("contextWeeklyRow")
                        .semantics { onClick(label = editTemplateLabel, action = null) },
                    position = stackedListItemPosition(3, 4),
                )
            }

            Spacer(Modifier.height(Dimens.space24))
        }
    }

    state.editorBlock?.let { block ->
        // Positional saveable state: key the draft to the block so an abandoned
        // template for one block can never prefill another.
        key(block) {
            ContextBlockEditorDialog(
                block = block,
                enabled = block.enabledIn(state),
                template = block.templateIn(state),
                vars = state.editorVars,
                defaultTemplate = ContextTemplates.defaultFor(block),
                onSave = { text, enabled ->
                    if (enabled != block.enabledIn(state)) onSetBlockEnabled(block, enabled)
                    if (text != block.templateIn(state)) onSetBlockTemplate(block, text)
                },
                onDismiss = onDismissEditor,
            )
        }
    }
}

/**
 * Numeric setting on a state-based text field. Non-blank text that [parse] rejects
 * (unparseable or outside the row's allowed range) shows an error and is never
 * applied; blank keeps meaning "provider default"/unset.
 */
@Composable
private fun <T : Any> SettingsNumberRow(
    title: String,
    value: String,
    // Shown while the field is empty: an unset row must not render as a dead box.
    placeholder: String,
    parse: (String) -> T?,
    onValueChange: (T?) -> Unit,
    keyboardType: KeyboardType,
    testTag: String,
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
    subtitle: String? = null,
    errorMessage: String = stringResource(R.string.settings_number_invalid),
) {
    // Field-owned text state: committed (parsed) values never rewrite the field while typing.
    val textState = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState(value) }
    var edited by rememberSaveable { mutableStateOf(false) }
    // The programmatic resync below is observed by the snapshotFlow too; tracking
    // the synced text skips that one emission instead of latching `edited`, so the
    // "sync until the first user edit" contract survives config changes (where the
    // restored text would otherwise count as an edit) and no redundant write fires.
    var lastSynced by rememberSaveable { mutableStateOf(value) }
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentParse by rememberUpdatedState(parse)
    val trimmed = textState.text.toString().trim()
    val invalid = trimmed.isNotEmpty() && currentParse(trimmed) == null
    LaunchedEffect(textState) {
        snapshotFlow { textState.text.toString() }.drop(1).collect { text ->
            if (text == lastSynced) return@collect
            edited = true
            val t = text.trim()
            if (t.isEmpty()) {
                currentOnChange(null)
            } else {
                // Invalid input is not applied; the last valid value stays set.
                currentParse(t)?.let(currentOnChange)
            }
        }
    }
    // External value → field, synced only until the first user edit: the UiState can
    // trail the stores by a frame, and the seed must not win. After an edit the text
    // is the user's (an unconditional sync would collapse "1." to the formatted "1").
    LaunchedEffect(textState, value) {
        if (!edited && textState.text.toString() != value) {
            lastSynced = value
            textState.setTextAndPlaceCursorAtEnd(value)
        }
    }
    // Card row in the stacked-group language: label left, compact value field right;
    // the error line is the field's own supportingText, so it stays inside the card.
    ExpressiveFormRow(
        title = title,
        subtitle = subtitle,
        position = position,
        modifier = Modifier.testTag(testTag),
    ) {
        AppTextField(
            state = textState,
            singleLine = true,
            // The row title already names the setting; a short generic
            // label keeps the compact field from truncating its label.
            label = stringResource(R.string.settings_field_value),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            isError = invalid,
            placeholder = placeholder,
            supportingText = if (invalid) errorMessage else null,
            // The stacked-card family's shared concentric child corner. The
            // field sits mid-row, inset 16dp horizontally, so it never meets
            // the row's own 8dp corner arc (the arc extends only 8dp from the
            // edge) — concentric-safe despite Inner(8) - Padding(16) < 0.
            shape = RoundedCornerShape(Dimens.radiusPanelContent),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${testTag}Field"),
        )
    }
}

private fun ContextBlock.enabledIn(state: CoachUiState): Boolean = when (this) {
    ContextBlock.SYSTEM_DATA -> state.systemDataContext
    ContextBlock.PROFILE -> state.profileContext
    ContextBlock.MEMORY -> state.memoryContext
    ContextBlock.WEEKLY -> state.weeklyContext
}

private fun ContextBlock.templateIn(state: CoachUiState): String = when (this) {
    ContextBlock.SYSTEM_DATA -> state.systemDataTemplate
    ContextBlock.PROFILE -> state.profileTemplate
    ContextBlock.MEMORY -> state.memoryTemplate
    ContextBlock.WEEKLY -> state.weeklyTemplate
}

@Composable
private fun ChatSuggestionsDialog(
    initial: List<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    // Saveable draft: rotation keeps the edited suggestions (the sibling
    // ContextBlockEditorDialog uses the same saver pattern).
    val state = rememberSaveable(initial, saver = TextFieldState.Saver) {
        TextFieldState(initial.joinToString("\n"))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.setting_chat_suggestions)) },
        text = {
            Column {
                AppTextField(
                    state = state,
                    label = stringResource(R.string.setting_chat_suggestions_field),
                    size = AppTextFieldSize.Multiline,
                    supportingText = stringResource(
                        R.string.setting_chat_suggestions_hint,
                        ChatSettings.MAX_CUSTOM_SUGGESTIONS,
                        ChatSettings.MAX_SUGGESTION_CHARS,
                    ),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chatSuggestionsField"),
                )
            }
        },
        confirmButton = {
            AppButton(
                onClick = {
                    onSave(
                        ChatSettings.sanitizeSuggestions(
                            state.text.toString().split('\n'),
                        ),
                    )
                },
                modifier = Modifier.testTag("chatSuggestionsSave"),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
