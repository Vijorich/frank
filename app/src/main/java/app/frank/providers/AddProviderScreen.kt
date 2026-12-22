package app.frank.providers

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.frank.R
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderChoice
import app.frank.connections.ProviderPresets
import app.frank.connections.chipLabel
import app.frank.connections.errorDetail
import app.frank.ui.AppButton
import app.frank.ui.AppButtonSize
import app.frank.ui.AppIconButton
import app.frank.ui.AppSearchBar
import app.frank.ui.AppSecureTextField
import app.frank.ui.AppSelectionMenu
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.ErrorInline
import app.frank.ui.ExpressiveListItem
import app.frank.ui.MenuGeometry
import app.frank.ui.MenuOption
import app.frank.ui.ReadOnlySelectorField
import app.frank.ui.RowMenuState
import app.frank.ui.SectionHeader
import app.frank.ui.SelectorChevron
import app.frank.ui.VerticalDisclosure
import app.frank.ui.animatedListItem
import app.frank.providers.isLoopbackHttpUrl
import app.frank.providers.isProviderUrlValid
import app.frank.ui.pressPosition
import app.frank.ui.requiredLabel
import app.frank.ui.rememberDraftTextFieldState
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.stepContentTransform
import kotlinx.collections.immutable.toImmutableList

/** Wires the [AddProviderViewModel] (created against [deps] so tests can inject
 *  their own) and renders [AddProviderContent] from its state. */
@Composable
fun AddProviderScreen(
    onBack: () -> Unit = {},
    deps: ProvidersScreenDeps = ProvidersScreenDeps.fromGraph(),
    vm: AddProviderViewModel = viewModel(initializer = { AddProviderViewModel(deps) }),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val connectFailedMsg = stringResource(R.string.prov_connect_failed)
    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        when (effect) {
            is AddProviderEffect.ShowStatus -> show(effect.status.chipLabel(ctx), replace = true)
            AddProviderEffect.ConnectFailed -> show(connectFailedMsg, replace = true)
            AddProviderEffect.Done -> onBack()
        }
    }

    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = state.pickingModel,
        onBackCompleted = { vm.dismissPicker() },
    )

    AddProviderContent(
        state = state,
        snackbarHostState = snackbar.host,
        // Inline error detail comes from the VM state (rotation-safe), like
        // ProviderDetailScreen; connect() clears it on a new attempt.
        connectError = state.lastError,
        onNavigateUp = { if (state.pickingModel) vm.dismissPicker() else onBack() },
        onChoiceChange = vm::setChoice,
        onNameChange = vm::setName,
        onBaseUrlChange = vm::setBaseUrl,
        onApiKeyChange = vm::setApiKey,
        onConnect = vm::connect,
        onPickModel = vm::pickModel,
        onToggleFavorite = vm::toggleFavorite,
        onConfirmModel = vm::confirmModel,
        onSkipModel = vm::skipModel,
    )
}

/**
 * Stateless renderer for the add-provider form and the model-picker step.
 * The connect/confirm/skip callbacks take the localized preset-or-kind label:
 * the VM resolves blank names to it but has no resource access.
 */
@Composable
internal fun AddProviderContent(
    state: AddProviderUiState,
    snackbarHostState: SnackbarHostState,
    connectError: ConnectionStatus? = null,
    onNavigateUp: () -> Unit = {},
    onChoiceChange: (ProviderChoice) -> Unit = {},
    onNameChange: (String) -> Unit = {},
    onBaseUrlChange: (String) -> Unit = {},
    onApiKeyChange: (String) -> Unit = {},
    onConnect: (fallbackName: String) -> Unit = {},
    onPickModel: (String?) -> Unit = {},
    onToggleFavorite: (String) -> Unit = {},
    onConfirmModel: () -> Unit = {},
    onSkipModel: () -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.providers_add)) },
                navigationIcon = {
                    AppIconButton(onClick = onNavigateUp) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val validated = state.validated
        val picking = validated != null && validated.models.isNotEmpty()
        val forwardStep = stepContentTransform(forward = true)
        val backwardStep = stepContentTransform(forward = false)
        AnimatedContent(
            targetState = picking,
            transitionSpec = {
                // Only the form/picker hierarchy gets direction; nothing else can
                // change this target, so both other combinations are impossible.
                if (targetState) forwardStep else backwardStep
            },
            label = "providerForm",
        ) { showPicker ->
            if (showPicker) {
                // The picker's rows belong to the validation that opened it: snapshot
                // them so the outgoing picker still renders while it animates away.
                val modelIds = remember { validated?.models.orEmpty().map { it.id } }
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding)
                        .imePadding(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    ConnectModelPicker(
                        models = modelIds,
                        picked = state.pickedModel,
                        favorites = state.favorites,
                        onPick = onPickModel,
                        onToggleFavorite = onToggleFavorite,
                        onConfirm = onConfirmModel,
                        onSkipModel = onSkipModel,
                        modifier = Modifier
                            .widthIn(max = Dimens.formContentMaxWidth)
                            .fillMaxSize(),
                    )
                }
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding)
                        .imePadding()
                        .verticalScroll(rememberScrollState()),
                ) {
                    AddProviderFormFields(
                        state = state,
                        connectError = connectError,
                        onChoiceChange = onChoiceChange,
                        onNameChange = onNameChange,
                        onBaseUrlChange = onBaseUrlChange,
                        onApiKeyChange = onApiKeyChange,
                        onConnect = onConnect,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }
            }
        }
    }
}

/**
 * The provider form fields shared by the settings screen (own Scaffold, top bar,
 * scroll) and the onboarding wizard step (embedded in the wizard's scroll):
 * preset selector, name, base URL, API key, inline error detail and the
 * Connect button. The connect/confirm callbacks take the localized
 * preset-or-kind label: the VM resolves blank names to it but has no resource
 * access.
 */
@Composable
internal fun AddProviderFormFields(
    state: AddProviderUiState,
    modifier: Modifier = Modifier,
    connectError: ConnectionStatus? = null,
    onChoiceChange: (ProviderChoice) -> Unit = {},
    onNameChange: (String) -> Unit = {},
    onBaseUrlChange: (String) -> Unit = {},
    onApiKeyChange: (String) -> Unit = {},
    onConnect: (fallbackName: String) -> Unit = {},
) {
    // Scoped to the form: leaving for the model picker disposes the menu, so
    // returning can never resurrect an old open popup.
    val kindMenuState = remember { RowMenuState() }
    var anchorWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    var showKey by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val fallbackName = providerChoiceLabel(state.kind, state.baseUrl)
    // Validating the trimmed text matches the trimmed value the VM saves/validates.
    val baseUrlValid = state.baseUrl.trim().isProviderUrlValid()
    // A loopback endpoint on the device runs keyless.
    val keyOptional = state.baseUrl.trim().isLoopbackHttpUrl()

    Column(
        modifier
            .widthIn(max = Dimens.formContentMaxWidth)
            .fillMaxWidth()
            .padding(horizontal = screenGutter()),
    ) {
        Spacer(Modifier.height(Dimens.space16))
        Box(
            Modifier
                .fillMaxWidth()
                .onSizeChanged { anchorWidth = it.width }
        ) {
            ReadOnlySelectorField(
                value = fallbackName,
                label = stringResource(R.string.providers_tab),
                onClick = { kindMenuState.openAtLastPress() },
                onLongClick = { kindMenuState.openAtLastPress() },
                overlayModifier = Modifier
                    .pressPosition(kindMenuState)
                    .testTag("add_provider_kind"),
                trailingIcon = {
                    SelectorChevron(
                        expanded = kindMenuState.expanded,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            AppSelectionMenu(
                expanded = kindMenuState.expanded,
                onDismissRequest = { kindMenuState.close() },
                // The curated presets are the whole selector: one tap fills
                // both the wire kind and the endpoint. Other endpoints use the
                // matching preset's kind with an edited base URL.
                options = ProviderPresets.all
                    .map { preset ->
                        MenuOption(
                            ProviderChoice(preset.kind, preset.baseUrl),
                            stringResource(preset.labelRes),
                            preset.baseUrl,
                        )
                    }
                    .toImmutableList(),
                selectedKey = ProviderPresets.find(state.kind, state.baseUrl)
                    ?.let { ProviderChoice(it.kind, it.baseUrl) },
                onSelectRequest = { picked ->
                    onChoiceChange(picked)
                },
                offset = kindMenuState.offset,
                dragState = kindMenuState,
                // Same field-anchored geometry as DropdownSelector: the preset
                // plate takes the field's width and start edge, with each
                // option's base URL under its label in the value's column.
                geometry = MenuGeometry.Field,
                menuWidth = anchorWidth.takeIf { it > 0 }?.let { width ->
                    with(density) { width.toDp() }
                },
            )
        }
        Spacer(Modifier.height(Dimens.space8))

        AppTextField(
            state = rememberDraftTextFieldState(state.name, onNameChange),
            label = stringResource(R.string.prov_field_name),
            // The empty field saves as the chosen preset's (or kind's) name: show
            // that default instead of annotating the label as optional.
            placeholder = fallbackName,
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Next,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_provider_name"),
        )
        Spacer(Modifier.height(Dimens.space8))

        AppTextField(
            state = rememberDraftTextFieldState(state.baseUrl, onBaseUrlChange),
            label = requiredLabel(R.string.field_base_url),
            supportingText = when {
                state.baseUrl.isNotBlank() && !baseUrlValid &&
                    state.baseUrl.trim().startsWith("http://", ignoreCase = true) &&
                    !state.baseUrl.trim().isLoopbackHttpUrl() ->
                    stringResource(R.string.prov_cleartext_hint)

                state.baseUrl.isNotBlank() && !baseUrlValid -> stringResource(R.string.url_invalid)
                keyOptional -> stringResource(R.string.prov_key_not_required)
                else -> null
            },
            isError = state.baseUrl.isNotBlank() && !baseUrlValid,
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                capitalization = KeyboardCapitalization.None,
                imeAction = ImeAction.Next,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_provider_base_url"),
        )
        Spacer(Modifier.height(Dimens.space8))

        AppSecureTextField(
            state = rememberDraftTextFieldState(state.apiKey, onApiKeyChange),
            obfuscated = !showKey,
            label = if (keyOptional) {
                stringResource(R.string.onb_api_key)
            } else {
                requiredLabel(R.string.onb_api_key)
            },
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Password,
                // The last text field on the form: Done dismisses the keyboard
                // (Connect is a tap away) instead of promising a "next" that
                // leads nowhere.
                imeAction = ImeAction.Done,
            ),
            trailingIcon = {
                // minimumInteractiveComponentSize keeps the 48dp touch target; the
                // end padding insets the ripple from the field's rounded corner
                // (the slot places wider-than-48dp content flush otherwise).
                AppTextButton(
                    onClick = { showKey = !showKey },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .padding(end = Dimens.space8),
                ) {
                    Text(
                        stringResource(
                            if (showKey) R.string.action_hide_api_key
                            else R.string.action_show_api_key,
                        ),
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_provider_api_key"),
        )
        Spacer(Modifier.height(Dimens.space16))

        val canConnect = (keyOptional || state.apiKey.isNotBlank()) &&
            state.baseUrl.isNotBlank() && baseUrlValid
        // Same errorDetail composition as ProviderDetailScreen: fixed validator
        // messages resolve to localized text, dynamic ones pass through as-is.
        // The retry affordance shares the Connect preconditions: after a
        // failure the user can clear the key or break the URL, and firing a
        // real network request from the inline error would bypass them.
        //
        // The card is a disclosure (DESIGN.md §3.5 "Disclosures"): retain the
        // last non-null detail so a cleared error shrinks the real card away
        // instead of collapsing an empty strip. While the retained card exits,
        // `detail` is already null: the affordance stays composed (no layout jump
        // mid-fade) but its handler is inert, so a tap cannot fire Retry at an
        // error that is already cleared.
        val retainedDetail = remember { mutableStateOf<String?>(null) }
        val detail = connectError?.errorDetail(ctx)
        if (detail != null) retainedDetail.value = detail
        val retryLive = detail != null && canConnect && !state.connecting
        VerticalDisclosure(visible = detail != null) {
            retainedDetail.value?.let { message ->
                ErrorInline(
                    message = message,
                    retryLabel = if (canConnect && !state.connecting) {
                        stringResource(R.string.action_retry)
                    } else {
                        null
                    },
                    onRetry = if (canConnect && !state.connecting) {
                        { if (retryLive) onConnect(fallbackName) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Dimens.space8))
            }
        }

        AppButton(
            onClick = { if (!state.connecting) onConnect(fallbackName) },
            enabled = canConnect && !state.connecting,
            // Keep the label: the Connect CTA is the screen's only action, so it must
            // stay named while the request runs (§5.3, §7). Busy reads through the
            // disabled styling; an iconless button has no leading slot to swap.
            loading = state.connecting,
            size = AppButtonSize.M,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_provider_connect"),
        ) {
            Text(stringResource(R.string.action_connect))
        }
        Spacer(Modifier.height(Dimens.space24))
    }
}

@Composable
internal fun ConnectModelPicker(
    models: List<String>,
    picked: String?,
    favorites: Set<String>,
    onPick: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onConfirm: () -> Unit,
    onSkipModel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        ModelPickerList(
            models = models,
            picked = picked,
            favorites = favorites,
            onPick = onPick,
            onToggleFavorite = onToggleFavorite,
            fillRemainingHeight = true,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.height(Dimens.space16))

        AppButton(
            onClick = onConfirm,
            enabled = picked != null,
            size = AppButtonSize.M,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter())
                .testTag("connect_confirm"),
        ) { Text(stringResource(R.string.action_save)) }
        Spacer(Modifier.height(Dimens.space8))
        AppTextButton(
            onClick = onSkipModel,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter())
                .testTag("connect_skip_model"),
        ) {
            Text(stringResource(R.string.prov_connect_no_model))
        }
        Spacer(Modifier.height(Dimens.space24))
    }
}

/**
 * The model search + list half of the picker. The settings flow renders it
 * full-screen ([fillRemainingHeight], confirm actions live in
 * [ConnectModelPicker] under it); the onboarding wizard embeds it inline in its
 * scrollable step, where the list wraps and is capped instead.
 */
@Composable
internal fun ModelPickerList(
    models: List<String>,
    picked: String?,
    favorites: Set<String>,
    onPick: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    fillRemainingHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    val modelQuery = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    // Case-insensitive substring filter, like ProviderDetailScreen's model list;
    // memoized so picks and favorite toggles do not re-filter the whole list.
    val query = modelQuery.text.toString().trim()
    val visibleModels = remember(models, query) {
        models.filter { query.isBlank() || it.contains(query, ignoreCase = true) }
    }

    Column(modifier) {
        // The count line was removed: a bare caption between the header and the search
        // field attached to both, and the list itself shows what is available (§5.6).
        SectionHeader(stringResource(R.string.prov_pick_default_model))
        AppSearchBar(
            state = modelQuery,
            hint = stringResource(R.string.models_search_hint),
            clearDescription = stringResource(R.string.cd_clear_search),
            modifier = Modifier.padding(vertical = Dimens.space4),
            testTag = "connect_model_search",
        )
        Spacer(Modifier.height(Dimens.space8))

        LazyColumn(
            Modifier
                .fillMaxWidth()
                .selectableGroup()
                .then(
                    if (fillRemainingHeight) Modifier.weight(1f)
                    else Modifier.heightIn(max = Dimens.modelListMaxHeight)
                ),
            verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
        ) {
            if (visibleModels.isEmpty()) {
                item(key = "connect_models_no_matches", contentType = "empty") {
                    EmptyState(
                        size = app.frank.ui.EmptyStateSize.SECTION,
                        title = stringResource(R.string.models_no_matches),
                        icon = ImageVector.vectorResource(R.drawable.search),
                    )
                }
            } else {
                itemsIndexed(visibleModels, key = { _, it -> it }, contentType = { _, _ -> "modelrow" }) { index, model ->
                    val isPicked = picked == model
                    ExpressiveListItem(
                        headline = model,
                        selected = isPicked,
                        selectionRole = Role.RadioButton,
                        position = stackedListItemPosition(index, visibleModels.size),
                        modifier = Modifier
                            .padding(horizontal = screenGutter())
                            .testTag("connect_model_$model")
                            .then(animatedListItem()),
                        trailing = {
                            AppIconButton(
                                onClick = { onToggleFavorite(model) },
                                modifier = Modifier.testTag("connect_fav_$model"),
                            ) {
                                Icon(
                                    if (model in favorites) ImageVector.vectorResource(R.drawable.star_fill) else ImageVector.vectorResource(
                                        R.drawable.star_outline
                                    ),
                                    contentDescription = stringResource(
                                        if (model in favorites) R.string.cd_unfavorite else R.string.cd_favorite,
                                    ),
                                    tint = when {
                                        model in favorites -> MaterialTheme.colorScheme.primary
                                        isPicked -> MaterialTheme.colorScheme.onSecondaryContainer
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        },
                        onClick = { onPick(model) },
                        onClickLabel = model,
                    )
                }
            }
        }
    }
}
