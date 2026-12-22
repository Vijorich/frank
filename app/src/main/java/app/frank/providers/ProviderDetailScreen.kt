package app.frank.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.R
import app.frank.connections.ConnectionStatus
import app.frank.connections.chipLabel
import app.frank.connections.errorDetail
import app.frank.llm.LlmModel
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppButton
import app.frank.ui.AppButtonSize
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppIconButton
import app.frank.ui.AppSearchBar
import app.frank.ui.AppSecureTextField
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.CalloutInline
import app.frank.ui.ConfirmDialog
import app.frank.ui.DataPanel
import app.frank.ui.cappedContentColumn
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.ErrorInline
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.ExpressiveToggleItem
import app.frank.ui.LocalWidthClass
import app.frank.ui.MenuAction
import app.frank.ui.RowMenuState
import app.frank.ui.SectionHeader
import app.frank.ui.WidthClass
import app.frank.providers.isProviderUrlValid
import app.frank.ui.pressPosition
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.requiredLabel
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import kotlinx.collections.immutable.persistentListOf

@Composable
fun ProviderDetailScreen(
    id: String,
    onBack: () -> Unit = {},
    deps: ProvidersScreenDeps = ProvidersScreenDeps.fromGraph(),
    vm: ProviderDetailViewModel = viewModel(key = id) {
        ProviderDetailViewModel(id, deps, savedState = createSavedStateHandle())
    },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val hiddenActiveMsg = stringResource(R.string.prov_models_hidden_active)
    val deleteFailedMsg = stringResource(R.string.prov_delete_failed)
    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        when (effect) {
            is ProviderDetailEffect.ActiveModelHidden -> show(hiddenActiveMsg, replace = true)
            is ProviderDetailEffect.DeleteFailed -> show(deleteFailedMsg, replace = true)
        }
    }

    ProviderDetailContent(
        state = state,
        onBack = onBack,
        snackbarHostState = snackbar.host,
        onRefresh = vm::refresh,
        onHideAllModels = vm::hideAllModels,
        onShowAllModels = vm::showAllModels,
        onToggleModelVisible = vm::toggleModelVisible,
        onRequestDelete = vm::requestDelete,
        onConfirmDelete = { vm.confirmDelete(onDeleted = onBack) },
        onRequestReplaceKey = vm::requestReplaceKey,
        onReplaceKey = vm::replaceKey,
        onRequestEdit = vm::requestEdit,
        onUpdateConnection = vm::updateConnection,
    )
}

@Composable
internal fun ProviderDetailContent(
    state: ProviderDetailUiState,
    onBack: () -> Unit,
    snackbarHostState: SnackbarHostState,
    onRefresh: () -> Unit,
    onHideAllModels: () -> Unit,
    onShowAllModels: () -> Unit,
    onToggleModelVisible: (modelId: String, visible: Boolean) -> Unit,
    onRequestDelete: (open: Boolean) -> Unit,
    onConfirmDelete: () -> Unit,
    onRequestReplaceKey: (open: Boolean) -> Unit,
    onReplaceKey: (key: String) -> Unit,
    onRequestEdit: (open: Boolean) -> Unit,
    onUpdateConnection: (name: String, urlOverride: String?, onResult: (Boolean) -> Unit) -> Unit,
) {
    val ctx = LocalContext.current

    val modelQuery = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    val rowMenu = remember { RowMenuState() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        state.pair?.first?.displayName ?: stringResource(R.string.providers_tab),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    // Detail pane is paired with the list only on EXPANDED; COMPACT
                    // and MEDIUM are single-pane, so the back affordance is required.
                    if (LocalWidthClass.current != WidthClass.EXPANDED) {
                        AppIconButton(onClick = onBack) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.arrow_back),
                                contentDescription = stringResource(R.string.cd_back)
                            )
                        }
                    }
                },
                actions = {
                    // Destructive action lives behind the overflow: as a third
                    // full-width button it was as loud as the routine edits.
                    if (state.pair != null) {
                        // One unpadded anchor owns both the trigger and its popup.
                        Box {
                            AppIconButton(
                                onClick = { rowMenu.openAtLastPress() },
                                modifier = Modifier.pressPosition(rowMenu),
                            ) {
                                Icon(
                                    ImageVector.vectorResource(R.drawable.more_vert),
                                    contentDescription = stringResource(R.string.cd_more)
                                )
                            }
                            AppActionsMenu(
                                expanded = rowMenu.expanded,
                                onDismissRequest = { rowMenu.close() },
                                offset = rowMenu.offset,
                                dragState = rowMenu,
                                actions = persistentListOf(
                                    MenuAction(
                                        label = stringResource(R.string.providers_delete_connection),
                                        destructive = true,
                                        onClick = { onRequestDelete(true) },
                                    ),
                                ),
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        if (state.loading && state.pair == null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
                contentAlignment = Alignment.Center,
            ) {
                val loadingLabel = stringResource(R.string.loading_connection_details)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AppLoadingIndicator(
                        Modifier
                            .size(Dimens.progressIndicatorSize)
                            .testTag("provider_detail_loading"),
                        contentDescription = loadingLabel,
                    )
                    Spacer(Modifier.height(Dimens.space8))
                    Text(loadingLabel, style = MaterialTheme.typography.bodyMedium)
                }
            }
            return@Scaffold
        }
        val (conn, status) = state.pair ?: run {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
                contentAlignment = Alignment.Center,
            ) {
                EmptyState(
                    size = app.frank.ui.EmptyStateSize.FULL,
                    title = stringResource(R.string.prov_not_found),
                    icon = ImageVector.vectorResource(R.drawable.cloud),
                )
            }
            return@Scaffold
        }
        val scheme = MaterialTheme.colorScheme

        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
        ) {
            Column(
                Modifier
                    .cappedContentColumn()
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
            ) {
                Spacer(Modifier.height(Dimens.space16))
                // Status, reconnect and the endpoint are one unit: they live in one
                // panel instead of a floating chip row plus a bare base-URL line
                // attached to nothing (§5.6).
                DataPanel(
                    Modifier.testTag("provStatusPanel"),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusChip(status)
                        Spacer(Modifier.weight(1f))
                        // Fixed slot: the button stays in place while validating
                        // (disabled, not removed), so the row never jumps when a
                        // check starts or ends (§5.3).
                        AppFilledTonalButton(
                            onClick = onRefresh,
                            enabled = status !is ConnectionStatus.Validating,
                        ) {
                            Text(stringResource(R.string.action_reconnect))
                        }
                    }
                    conn.baseUrl?.let {
                        Spacer(Modifier.height(Dimens.space8))
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
                val errorMsg = status.errorDetail(ctx)
                errorMsg?.let {
                    Spacer(Modifier.height(Dimens.space8))
                    ErrorInline(
                        message = it,
                        retryLabel = stringResource(R.string.action_retry),
                        onRetry = onRefresh,
                        modifier = Modifier.padding(horizontal = screenGutter()),
                    )
                }

                Spacer(Modifier.height(Dimens.space16))
                AppButton(
                    onClick = { onRequestEdit(true) },
                    // Full-width screen-level actions sit on the M size tier,
                    // like every sibling full-width action in the app.
                    size = AppButtonSize.M,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = screenGutter()),
                ) {
                    Text(stringResource(R.string.prov_edit))
                }
                Spacer(Modifier.height(Dimens.space8))
                // Key rotation is the sole entry to a credential operation, so it
                // earns a resting container (text is for paths not essential to
                // the journey) without competing with the filled Edit above.
                AppFilledTonalButton(
                    onClick = { onRequestReplaceKey(true) },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text(stringResource(R.string.prov_replace_key))
                }

                // SectionHeader carries its own 24dp top rhythm; no extra spacer.
                SectionHeader(stringResource(R.string.prov_models_title))
                when {
                    // A never-configured connection needs the hint. A failed validation
                    // already says so once in the error callout above, so it gets no
                    // second message for the same fact (§5.6).
                    status !is ConnectionStatus.Connected ->
                        if (status is ConnectionStatus.Disconnected) {
                            CalloutInline(
                                message = stringResource(R.string.prov_models_connect_hint),
                                modifier = Modifier.padding(horizontal = screenGutter()),
                            )
                        }

                    status.models.isEmpty() ->
                        EmptyState(
                            size = app.frank.ui.EmptyStateSize.SECTION,
                            title = stringResource(R.string.prov_models_empty),
                            icon = ImageVector.vectorResource(R.drawable.memory),
                            modifier = Modifier.fillMaxWidth(),
                        )

                    else -> ProviderModelsSection(
                        models = status.models,
                        hiddenModels = conn.hiddenModels,
                        modelQuery = modelQuery,
                        onHideAllModels = onHideAllModels,
                        onShowAllModels = onShowAllModels,
                        onToggleModelVisible = onToggleModelVisible,
                    )
                }
                Spacer(Modifier.height(Dimens.space24))
            }
        }
    }

    if (state.confirmDelete) {
        ConfirmDialog(
            title = stringResource(
                R.string.prov_delete_title,
                state.pair?.first?.displayName ?: stringResource(R.string.prov_conn_fallback),
            ),
            text = stringResource(R.string.prov_delete_conn_text),
            onConfirm = onConfirmDelete,
            onDismiss = { onRequestDelete(false) },
        )
    }

    if (state.replaceKey) {
        ReplaceKeyDialog(
            saving = state.replacingKey,
            error = state.replaceKeyError?.chipLabel(ctx),
            onDismiss = { onRequestReplaceKey(false) },
            onSave = onReplaceKey,
        )
    }

    if (state.editOpen) {
        state.pair?.first?.let { c ->
            ProviderEditDialog(
                initialName = c.displayName,
                defaultName = providerChoiceLabel(c.kind, c.baseUrl),
                initialUrl = c.baseUrl ?: "",
                saving = state.savingEdit,
                onDismiss = { onRequestEdit(false) },
                onSave = { name, urlOverride, onResult ->
                    onUpdateConnection(name, urlOverride, onResult)
                },
            )
        }
    }
}

/**
 * The model search and the visibility toggles under it. Kept out of
 * [ProviderDetailContent]'s scope: the query text is read here, so a keystroke
 * recomposes the search bar and its results instead of the top bar, the status
 * panel and the connection actions around them.
 *
 * The search bar, the filter group and the toggle list emit straight into the
 * caller's Column (the host owns the gaps), the same shape the inline block had.
 */
@Suppress("ComposeMultipleContentEmitters")
@Composable
private fun ProviderModelsSection(
    models: List<LlmModel>,
    hiddenModels: Set<String>,
    modelQuery: TextFieldState,
    onHideAllModels: () -> Unit,
    onShowAllModels: () -> Unit,
    onToggleModelVisible: (modelId: String, visible: Boolean) -> Unit,
) {
    val query = modelQuery.text.toString().trim()
    AppSearchBar(
        state = modelQuery,
        hint = stringResource(R.string.prov_models_search_hint),
        clearDescription = stringResource(R.string.cd_clear_search),
        modifier = Modifier.padding(vertical = Dimens.space4),
        testTag = "provider_model_search",
    )
    Spacer(Modifier.height(Dimens.space8))
    val anyVisible = models.any { it.id !in hiddenModels }
    val anyHidden = models.any { it.id in hiddenModels }
    FlowRow(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = screenGutter()),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
        verticalArrangement = Arrangement.spacedBy(Dimens.space8),
    ) {
        AppFilledTonalButton(
            onClick = onHideAllModels,
            enabled = anyVisible,
            modifier = Modifier.testTag("models_hide_all"),
        ) { Text(stringResource(R.string.prov_models_hide_all)) }
        AppFilledTonalButton(
            onClick = onShowAllModels,
            enabled = anyHidden,
            modifier = Modifier.testTag("models_show_all"),
        ) { Text(stringResource(R.string.prov_models_show_all)) }
    }
    Spacer(Modifier.height(Dimens.space8))
    // Only the query and the model list can change this list: the section still
    // recomposes per keystroke, but the filter runs only when one of them moves.
    val visibleModels = remember(models, query) {
        models.filter {
            query.isBlank() ||
                it.label.contains(query, ignoreCase = true) ||
                it.id.contains(query, ignoreCase = true)
        }
    }
    if (visibleModels.isEmpty()) {
        EmptyState(
            size = app.frank.ui.EmptyStateSize.SECTION,
            title = stringResource(R.string.models_no_matches),
            icon = ImageVector.vectorResource(R.drawable.search),
        )
    } else {
        // One merged stack of related toggle rows (ExpressiveStackedGroup
        // rule): the horizontal padding rides on the group, each card
        // takes the corner shape for its position in the stack.
        ExpressiveStackedGroup(
            modifier = Modifier.padding(horizontal = screenGutter()),
        ) {
            visibleModels.forEachIndexed { index, model ->
                ExpressiveToggleItem(
                    title = model.label,
                    subtitle = model.context?.let {
                        pluralStringResource(
                            R.plurals.prov_model_context,
                            it,
                            it
                        )
                    },
                    checked = model.id !in hiddenModels,
                    onCheckedChange = { visible ->
                        onToggleModelVisible(model.id, visible)
                    },
                    modifier = Modifier
                        .testTag("model_visibility_${model.id}"),
                    position = stackedListItemPosition(index, visibleModels.size),
                )
            }
        }
    }
}

@Composable
private fun ReplaceKeyDialog(
    saving: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    // Secrets stay out of rememberSaveable and SavedStateHandle. The open dialog
    // survives restoration, but a half-typed key deliberately does not.
    val keyState = rememberTextFieldState()
    var showKey by remember { mutableStateOf(false) }

    val submit: () -> Unit = {
        if (!saving) onSave(keyState.text.toString().trim())
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.prov_replace_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppSecureTextField(
                    state = keyState,
                    obfuscated = !showKey,
                    enabled = !saving,
                    label = stringResource(R.string.prov_new_key),
                    supportingText = error,
                    isError = error != null,
                    // The dialog's one field: Done commits the key like the
                    // Validate & save button instead of just hiding the keyboard.
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    onKeyboardAction = { submit() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("prov_new_key"),
                    trailingIcon = {
                        // End padding insets the ripple from the field's rounded
                        // corner (the slot places wider-than-48dp content flush).
                        AppTextButton(
                            onClick = { showKey = !showKey },
                            enabled = !saving,
                            modifier = Modifier.padding(end = Dimens.space8),
                        ) {
                            Text(
                                stringResource(
                                    if (showKey) R.string.action_hide_api_key else R.string.action_show_api_key,
                                ),
                            )
                        }
                    },
                )
            }
        },
        confirmButton = {
            AppButton(
                onClick = submit,
                enabled = keyState.text.isNotBlank() && !saving,
                loading = saving,
            ) { Text(stringResource(R.string.prov_validate_save)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss, enabled = !saving) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun ProviderEditDialog(
    initialName: String,
    defaultName: String,
    initialUrl: String,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, urlOverride: String?, onResult: (Boolean) -> Unit) -> Unit,
) {
    val nameState = rememberSaveable(initialName, saver = TextFieldState.Saver) { TextFieldState(initialName) }
    val urlState = rememberSaveable(initialUrl, saver = TextFieldState.Saver) { TextFieldState(initialUrl) }
    val urlValid = urlState.text.toString().trim().isProviderUrlValid()
    var saveFailed by rememberSaveable { mutableStateOf(false) }
    // Keyboard Done on the URL field commits, like the Save button (the NumberField
    // convention): the platform default would only hide the keyboard.
    val submit: () -> Unit = {
        if (urlValid && !saving) {
            saveFailed = false
            onSave(
                nameState.text.toString().trim().ifBlank { defaultName },
                urlState.text.toString().trim().ifBlank { null },
            ) { ok -> if (!ok) saveFailed = true }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.prov_edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppTextField(
                    state = nameState,
                    enabled = !saving,
                    label = stringResource(R.string.prov_field_name),
                    placeholder = defaultName,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_name"),
                )
                Spacer(Modifier.height(Dimens.space8))
                AppTextField(
                    state = urlState,
                    enabled = !saving,
                    label = requiredLabel(R.string.field_base_url),
                    supportingText = if (urlState.text.isNotBlank() && !urlValid) stringResource(R.string.url_invalid) else null,
                    isError = urlState.text.isNotBlank() && !urlValid,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done,
                    ),
                    onKeyboardAction = { submit() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_url"),
                )
                if (saveFailed) {
                    Spacer(Modifier.height(Dimens.space8))
                    ErrorInline(message = stringResource(R.string.prov_save_failed))
                }
            }
        },
        confirmButton = {
            AppButton(
                onClick = submit,
                enabled = urlValid && !saving,
                loading = saving,
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss, enabled = !saving) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
