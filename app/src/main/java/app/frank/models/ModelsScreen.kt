package app.frank.models

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.connections.ConnectionRegistry
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppIconButton
import app.frank.ui.AppSearchBar
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.EmptyStateSize
import app.frank.ui.ErrorInline
import app.frank.ui.ExpressiveListItem
import app.frank.ui.FlexibleSelector
import app.frank.ui.StackedListItemPosition
import app.frank.ui.WriteFailureBanner
import app.frank.ui.animatedListItem
import app.frank.ui.EffectsCrossfade
import app.frank.ui.effectsContentTransform
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

data class ModelsScreenDeps(
    val registry: ConnectionRegistry,
    val modelSelection: ModelSelection,
) {
    companion object {
        fun fromGraph(): ModelsScreenDeps =
            ModelsScreenDeps(App.graph.registry, App.graph.modelSelection)
    }
}

/** Wires the [ModelsViewModel] (created against [deps] so tests can inject their
 *  own) and renders [ModelsSectionContent] from its state. */
@Composable
fun ModelsSection(
    onPicked: () -> Unit = {},
    onAddConnection: () -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(),
    deps: ModelsScreenDeps = ModelsScreenDeps.fromGraph(),
    vm: ModelsViewModel = viewModel(initializer = { ModelsViewModel(deps) }),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(vm) {
        vm.effects.collect { onPicked() }
    }

    ModelsSectionContent(
        unified = state.unified,
        hasConnections = state.hasConnections,
        validating = state.validating,
        failed = state.failed,
        writeFailed = state.writeFailed,
        contentPadding = contentPadding,
        onPick = vm::pick,
        onToggleFavorite = vm::toggleFavorite,
        onRetry = vm::retry,
        onRetryPersist = vm::retryPersist,
        onAddConnection = onAddConnection,
    )
}

@Composable
internal fun ModelsSectionContent(
    unified: ImmutableList<UnifiedModel>,
    hasConnections: Boolean = false,
    validating: Boolean = false,
    failed: Boolean = false,
    writeFailed: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(),
    onPick: (UnifiedModel) -> Unit = {},
    onToggleFavorite: (UnifiedModel) -> Unit = {},
    onRetry: () -> Unit = {},
    onRetryPersist: () -> Unit = {},
    onAddConnection: () -> Unit = {},
) {
    val anyFavorite = hasAnyFavorite(unified)

    var filter by rememberSaveable { mutableStateOf(ModelFilter.ALL) }
    val effectiveFilter = fallbackFilter(filter, anyFavorite)
    LaunchedEffect(anyFavorite) {
        filter = fallbackFilter(filter, anyFavorite)
    }
    val query = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .contentColumn()
                .fillMaxSize(),
        ) {
            WriteFailureBanner(
                failed = writeFailed,
                onRetry = onRetryPersist,
                modifier = Modifier.padding(horizontal = screenGutter(), vertical = Dimens.space8),
            )

            // Search first: it is the screen's primary action and stays visible
            // directly under the app bar while the IME is up. Filters narrow the
            // results the field produces, so they follow it.
            AppSearchBar(
                state = query,
                hint = stringResource(R.string.models_search_hint),
                clearDescription = stringResource(R.string.cd_clear_search),
                modifier = Modifier.padding(vertical = Dimens.space8),
                testTag = "modelSearch",
            )

            if (hasConnections || unified.isNotEmpty()) {
                ModelsFilterGroup(
                    filter = effectiveFilter,
                    anyFavorite = anyFavorite,
                    onFilter = { filter = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = screenGutter(), vertical = Dimens.space8),
                )
            }

            // The pinned header above is independent of the keyboard: only the
            // results viewport takes the IME inset, so typing never moves the
            // field or the filters.
            Box(
                Modifier
                    .weight(1f)
                    .imePadding(),
            ) {
                ModelsResults(
                    unified = unified,
                    query = query,
                    effectiveFilter = effectiveFilter,
                    hasConnections = hasConnections,
                    validating = validating,
                    failed = failed,
                    contentPadding = contentPadding,
                    onPick = onPick,
                    onToggleFavorite = onToggleFavorite,
                    onRetry = onRetry,
                    onAddConnection = onAddConnection,
                )
            }
        }
    }
}

/**
 * The results slot under the pinned search header. It reads the query text, so
 * a keystroke recomposes the results (and their empty states) instead of the
 * banner, the filter group and the rest of the section's scope.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelsResults(
    unified: ImmutableList<UnifiedModel>,
    query: TextFieldState,
    effectiveFilter: ModelFilter,
    hasConnections: Boolean,
    validating: Boolean,
    failed: Boolean,
    contentPadding: PaddingValues,
    onPick: (UnifiedModel) -> Unit,
    onToggleFavorite: (UnifiedModel) -> Unit,
    onRetry: () -> Unit,
    onAddConnection: () -> Unit,
) {
    val queryText = query.text.toString()
    val visible = remember(unified, effectiveFilter, queryText) {
        filterModelsByQuery(filterModels(unified, effectiveFilter), queryText)
    }
    // A full empty state does not fit the viewport the IME leaves on a compact
    // phone; the compact size keeps its message readable above the keyboard.
    // Without the IME the full, centred state is unchanged.
    val emptyStateSize =
        if (WindowInsets.isImeVisible) EmptyStateSize.COMPACT else EmptyStateSize.FULL
    val phase = when {
        unified.isNotEmpty() && visible.isEmpty() -> 1
        unified.isNotEmpty() -> 2
        validating -> 3
        failed -> 4
        else -> 0
    }
    EffectsCrossfade(targetState = phase, label = "modelsPhase") { p ->
        when (p) {
            0 -> ModelStateSlot {
                EmptyState(
                    title = stringResource(
                        if (hasConnections) R.string.models_empty
                        else R.string.models_no_connections
                    ),
                    icon = ImageVector.vectorResource(R.drawable.memory),
                    size = emptyStateSize,
                    action = if (hasConnections) null else {
                        {
                            AppFilledTonalButton(
                                onClick = onAddConnection,
                                modifier = Modifier.testTag("modelsEmptyAddConnection"),
                            ) {
                                Text(stringResource(R.string.models_add_connection))
                            }
                        }
                    },
                )
            }

            1 -> ModelStateSlot {
                EmptyState(
                    title = stringResource(R.string.models_no_matches),
                    icon = ImageVector.vectorResource(R.drawable.search),
                    size = emptyStateSize,
                )
            }

            3 -> ModelStateSlot {
                val loadingLabel = stringResource(R.string.loading_models)
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppLoadingIndicator(
                        Modifier.size(Dimens.progressIndicatorSize),
                        contentDescription = loadingLabel,
                    )
                    Spacer(Modifier.height(Dimens.space8))
                    Text(
                        loadingLabel,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            4 -> ModelStateSlot {
                ErrorInline(
                    message = stringResource(R.string.models_connect_failed),
                    retryLabel = stringResource(R.string.action_retry),
                    onRetry = onRetry,
                    modifier = Modifier.padding(
                        horizontal = screenGutter(),
                        vertical = Dimens.space24,
                    ),
                )
            }

            else -> LazyColumn(
                Modifier
                    .fillMaxSize()
                    .selectableGroup(),
                contentPadding = PaddingValues(
                    top = Dimens.space8,
                    bottom = Dimens.space24 + contentPadding.calculateBottomPadding(),
                ),
                verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
            ) {
                itemsIndexed(
                    visible,
                    key = { _, it -> it.key },
                    contentType = { _, _ -> "modelrow" },
                ) { index, model ->
                    ModelListRow(
                        model = model,
                        onPick = { onPick(model) },
                        onToggleFavorite = { onToggleFavorite(model) },
                        position = stackedListItemPosition(index, visible.size),
                        modifier = animatedListItem(),
                    )
                }
            }
        }
    }
}

/**
 * A short state (empty, no matches, loading or error) in one slot. It is a
 * [LazyColumn] so that when the IME leaves less room than the state needs, the
 * state scrolls instead of clipping; with room to spare the arrangement keeps it
 * centred exactly as before.
 */
@Composable
private fun ModelStateSlot(content: @Composable () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
    ) {
        item(key = "state", contentType = "modelstate") { content() }
    }
}

@Composable
internal fun ModelsFilterGroup(
    filter: ModelFilter,
    anyFavorite: Boolean,
    onFilter: (ModelFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val allLabel = stringResource(R.string.models_filter_all)
    val favoritesLabel = stringResource(R.string.models_filter_favorites)
    val selectedLabel = when (filter) {
        ModelFilter.ALL -> allLabel
        ModelFilter.FAVORITES -> favoritesLabel
    }
    FlexibleSelector(
        options = listOf(
            ModelFilter.ALL to allLabel,
            ModelFilter.FAVORITES to favoritesLabel,
        ).toImmutableList(),
        selected = filter,
        onSelect = onFilter,
        enabledFor = { it != ModelFilter.FAVORITES || anyFavorite },
        // Per-chip `selected`/RadioButton semantics come from FlexibleSelector;
        // the weight-distributed full-width row announces the active filter to TalkBack.
        modifier = modifier
            .testTag("models_filter_group")
            .semantics { stateDescription = selectedLabel },
    )
}

@Composable
internal fun ModelListRow(
    model: UnifiedModel,
    onPick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
) {
    val scheme = MaterialTheme.colorScheme
    val subtitle = model.providerName.orEmpty()
    val starTint = when {
        model.favorite -> scheme.primary
        model.selected -> scheme.onSecondaryContainer
        else -> scheme.onSurfaceVariant
    }
    ExpressiveListItem(
        headline = model.label,
        supportingText = subtitle.ifEmpty { null },
        position = position,
        modifier = Modifier
            .padding(horizontal = screenGutter())
            .testTag("model_${model.key}")
            .then(modifier),
        trailing = {
            AppIconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.testTag("fav_toggle_${model.key}"),
            ) {
                val starTransform = effectsContentTransform()
                AnimatedContent(
                    targetState = model.favorite,
                    transitionSpec = { starTransform },
                    label = "modelFavoriteStar",
                ) { favorite ->
                    Icon(
                        if (favorite) ImageVector.vectorResource(R.drawable.star_fill) else ImageVector.vectorResource(
                            R.drawable.star_outline
                        ),
                        contentDescription = stringResource(
                            if (favorite) R.string.cd_unfavorite else R.string.cd_favorite,
                        ),
                        tint = starTint,
                    )
                }
            }
        },
        selected = model.selected,
        selectionRole = Role.RadioButton,
        onClick = onPick,
    )
}
