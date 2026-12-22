package app.frank.ui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R

/**
 * The skeleton every routed detail screen shares: a [Scaffold] whose top bar is the
 * screen's name, whose leading action is Back, and whose content receives the bar's
 * [PaddingValues] for [SettingsContentColumn] / [contentColumn] to consume.
 *
 * One home for three facts that must not be re-typed per screen:
 * - the back button's icon and its content description ([R.string.cd_back]);
 * - the inset contract: the shell owns the `Scaffold`, so the body applies
 *   `.padding(padding).consumeWindowInsets(padding)` once (see [SettingsContentColumn]);
 * - a floating action button's collapse-on-scroll: pass [fab], keep the
 *   [FabExpandState] it hands you, and the shell attaches the nested-scroll
 *   connection. A screen cannot ship a FAB that forgets its scroll link.
 *
 * Not a fit, and deliberately left on a bare `Scaffold`: tab roots (they pass
 * `tabRootContentWindowInsets()`), the chat transcript, and surfaces that own a
 * pager or a custom search bar as their top bar.
 */
@Composable
fun RoutedScreen(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    /** testTag for the back button, for screens whose tests select it. */
    backTestTag: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    /** Single-action FAB, wired to the scaffold's scroll. See [AppFab]. */
    fab: (@Composable (FabExpandState) -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val fabState = rememberFabExpandState()
    Scaffold(
        modifier = if (fab == null) {
            modifier
        } else {
            modifier.nestedScroll(fabState.nestedScrollConnection)
        },
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    if (onBack != null) {
                        AppIconButton(
                            onClick = onBack,
                            modifier = if (backTestTag == null) {
                                Modifier
                            } else {
                                Modifier.testTag(backTestTag)
                            },
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.arrow_back),
                                contentDescription = stringResource(R.string.cd_back),
                            )
                        }
                    }
                },
                actions = actions,
            )
        },
        snackbarHost = snackbarHost,
        floatingActionButton = { fab?.invoke(fabState) },
        content = content,
    )
}
