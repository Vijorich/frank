package app.frank.providers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.R
import app.frank.models.ModelsSection
import app.frank.ui.AppFab
import app.frank.ui.AppIconButton
import app.frank.ui.rememberFabExpandState
import kotlinx.serialization.Serializable

@Serializable
enum class ConnectionsSection { PROVIDERS, MODELS }

@Composable
fun ProvidersListScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onOpenDetail: (String) -> Unit = {},
    onAddProvider: () -> Unit = {},
    selectedProviderId: String? = null,
    deps: ProvidersScreenDeps = ProvidersScreenDeps.fromGraph(),
    vm: ProvidersViewModel = viewModel { ProvidersViewModel(deps) },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val fab = rememberFabExpandState()
    Scaffold(
        modifier = modifier.nestedScroll(fab.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.providers_title)) },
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
        floatingActionButton = {
            AppFab(
                label = stringResource(R.string.providers_add),
                icon = ImageVector.vectorResource(R.drawable.add),
                onClick = onAddProvider,
                state = fab,
                modifier = Modifier.testTag("providersAddFab"),
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(
                    start = padding.calculateStartPadding(LocalLayoutDirection.current),
                    top = padding.calculateTopPadding(),
                    end = padding.calculateEndPadding(LocalLayoutDirection.current),
                )
                .consumeWindowInsets(padding),
        ) {
            ProvidersSection(
                state = state,
                onOpenDetail = onOpenDetail,
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding()),
                selectedProviderId = selectedProviderId,
            )
        }
    }
}

@Composable
fun ModelsPickerScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onPicked: () -> Unit = {},
    onAddConnection: () -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.models_title)) },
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
        Box(
            Modifier
                .fillMaxSize()
                .padding(
                    start = padding.calculateStartPadding(LocalLayoutDirection.current),
                    top = padding.calculateTopPadding(),
                    end = padding.calculateEndPadding(LocalLayoutDirection.current),
                )
                .consumeWindowInsets(padding),
        ) {
            ModelsSection(
                onPicked = onPicked,
                onAddConnection = onAddConnection,
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding()),
            )
        }
    }
}
