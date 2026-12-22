package app.frank.personas

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.frank.App
import app.frank.R
import app.frank.ui.AppIconButton
import app.frank.ui.AppTextField
import app.frank.ui.AppTextFieldSize
import app.frank.ui.ConfirmDialog
import app.frank.ui.Dimens
import app.frank.ui.DirtySaveBar
import app.frank.ui.dirtySaveBarClearance
import app.frank.ui.InfoDialog
import app.frank.ui.LocalWidthClass
import app.frank.ui.WidthClass
import app.frank.ui.rememberDraftTextFieldState
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.requiredLabel
import app.frank.ui.screenGutter
import kotlinx.coroutines.flow.StateFlow

/** Prompts are KB-sized text; the cap is a runaway-paste guard, so trim, don't reject. */
private const val MAX_PROMPT_LENGTH = 8_000

/**
 * Read-only treatment for the system prompt field.
 *
 * From M3: read-only text fields are normally styled the same as editable fields
 * (input.md: "Read-only fields display pre-filled text people cannot edit; styled the
 * same as a regular text field"). The prompt is an exception: because it is long and
 * must remain scrollable, it uses `enabled = true` + `readOnly = true`; to keep it from
 * looking like an invitation to type, the container drops one surface-container step
 * and the label/supporting text use the lower-emphasis `onSurfaceVariant` role.
 *
 * Measured reality in this app's material3 (1.5.0-rc01): `TextFieldDefaults.tonalColors()`
 * uses `surfaceContainer` for the editable unfocused container, not `surfaceContainerHighest`.
 * So the read-only step-down is to `surfaceContainerLow`.
 *
 * My design decision (not in M3): use `surfaceContainerLow` for the read-only container
 * and `outlineVariant` for the inactive indicator, keeping `onSurface` text at full
 * opacity so the 2000+ char default prompt stays legible.
 */
@Composable
private fun readOnlyPromptColors(): TextFieldColors {
    val scheme = MaterialTheme.colorScheme
    val container = scheme.surfaceContainerLow
    val text = scheme.onSurface
    val label = scheme.onSurfaceVariant
    val indicator = scheme.outlineVariant
    val supporting = scheme.onSurfaceVariant
    return TextFieldDefaults.colors(
        focusedContainerColor = container,
        unfocusedContainerColor = container,
        disabledContainerColor = container,
        focusedTextColor = text,
        unfocusedTextColor = text,
        disabledTextColor = text,
        focusedLabelColor = label,
        unfocusedLabelColor = label,
        disabledLabelColor = label,
        focusedIndicatorColor = indicator,
        unfocusedIndicatorColor = indicator,
        disabledIndicatorColor = indicator,
        focusedSupportingTextColor = supporting,
        unfocusedSupportingTextColor = supporting,
        disabledSupportingTextColor = supporting,
    )
}

data class PersonaEditScreenDeps(
    val repo: PersonaRepository,
) {
    val store: PersonaStore get() = repo.store

    fun personasState(): StateFlow<List<Persona>> = repo.personas

    companion object {
        fun fromGraph(): PersonaEditScreenDeps = PersonaEditScreenDeps(App.graph.personaRepo)
    }
}

@Composable
fun PersonaEditScreen(
    personaId: String?,
    onBack: () -> Unit = {},
    deps: PersonaEditScreenDeps = PersonaEditScreenDeps.fromGraph(),
    // Keyed by persona id like ProviderDetailScreen/RecipeDetailScreen: the list-detail
    // pane hosts editors for different personas in one ViewModelStoreOwner, and a keyed
    // acquisition is what actually swaps the drafts instead of retaining a stale VM.
    vm: PersonaEditViewModel = viewModel(key = personaId ?: "persona-new") {
        PersonaEditViewModel(deps, personaId, createSavedStateHandle())
    },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val saveFailedMsg = stringResource(R.string.persona_save_failed)
    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        when (effect) {
            PersonaEditEffect.Saved -> onBack()
            PersonaEditEffect.Leave -> onBack()
            // The failure is the current state of one save: a newer message replaces
            // it instead of queueing behind a visible one.
            PersonaEditEffect.SaveFailed -> show(saveFailedMsg, replace = true)
        }
    }

    // The persona was deleted from the list pane while this editor stayed open:
    // editing nothing — never fall through to create-new, that would resurrect the
    // deleted persona under a fresh id.
    LaunchedEffect(state.removed) {
        if (state.removed) onBack()
    }

    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = state.dirty,
        onBackCompleted = { vm.requestLeave() },
    )

    PersonaEditContent(
        state = state,
        snackbarHostState = snackbar.host,
        onSave = vm::save,
        onLeave = vm::requestLeave,
        onNameChange = vm::setName,
        onEmojiChange = vm::setEmoji,
        onPromptChange = vm::setPrompt,
        onGuideOpen = { vm.setGuideOpen(true) },
        onGuideDismiss = { vm.setGuideOpen(false) },
        onDiscardConfirm = vm::confirmDiscard,
        onDiscardDismiss = vm::dismissDiscard,
    )
}

/** Stateless persona-editor renderer; drafts, persistence and dialogs live in [PersonaEditViewModel]. */
@Composable
internal fun PersonaEditContent(
    state: PersonaEditUiState,
    snackbarHostState: SnackbarHostState,
    onSave: () -> Unit,
    onLeave: () -> Unit,
    onNameChange: (String) -> Unit,
    onEmojiChange: (String) -> Unit,
    onPromptChange: (String) -> Unit,
    onGuideOpen: () -> Unit,
    onGuideDismiss: () -> Unit,
    onDiscardConfirm: () -> Unit,
    onDiscardDismiss: () -> Unit,
) {
    val editingEnabled = !state.readOnly && !state.saving

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (state.isNew) R.string.personas_new_title else R.string.personas_edit_title,
                        ),
                    )
                },
                navigationIcon = {
                    // Detail pane is paired with the list only on EXPANDED; COMPACT
                    // and MEDIUM are single-pane, so the back affordance is required.
                    if (LocalWidthClass.current != WidthClass.EXPANDED) {
                        AppIconButton(onClick = onLeave) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.arrow_back),
                                contentDescription = stringResource(R.string.cd_back)
                            )
                        }
                    }
                },
                actions = {
                    AppIconButton(
                        onClick = onGuideOpen,
                        modifier = Modifier.testTag("personaGuideButton"),
                    ) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.help),
                            contentDescription = stringResource(R.string.cd_personas_guide)
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .widthIn(max = Dimens.formContentMaxWidth)
                    .fillMaxSize(),
            ) {
                Spacer(Modifier.height(Dimens.space16))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = screenGutter()),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
                    verticalAlignment = Alignment.Top,
                ) {
                    PersonaEmojiPickerButton(
                        emoji = state.emoji,
                        onEmojiChange = onEmojiChange,
                        enabled = editingEnabled,
                    )
                    AppTextField(
                        state = rememberDraftTextFieldState(state.name, onNameChange),
                        label = requiredLabel(R.string.field_name),
                        enabled = editingEnabled,
                        readOnly = state.readOnly,
                        singleLine = true,
                        isError = state.showNameError,
                        supportingText = if (state.showNameError) stringResource(R.string.persona_name_blank) else null,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("personaNameField"),
                    )
                }
                Spacer(Modifier.height(Dimens.space8))
                // The prompt body is model-facing text: monospace keeps its structure
                // scannable, and AppTextField takes its input style from LocalTextStyle.
                CompositionLocalProvider(
                    LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                ) {
                    AppTextField(
                        state = rememberDraftTextFieldState(state.prompt, onPromptChange),
                        label = stringResource(R.string.persona_field_prompt),
                        // Read-only must stay enabled so the long default prompt scrolls;
                        // readOnly blocks editing. Editable drafts are disabled only while
                        // saving to prevent concurrent edits.
                        enabled = !state.saving,
                        readOnly = state.readOnly,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Default
                        ),
                        inputTransformation = InputTransformation.maxLengthTrim(MAX_PROMPT_LENGTH),
                        characterLimit = MAX_PROMPT_LENGTH,
                        size = AppTextFieldSize.Multiline,
                        colors = if (state.readOnly) readOnlyPromptColors() else TextFieldDefaults.tonalColors(),
                        // Fill the remaining body height; the TextField scrolls internally
                        // when the prompt is taller than the space the Column gives it.
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = screenGutter())
                            .testTag("personaPromptField"),
                    )
                }
                // 96dp only while the bar floats over the tail; otherwise the plain
                // 24dp scroll tail, so the last field clears the bottom edge. The
                // height follows the bar's own entrance so the two never move apart.
                Spacer(Modifier.dirtySaveBarClearance(state.dirty))
            }

            DirtySaveBar(
                // Keep the bar mounted while saving: hiding it removes the only save
                // affordance and the screen shows no progress (§3.5 Dirty save bar).
                visible = state.dirty,
                enabled = state.valid && !state.saving,
                onSave = onSave,
                modifier = Modifier.align(Alignment.BottomCenter),
                // The host Box already applied the Scaffold bottom inset and IME
                // padding; the bar must not add a second band.
                applyBottomInset = false,
            )
        }
    }

    if (state.guideOpen) {
        InfoDialog(
            title = stringResource(R.string.personas_guide_title),
            text = stringResource(R.string.persona_guide),
            onDismiss = onGuideDismiss,
            modifier = Modifier.testTag("personaGuideDialog"),
        )
    }

    if (state.discardOpen) {
        ConfirmDialog(
            title = stringResource(R.string.personas_discard_title),
            text = stringResource(R.string.personas_discard_text),
            confirmLabel = stringResource(R.string.action_discard),
            destructive = true,
            onConfirm = onDiscardConfirm,
            onDismiss = onDiscardDismiss,
        )
    }
}
