package app.frank.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/** The content column's width cap, shared by every screen that centres its body.
 *  Applies only off COMPACT: on a phone the column is the window, and a window that
 *  still reports COMPACT mid-resize must not jump to the cap for one frame. [list]
 *  picks the wider list/detail token. */
@Composable
fun Modifier.contentColumn(list: Boolean = false): Modifier =
    if (LocalWidthClass.current == WidthClass.COMPACT) {
        this
    } else {
        cappedContentColumn(list)
    }

/** The same cap at every width class, for surfaces that cap even on a phone (a
 *  settings body, a callout, a pager inside an already-gated column). */
fun Modifier.cappedContentColumn(list: Boolean = false): Modifier =
    widthIn(max = if (list) Dimens.contentListMaxWidth else Dimens.contentMaxWidth)

/** The shared body of the settings-style screens: centered, width-capped, scrolling. */
@Composable
fun SettingsContentColumn(
    padding: PaddingValues,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .cappedContentColumn()
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .verticalScroll(rememberScrollState())
                .then(modifier),
            content = content,
        )
    }
}
