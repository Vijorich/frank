package app.frank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.frank.R

/**
 * The dialog body's mode.
 *
 * - [SCROLLED] is the editor default: a `verticalScroll` column with the shared
 *   16dp vertical inset, so a form taller than the window scrolls.
 * - [FILLING] hands the remaining height to a non-scrolling body, for a screen
 *   whose own children take weight (the context-block editor's full-height
 *   field). The 16dp vertical inset belongs to the body then: its first and last
 *   elements own their own spacing.
 */
enum class FullscreenDialogBody { SCROLLED, FILLING }

@Composable
fun AppFullscreenDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null,
    /** Bottom-anchored slot OUTSIDE the scroll column (the DirtySaveBar home). */
    bottomBar: (@Composable () -> Unit)? = null,
    snackbarHost: (@Composable () -> Unit)? = null,
    body: FullscreenDialogBody = FullscreenDialogBody.SCROLLED,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(modifier.fillMaxSize()) {
            // The dialog is its own window behind the bars; tint its status icons.
            SystemBarIconAppearance()
            EditorDialogScaffold(
                onDismissRequest = onDismissRequest,
                title = title,
                modifier = Modifier.fillMaxSize(),
                actions = actions,
                bottomBar = bottomBar,
                snackbarHost = snackbarHost,
                body = body,
                content = content,
            )
        }
    }
}

/**
 * Adaptive editor host: the full-window surface at compact widths and a bounded
 * floating dialog at medium/expanded. Call-site behavior is unchanged: the sticky
 * save bar and snackbar stay outside the scrolling content in both branches.
 */
@Composable
fun AppAdaptiveEditorDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    snackbarHost: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalWidthClass.current == WidthClass.COMPACT) {
        AppFullscreenDialog(
            onDismissRequest = onDismissRequest,
            title = title,
            modifier = modifier,
            actions = actions,
            bottomBar = bottomBar,
            snackbarHost = snackbarHost,
            content = content,
        )
        return
    }
    FloatingDialogSurface(
        onDismissRequest = onDismissRequest,
        modifier = modifier.testTag("adaptive-editor-floating"),
    ) {
        EditorDialogScaffold(
            onDismissRequest = onDismissRequest,
            title = title,
            modifier = Modifier.fillMaxWidth(),
            actions = actions,
            bottomBar = bottomBar,
            snackbarHost = snackbarHost,
            // The floating plate is bounded by its height cap, not the window: a
            // short form wraps its content instead of stretching to the cap.
            fillContent = false,
            content = content,
        )
    }
}

/**
 * The body both editor hosts share: the close action, title and [actions] row,
 * the content column bounded to [Dimens.formContentMaxWidth], then the bottom bar
 * and snackbar host outside the scroll. [fillContent] pins the content column to
 * the space left under the header (the full-window host); cleared, the floating
 * plate lets it wrap its content.
 */
@Composable
private fun EditorDialogScaffold(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    snackbarHost: (@Composable () -> Unit)? = null,
    fillContent: Boolean = true,
    body: FullscreenDialogBody = FullscreenDialogBody.SCROLLED,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            // safeDrawing is max(nav bar, IME), not the sum: applying
            // navigationBarsPadding and imePadding separately left a dead
            // nav-bar band above the keyboard.
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = TopAppBarDefaults.TopAppBarExpandedHeight)
                .padding(horizontal = Dimens.space8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIconButton(
                onClick = onDismissRequest,
                tooltip = stringResource(R.string.cd_close),
            ) {
                Icon(
                    ImageVector.vectorResource(R.drawable.close),
                    contentDescription = stringResource(R.string.cd_close)
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier
                    .weight(1f)
                    .heading()
                    .padding(horizontal = Dimens.space8),
            )
            if (actions != null) actions()
        }
        when (body) {
            FullscreenDialogBody.SCROLLED -> Column(
                Modifier
                    .weight(1f, fill = fillContent)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = Dimens.space16),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier
                        .widthIn(max = Dimens.formContentMaxWidth)
                        .padding(horizontal = screenGutter()),
                    content = content,
                )
            }

            FullscreenDialogBody.FILLING -> Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier
                        .widthIn(max = Dimens.formContentMaxWidth)
                        .fillMaxSize(),
                    content = content,
                )
            }
        }
        if (bottomBar != null) bottomBar()
        if (snackbarHost != null) snackbarHost()
    }
}
