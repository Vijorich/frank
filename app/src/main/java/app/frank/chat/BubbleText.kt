@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.frank.chat

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import app.frank.R
import app.frank.ui.AppTextButton
import app.frank.ui.Dimens
import app.frank.ui.SelectionToolbarReveal
import app.frank.ui.VerticalDisclosure
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.DefaultMarkdownAnimation
import com.mikepenz.markdown.model.MarkdownTypography
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.rememberStreamingMarkdownState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun ExpandableMessageBlock(
    id: String,
    icon: ImageVector,
    title: String,
    expandContentDescription: Int,
    collapseContentDescription: Int,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    enabled: Boolean = true,
    initiallyExpanded: Boolean = false,
    trailingWhenCollapsed: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(id) { mutableStateOf(initiallyExpanded) }
    // A block opened as the answer (a reasoning-only final reply) unfolds on
    // its first appearance instead of starting committed (DESIGN.md §3.5
    // "Chat answer reveal"). The gate is saveable so a restored/recomposed
    // block does not replay the reveal.
    var initialReveal by rememberSaveable("$id:reveal") {
        mutableStateOf(!initiallyExpanded)
    }
    LaunchedEffect(id) {
        if (!initialReveal) initialReveal = true
    }
    Column(modifier) {
        ProcessRow(
            onClick = if (enabled) {
                { expanded = !expanded }
            } else {
                null
            },
            onClickLabel = stringResource(
                if (expanded) collapseContentDescription else expandContentDescription
            ),
            stateDescription = stringResource(
                if (expanded) R.string.cd_expanded else R.string.cd_collapsed
            ),
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(Dimens.iconRow)
            )
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            if (!expanded && trailingWhenCollapsed != null) trailingWhenCollapsed()
            if (enabled) {
                Icon(
                    if (expanded) ImageVector.vectorResource(R.drawable.keyboard_arrow_up) else ImageVector.vectorResource(
                        R.drawable.keyboard_arrow_down
                    ),
                    // The row's onClickLabel already names the action; a second
                    // contentDescription on the glyph makes TalkBack say it twice.
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(Dimens.iconRow),
                )
            }
        }
        VerticalDisclosure(visible = expanded && initialReveal) {
            // The ProcessRow above puts its content on the 16dp line; the
            // expanded payload must land there too, not on the 8dp surface edge.
            Box(Modifier.padding(horizontal = Dimens.space16, vertical = Dimens.space8)) {
                content()
            }
        }
    }
}

@Composable
fun ReasoningBlock(
    msg: StoredMessage,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
) {
    if (msg.reasoning.isBlank()) return
    ExpandableMessageBlock(
        id = msg.id,
        icon = ImageVector.vectorResource(R.drawable.lightbulb),
        title = stringResource(R.string.chat_reasoning_title),
        expandContentDescription = R.string.cd_expand_reasoning,
        collapseContentDescription = R.string.cd_collapse_reasoning,
        modifier = modifier,
        initiallyExpanded = initiallyExpanded,
        content = {
            SelectionContainer {
                Text(
                    msg.reasoning,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = Dimens.space4),
                )
            }
        },
    )
}

@Composable
internal fun AssistantBodyText(
    msg: StoredMessage,
    streaming: Boolean,
    selectionState: SelectionState,
    toolbarProvider: SelectionToolbarProvider,
) {
    if (msg.text.isBlank()) return
    val textStyle = MaterialTheme.typography.bodyLarge
    val textColor = if (msg.isError) MaterialTheme.colorScheme.onErrorContainer
    else MaterialTheme.colorScheme.onSurface

    if (streaming) {
        StreamingMarkdown(msg, textStyle, textColor)
    } else if (msg.text.length <= SYNC_MARKDOWN_PARSE_LIMIT) {
        // Short text parses in well under a frame — keep it synchronous so selection
        // affordances exist from the very first composition.
        MarkdownText(
            remember(msg.id, msg.text) { parsedMarkdown(msg.id, msg.text) },
            msg.text, selectionState, toolbarProvider, textStyle, textColor,
        )
    } else {
        // Long coach answers parse off the main thread: plain text renders for the
        // first frame, then the parsed state lands and recomposes (the list prewarm
        // usually fills the cache before history bubbles even compose).
        var mdState by remember(msg.id, msg.text) {
            mutableStateOf(
                if (markdownCached(msg.id, msg.text)) parsedMarkdown(
                    msg.id,
                    msg.text
                ) else null
            )
        }
        LaunchedEffect(msg.id, msg.text) {
            if (mdState == null) {
                mdState = withContext(Dispatchers.Default) { parsedMarkdown(msg.id, msg.text) }
            }
        }
        val settled = mdState
        if (settled == null) {
            Text(msg.text, style = textStyle, color = textColor)
        } else {
            MarkdownText(settled, msg.text, selectionState, toolbarProvider, textStyle, textColor)
        }
    }
}

/** Above this length a markdown parse moves off the main thread (see AssistantBodyText). */
private const val SYNC_MARKDOWN_PARSE_LIMIT = 1_000

@Composable
private fun MarkdownText(
    state: State,
    rawText: String,
    selectionState: SelectionState,
    toolbarProvider: SelectionToolbarProvider,
    textStyle: TextStyle,
    textColor: Color,
) {
    if (state is State.Error) {
        Text(rawText, style = textStyle, color = textColor)
        return
    }
    CompositionLocalProvider(
        LocalTextContextMenuDropdownProvider provides toolbarProvider,
        LocalTextContextMenuToolbarProvider provides toolbarProvider,
    ) {
        SelectionContainer(state = selectionState) {
            Markdown(
                state = state,
                colors = markdownColor(text = textColor),
                typography = assistantMarkdownTypography(textStyle),
                components = assistantMarkdownComponents,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

internal class SelectionToolbarProvider : TextContextMenuProvider {
    private val mutatorMutex = MutatorMutex()

    var session: Session? by mutableStateOf(null)
        private set

    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        val s = Session(dataProvider)
        mutatorMutex.mutate {
            try {
                session = s
                s.awaitClose()
            } finally {
                session = null
            }
        }
    }

    class Session(val dataProvider: TextContextMenuDataProvider) {
        private val channel = Channel<Unit>()
        fun close() {
            channel.trySend(Unit)
        }

        suspend fun awaitClose() {
            channel.receive()
        }
    }
}


@Composable
internal fun SelectionToolbarPopup(
    visible: Boolean,
    /** Selection bounds in the anchor's coordinates; a provider so the anchor-coordinate
     *  state is read in this tiny popup scope, never in the message bubble above it. */
    bounds: () -> Rect?,
    onCopy: () -> Unit,
    onQuote: (() -> Unit)?,
    onDismiss: () -> Unit,
    toolbarTag: String,
) {
    val density = LocalDensity.current
    val marginPx = with(density) { Dimens.space8.roundToPx() }
    val resolved by remember(bounds) { computedStateOf { bounds() } }
    // Keep the last selection bounds so clearing the selection does not move the
    // toolbar while its exit animation runs.
    val lastBounds = remember { mutableStateOf<Rect?>(null) }
    SideEffect {
        if (visible && resolved != null) lastBounds.value = resolved
    }
    // Latch the callbacks at the visible -> hidden edge so the exiting toolbar
    // keeps the text/actions it opened with (a cleared selection must not copy
    // an empty string or dismiss a second time).
    val actions = remember { ToolbarActions() }
    if (visible) {
        actions.onCopy = onCopy
        actions.onQuote = onQuote
        actions.onDismiss = onDismiss
    }
    val revealState = remember { MutableTransitionState(false) }
    revealState.targetState = visible
    if (revealState.currentState || revealState.targetState) {
        // While the toolbar exits, keep the bounds it opened with even if the
        // live selection rect is still changing under the fade.
        val activeBounds = if (visible) resolved ?: lastBounds.value else lastBounds.value
        Popup(
            popupPositionProvider = remember(activeBounds, marginPx) {
                object : PopupPositionProvider {
                    override fun calculatePosition(
                        anchorBounds: IntRect,
                        windowSize: IntSize,
                        layoutDirection: LayoutDirection,
                        popupContentSize: IntSize,
                    ): IntOffset {
                        val selLeft =
                            anchorBounds.left + (activeBounds?.left?.roundToInt() ?: 0)
                        val selRight =
                            anchorBounds.left + (activeBounds?.right?.roundToInt()
                                ?: anchorBounds.width)
                        val selWidth = (selRight - selLeft).coerceAtLeast(0)
                        val selTop =
                            anchorBounds.top + (activeBounds?.top?.roundToInt() ?: 0)
                        val x = (selLeft + (selWidth - popupContentSize.width) / 2)
                            .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
                        val y = (selTop - popupContentSize.height - marginPx).coerceAtLeast(0)
                        return IntOffset(x, y)
                    }
                }
            },
            onDismissRequest = actions.onDismiss,
        ) {
            SelectionToolbarReveal(visibleState = revealState) {
                // M3E's purpose-built floating container for contextual actions on body
                // text: it owns the pill shape, popup tone and elevation. Its expanded
                // state follows the reveal; the popup's scale/fade is the visible
                // entry/exit motion (DESIGN.md §3.5 "Selection toolbar").
                val active = revealState.targetState
                HorizontalFloatingToolbar(
                    expanded = active,
                    modifier = Modifier
                        .testTag(toolbarTag)
                        .then(if (active) Modifier else Modifier.clearAndSetSemantics {}),
                ) {
                    val quoteAction = actions.onQuote
                    AppTextButton(
                        onClick = actions.onCopy,
                        enabled = active,
                        modifier = Modifier.testTag("msgSelectionCopy"),
                    ) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.content_copy),
                            contentDescription = stringResource(R.string.action_copy),
                            modifier = Modifier.size(Dimens.iconSmall),
                        )
                        Spacer(Modifier.width(Dimens.space4))
                        Text(stringResource(R.string.action_copy))
                    }
                    if (quoteAction != null) {
                        AppTextButton(
                            onClick = quoteAction,
                            enabled = active,
                            modifier = Modifier.testTag("msgSelectionQuote"),
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.format_quote),
                                contentDescription = stringResource(R.string.action_quote),
                                modifier = Modifier.size(Dimens.iconSmall),
                            )
                            Spacer(Modifier.width(Dimens.space4))
                            Text(stringResource(R.string.action_quote))
                        }
                    }
                }
            }
        }
    }
}

private class ToolbarActions {
    var onCopy: () -> Unit = {}
    var onQuote: (() -> Unit)? = null
    var onDismiss: () -> Unit = {}
}

@Composable
private fun assistantMarkdownTypography(textStyle: TextStyle): MarkdownTypography =
    markdownTypography(
        h1 = MaterialTheme.typography.headlineSmall,
        h2 = MaterialTheme.typography.titleLarge,
        h3 = MaterialTheme.typography.titleMedium,
        h4 = MaterialTheme.typography.titleSmall,
        h5 = MaterialTheme.typography.titleSmall,
        h6 = MaterialTheme.typography.titleSmall,
        text = textStyle,
        quote = textStyle.plus(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)),
        paragraph = textStyle,
    )

private val assistantMarkdownComponents: MarkdownComponents = markdownComponents(
    table = { model ->
        // A wide table scrolls inside its own strip instead of shrinking every
        // column until the text truncates. horizontalScroll measures the table
        // with an unbounded width, which is where the intrinsic column widths
        // come from; maxLines stays infinite so a cell never clips.
        androidx.compose.foundation.layout.Box(
            Modifier.horizontalScroll(rememberScrollState()),
        ) {
            MarkdownTable(
                content = model.content,
                node = model.node,
                style = model.typography.table,
                headerBlock = { content, header, tableWidth, style ->
                    MarkdownTableHeader(content, header, tableWidth, style, maxLines = Int.MAX_VALUE)
                },
                rowBlock = { content, row, tableWidth, style ->
                    MarkdownTableRow(content, row, tableWidth, style, maxLines = Int.MAX_VALUE)
                },
            )
        }
    },
    codeBlock = { model ->
        androidx.compose.foundation.layout.Box(
            Modifier.horizontalScroll(rememberScrollState()),
        ) {
            MarkdownCodeBlock(
                content = model.content,
                node = model.node,
                style = model.typography.code,
            ) { code, _, style ->
                Text(code, style = style)
            }
        }
    },
    codeFence = { model ->
        androidx.compose.foundation.layout.Box(
            Modifier.horizontalScroll(rememberScrollState()),
        ) {
            MarkdownCodeFence(
                content = model.content,
                node = model.node,
                style = model.typography.code,
            ) { code, _, style ->
                Text(code, style = style)
            }
        }
    },
)

@Composable
private fun StreamingMarkdown(msg: StoredMessage, textStyle: TextStyle, textColor: Color) {
    var generation by remember(msg.id) { mutableIntStateOf(0) }
    key(msg.id, generation) {
        val streamState = rememberStreamingMarkdownState()
        val streamingAnimations = remember {
            // animateTextSize is a Modifier receiver lambda; identity keeps the default
            // text-size spring out of the streaming path.
            DefaultMarkdownAnimation(animateTextSize = { this })
        }
        var consumed by remember { mutableIntStateOf(0) }
        var lastText by remember { mutableStateOf("") }
        // One stable-key effect: msg.text changes on every streaming tick, and a
        // LaunchedEffect(msg.text) tore down and relaunched the coroutine per token.
        // snapshotFlow coalesces to one emission per frame; the substring delta
        // below stays correct with coalesced values because it appends from
        // `consumed` to the latest length. A non-prefix change bumps `generation`,
        // which recreates this whole key(msg.id, generation) block fresh.
        val currentText by rememberUpdatedState(msg.text)
        LaunchedEffect(msg.id) {
            snapshotFlow { currentText }.collect { text ->
                if (!text.startsWith(lastText)) {
                    generation++
                    return@collect
                }
                val appended = text.length - consumed
                if (appended > 0) {
                    streamState.append(text.substring(consumed))
                    consumed = text.length
                    lastText = text
                }
            }
        }
        SelectionContainer {
            Markdown(
                streamingMarkdownState = streamState,
                colors = markdownColor(text = textColor),
                typography = assistantMarkdownTypography(textStyle),
                components = assistantMarkdownComponents,
                animations = streamingAnimations,
                // No animateContentSize: every streamed token would start a height
                // animation that fights the auto-follow scroll. The text grows.
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
