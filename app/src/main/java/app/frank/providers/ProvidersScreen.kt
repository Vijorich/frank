package app.frank.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import app.frank.App
import app.frank.R
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.chipLabel
import app.frank.models.ModelSelection
import app.frank.ui.AppLoadingIndicator
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveTrailingIcon
import app.frank.ui.LocalWidthClass
import app.frank.ui.StackedListItemPosition
import app.frank.ui.WidthClass
import app.frank.ui.animatedListItem
import app.frank.ui.EffectsCrossfade
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import kotlinx.coroutines.flow.StateFlow

data class ProvidersScreenDeps(
    val registry: ConnectionRegistry,
    val modelSelection: ModelSelection,
) {
    fun connectionsState(): StateFlow<List<Pair<ProviderConnection, ConnectionStatus>>> =
        registry.connections

    companion object {
        fun fromGraph(): ProvidersScreenDeps =
            ProvidersScreenDeps(App.graph.registry, App.graph.modelSelection)
    }
}

@Composable
fun ProvidersSection(
    state: ProvidersUiState,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    selectedProviderId: String? = null,
) {
    val connections = state.connections
    val expanded = LocalWidthClass.current == WidthClass.EXPANDED

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val pane = when {
            connections.isEmpty() && state.loading -> ProvidersListPane.LOADING
            connections.isEmpty() -> ProvidersListPane.EMPTY
            else -> ProvidersListPane.LIST
        }
        EffectsCrossfade(
            targetState = pane,
            modifier = Modifier.fillMaxSize(),
            label = "providersListContent",
        ) { currentPane ->
            when (currentPane) {
                ProvidersListPane.LOADING -> {
                    // The store has not emitted yet: show progress instead of a false
                    // "no providers yet" (the empty state is suppressed while loading).
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val loadingLabel = stringResource(R.string.loading_connections)
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Dimens.space8),
                        ) {
                            AppLoadingIndicator(
                                modifier = Modifier.size(Dimens.progressIndicatorSize),
                                contentDescription = loadingLabel,
                            )
                            Text(loadingLabel, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                ProvidersListPane.EMPTY -> EmptyState(
                    title = stringResource(R.string.providers_empty),
                    icon = ImageVector.vectorResource(R.drawable.cloud),
                    modifier = Modifier.fillMaxSize(),
                )

                ProvidersListPane.LIST -> LazyColumn(
                    modifier = Modifier
                        .contentColumn()
                        .fillMaxSize()
                        .selectableGroup(),
                    contentPadding = PaddingValues(
                        top = Dimens.space8,
                        bottom = Dimens.scrollFabClearance + contentPadding.calculateBottomPadding(),
                    ),
                    verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
                ) {
                    itemsIndexed(connections, key = { _, it -> "cloud_${it.first.id}" }, contentType = { _, _ -> "providerrow" }) { index, (conn, status) ->
                        val pos = stackedListItemPosition(index, connections.size)
                        ProviderRow(
                            conn = conn,
                            status = status,
                            onClick = { onOpenDetail(conn.id) },
                            position = pos,
                            // Answered inside the row, not in this item scope.
                            routeSelected = { expanded && selectedProviderId == conn.id },
                            showRouteSelection = expanded,
                            modifier = animatedListItem(),
                        )
                    }
                }
            }
        }
    }

}

@Composable
private fun ProviderRow(
    conn: ProviderConnection,
    status: ConnectionStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
    routeSelected: () -> Boolean = { false },
    showRouteSelection: Boolean = false,
) {
    val ctx = LocalContext.current
    val statusLabel = status.chipLabel(ctx)
    val selected = routeSelected()
    val kindLabel = providerChoiceLabel(conn.kind, conn.baseUrl)
    val subtitle =
        conn.modelId?.let { stringResource(R.string.prov_row_subtitle, kindLabel, it) } ?: kindLabel
    // Connected is the row's resting state; a disconnected connection reads inactive
    // through muted text instead of a repeated status word. Errors and live checks
    // add one small glyph before the navigation chevron; the spoken label rides on
    // the row's stateDescription.
    val muted = status is ConnectionStatus.Disconnected
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = screenGutter())
    ) {
        ExpressiveListItem(
            headline = conn.displayName,
            supportingText = subtitle,
            position = position,
            contentColor = if (muted) scheme.onSurfaceVariant else Color.Unspecified,
            supportingContentColor = if (muted) scheme.onSurfaceVariant else Color.Unspecified,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { stateDescription = statusLabel }
                .testTag("provider-row-${conn.id}"),
            selected = selected,
            selectionRole = if (showRouteSelection) Role.RadioButton else null,
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space4),
                ) {
                    // The row's status signal only when it has something to say beyond
                    // the resting connected look; the spoken state lives on the row.
                    if (!showRouteSelection) {
                        ConnectionStatusIndicator(
                            status = status,
                            modifier = Modifier.testTag("provider-status-${conn.id}"),
                        )
                    }
                    // The row opens the detail screen: the chevron is that promise
                    // (§2.4), always the last trailing slot. In route-selection mode
                    // the tap selects instead of navigating, so the promise would lie.
                    if (!showRouteSelection) {
                        ExpressiveTrailingIcon(
                            ImageVector.vectorResource(R.drawable.chevron_right),
                        )
                    }
                }
            },
            onClick = onClick,
        )
    }
}

/** The three same-slot alternatives of the providers list body. */
private enum class ProvidersListPane { LOADING, EMPTY, LIST }
