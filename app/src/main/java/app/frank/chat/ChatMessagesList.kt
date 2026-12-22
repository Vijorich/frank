package app.frank.chat

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import app.frank.ui.AppLoadingIndicator
import app.frank.ui.ScreenSnackbar
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.App
import app.frank.R
import app.frank.chatvm.RunStatus
import app.frank.chatwidgets.WidgetNav
import app.frank.chatwidgets.rememberLiveNutrition
import app.frank.chatwidgets.rememberLiveShopping
import app.frank.settings.UiPrefs
import app.frank.ui.WidgetTokens
import app.frank.ui.AppButton
import app.frank.ui.AppFilledIconButton
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.FloatingActionReveal
import app.frank.ui.LocalWidthClass
import app.frank.ui.VerticalDisclosure
import app.frank.ui.WidthClass
import app.frank.ui.animatedListItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ChatMessagesList(
    loaded: Boolean,
    chat: ChatSession?,
    // Plain List on purpose: the streaming VM re-emits this list per token, so a
    // structural-equality container here would walk every message on every pass.
    // Strong skipping compares the emitted instance by identity.
    msgs: List<StoredMessage>,
    emptyChatActive: Boolean,
    padding: PaddingValues,
    liveWidgets: Set<String>,
    onWidgetExpand: (String) -> Unit,
    streamingId: String?,
    lastErrorId: String?,
    runStatus: RunStatus,
    vmIsRunning: Boolean,
    snackbar: ScreenSnackbar,
    clipboard: Clipboard,
    clipLabel: String,
    snackCopied: String,
    snackWaitReply: String,
    waitReplyHintShown: Boolean,
    onWaitReplyHintShown: () -> Unit,
    onSuggestion: (String) -> Unit,
    onPickPhoto: () -> Unit,
    resendLast: () -> Unit,
    onRetryOlder: (StoredMessage) -> Unit,
    onQuote: (String) -> Unit,
    onUserMessageActions: (StoredMessage) -> Unit,
    /** One-tap failover for the turn's error card (explicit tap only). */
    continueOn: LabeledAction? = null,
    suggestions: List<ChatSuggestion> = DEFAULT_SUGGESTIONS,
    editingMessageId: String? = null,
    onEditSave: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onEditCancel: () -> Unit = {},
    widgetNav: WidgetNav = WidgetNav.NoOp,
    canContinue: Boolean = false,
    onContinueTurn: () -> Unit = {},
    /** Test seam: tests assert the real scroll position instead of guessing by text. */
    listState: LazyListState = rememberLazyListState(initialFirstVisibleItemIndex = msgs.size),
) {
    val scope = rememberCoroutineScope()
    // A streaming token re-emits `msgs`, so this composable re-executes and the
    // item content lambdas re-run. Fresh closures there defeated strong skipping
    // (function types compare by `===`), recomposing every visible bubble per
    // token. These holders read the latest caller callback at invocation time;
    // the remembered wrappers and per-id closures below then keep one identity.
    val latestOnWidgetExpand by rememberUpdatedState(onWidgetExpand)
    val latestResendLast by rememberUpdatedState(resendLast)
    val latestOnRetryOlder by rememberUpdatedState(onRetryOlder)
    val latestOnQuote by rememberUpdatedState(onQuote)
    val latestOnUserMessageActions by rememberUpdatedState(onUserMessageActions)
    val latestOnEditSave by rememberUpdatedState(onEditSave)
    val latestOnEditCancel by rememberUpdatedState(onEditCancel)
    val latestOnWaitReplyHintShown by rememberUpdatedState(onWaitReplyHintShown)
    val latestOnContinueTurn by rememberUpdatedState(onContinueTurn)
    val stableWidgetExpand: (String) -> Unit = remember { { latestOnWidgetExpand(it) } }
    val stableResendLast: () -> Unit = remember { { latestResendLast() } }
    val stableOnRetryOlder: (StoredMessage) -> Unit = remember { { latestOnRetryOlder(it) } }
    val stableOnQuote: (String) -> Unit = remember { { latestOnQuote(it) } }
    val stableUserMessageActions: (StoredMessage) -> Unit =
        remember { { latestOnUserMessageActions(it) } }
    val stableOnEditSave: (String, String, Boolean) -> Unit =
        remember { { id, text, regenerate -> latestOnEditSave(id, text, regenerate) } }
    val stableOnEditCancel: () -> Unit = remember { { latestOnEditCancel() } }
    val stableOnWaitReplyHintShown: () -> Unit = remember { { latestOnWaitReplyHintShown() } }
    val stableOnContinueTurn: () -> Unit = remember { { latestOnContinueTurn() } }
    val copySnackbar: () -> Unit = remember(snackCopied, snackbar) {
        { snackbar.show(snackCopied) }
    }
    // Widget visibility and live store values are resolved once here, not inside
    // each widget row: a per-row collection multiplied one subscription per visible
    // card and invalidated them all on every store emission (lazy-layouts §5).
    // Gated by the transcript's URI set, so a chat without widgets subscribes to
    // nothing. The scan is O(N) over ids and cheaper than the subscriptions it
    // avoids; it is not memoized because a tool message can gain its widget while
    // the list shape is unchanged.
    // Gated by the pref and the transcript's URI set, so a chat without widgets (or
    // with widgets switched off) subscribes to nothing.
    val context = LocalContext.current
    val widgetPrefs = remember(context) {
        runCatching { App.graph.uiPrefs }.getOrElse { UiPrefs.get(context) }
    }
    val widgetsEnabled by widgetPrefs.widgetsEnabled.collectAsStateWithLifecycle()
    // A streamed token re-emits `msgs`, so these scans must not run per token. The key
    // is sufficient because a widget URI is written only when a tool row is created
    // (MessageMapper.toolResultToMessage) and no in-place message patch touches it, so
    // the list shape plus the last row's identity covers every widget that can appear;
    // a stale false only falls back to WidgetSlot's per-row subscription, never to
    // missing data. If a future path ever patches `widgetUri` in place, add that row's
    // id to this key.
    val lastMsg = msgs.lastOrNull()
    val liveNeeds = remember(msgs.size, lastMsg?.id, lastMsg?.widgetUri) {
        msgs.wantsLiveNutrition() to msgs.wantsLiveShopping()
    }
    val liveNutrition =
        if (widgetsEnabled && liveNeeds.first) rememberLiveNutrition() else null
    val liveShopping =
        if (widgetsEnabled && liveNeeds.second) rememberLiveShopping() else null
    val phase = when {
        (!loaded || chat == null) -> 0
        emptyChatActive -> 1
        else -> 2
    }
    // No cross-fade across transcript phases: the list is long-lived and fading +
    // scaling it on every empty→loaded flip competed with the item animations.
    when (phase) {
        0 -> Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
            contentAlignment = Alignment.Center
        ) {
            val loadingLabel = stringResource(R.string.loading_chat_history)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AppLoadingIndicator(contentDescription = loadingLabel)
                Spacer(Modifier.height(Dimens.space8))
                Text(
                    loadingLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        1 -> EmptyChatState(
            onSuggestion = onSuggestion,
            onPickPhoto = onPickPhoto,
            suggestions = suggestions,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
        )

        else -> run {
            val density = LocalDensity.current
            val atBottomTolerancePx = with(density) { AT_BOTTOM_TOLERANCE.roundToPx() }
            // A single stable state reading the live layout: the padding-derived
            // version was recreated on every IME frame, and the collector kept
            // observing the FIRST instance, so the bottom flag went stale mid-animation.
            // The gap uses the layout's own afterContentPadding, not the current
            // composer height, so inset changes do not rewrite the meaning of "bottom".
            val isAtBottom by remember(listState, atBottomTolerancePx) {
                derivedStateOf {
                    val info = listState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()
                    // Signed on purpose: a negative gap means the last item overflows
                    // the content viewport, so its tail is still below the fold.
                    val gap = info.viewportEndOffset - info.afterContentPadding -
                        ((last?.offset ?: 0) + (last?.size ?: 0))
                    atBottom(
                        lastVisibleIndex = last?.index ?: -1,
                        itemCount = info.totalItemsCount,
                        bottomGapPx = gap,
                        tolerancePx = atBottomTolerancePx,
                        canScrollForward = listState.canScrollForward,
                    )
                }
            }
            // followTail latches "the reader wants to track the newest content". It
            // is armed on open, on the reader's own new message, on the FAB, and when
            // a user gesture settles at the bottom; it is disarmed the moment the
            // reader grabs the transcript. Content growth must NEVER disarm it:
            // growth pushes the tail below the fold and flips isAtBottom false, which
            // is exactly the state the streamed-answer follow below has to survive.
            var followTail by remember { mutableStateOf(true) }
            LaunchedEffect(listState) {
                launch {
                    listState.interactionSource.interactions.collect { interaction ->
                        // A touch drag is the reader taking control: stop chasing the
                        // stream immediately, even if a token lands mid-drag.
                        if (interaction is DragInteraction.Start) followTail = false
                    }
                }
                snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
                    // Never disarm here: content growth flips isAtBottom false while
                    // the stream is still being followed. Only re-arm on a settle
                    // that actually landed at the bottom.
                    if (!scrolling && isAtBottom) followTail = true
                }
            }
            LaunchedEffect(loaded) {
                if (loaded && msgs.isNotEmpty()) listState.scrollToEnd()
            }
            // The bottom bar grows when the IME opens, a photo chip appears or a
            // warning callout arrives. Keep the newest message visible only when
            // the reader was already at the bottom; never yank them out of history.
            // isAtBottom still describes the last measured frame here (SideEffect runs
            // before the new padding is measured): it is exactly "were we at the bottom
            // before this inset change".
            val bottomInset = padding.calculateBottomPadding()
            val bottomInsetPx = with(density) {
                (bottomInset + Dimens.space8).roundToPx()
            }
            // Height of the last item while it is still laid out. Once the reader
            // scrolls it off-screen the FAB has no way to measure it again, and
            // "animate to the end" needs its tail size to stay a single animation.
            // Snapshot-driven, not recomposition-driven: a fast fling may never
            // recompose while the newest message is still on screen.
            val lastItemSizePx = remember { mutableIntStateOf(0) }
            LaunchedEffect(listState) {
                snapshotFlow {
                    val info = listState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()
                    if (last != null && last.index == info.totalItemsCount - 1) last.size else null
                }.filterNotNull().collect { lastItemSizePx.intValue = it }
            }
            // A streamed reply grows inside ONE message id, so the "new message"
            // follow further down never fires for it. While the reader is following
            // (followTail) and a reply streams, pin the content tail: observe the
            // live layout and close the overflow each growth opens below the fold.
            // This is the same tail the jump-to-bottom FAB targets, so the answer
            // never writes itself out of sight (DESIGN.md §3.5 streamed-answer follow).
            LaunchedEffect(listState, streamingId, followTail) {
                if (streamingId == null || !followTail) return@LaunchedEffect
                snapshotFlow {
                    val info = listState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()
                    if (last != null && last.index == info.totalItemsCount - 1) {
                        last.offset + last.size -
                            (info.viewportEndOffset - info.afterContentPadding)
                    } else {
                        0
                    }
                }.collect { overflow ->
                    if (overflow > 0) listState.scrollBy(overflow.toFloat())
                }
            }
            val previousBottomInset = remember { mutableStateOf(bottomInset) }
            // The composer height follows the animated IME inset frame by frame. Follow
            // it in the SAME frame: a LaunchedEffect dispatches after this frame and its
            // instant scroll lands a frame late, so the transcript lags the composer.
            SideEffect {
                if (bottomInset != previousBottomInset.value &&
                    isAtBottom && msgs.isNotEmpty()
                ) {
                    listState.requestScrollToEnd(bottomInsetPx)
                }
                previousBottomInset.value = bottomInset
            }
            // Editing swaps a bubble for the inline field and the composer then grows
            // by the IME (its safe-drawing bottom padding) while this transcript keeps
            // its scroll anchor: an unscrolled row would stay where it was and end up
            // behind the composer/keyboard. Anchor the edited message at the viewport
            // top, which is never covered by the IME, whatever its height. Snap rather
            // than animate: this jump is not one of DESIGN.md §3.5's specified motion
            // surfaces, and a long jump would otherwise scroll the whole transcript
            // under the reader.
            LaunchedEffect(editingMessageId) {
                val id = editingMessageId ?: return@LaunchedEffect
                val index = msgs.indexOfFirst { it.id == id }
                if (index >= 0) listState.scrollToItem(index)
            }
            // Follow the user's own new messages to the bottom. Keyed on the id-shape
            // of the list, not the list itself: streaming ticks replace message text
            // without changing ids, so the effect re-runs only on real growth.
            val lastMsgId = msgs.lastOrNull()?.id
            val prevMsgCount = remember { mutableIntStateOf(msgs.size) }
            LaunchedEffect(msgs.size, lastMsgId) {
                val grewNow = msgs.size > prevMsgCount.intValue
                val lastIsOwn = msgs.lastOrNull()?.role == StoredMessage.ROLE_USER
                if (msgs.isNotEmpty() && grewNow && lastIsOwn) {
                    // The reader just spoke: they want to watch their message and the
                    // reply that follows, so re-arm the tail follow.
                    followTail = true
                    listState.animateScrollToEnd(lastItemSizePx.intValue)
                }
                prevMsgCount.intValue = msgs.size
            }
            // Prewarms the markdown cache off-main so bubbles compose with a warm
            // cache; a bubble that still missed it parses asynchronously itself.
            LaunchedEffect(msgs.size, msgs.lastOrNull()?.id, streamingId) {
                val cold = coldAssistantMessages(msgs, streamingId)
                if (cold.isEmpty()) return@LaunchedEffect
                withContext(Dispatchers.Default) {
                    cold.forEach { parsedMarkdown(it.id, it.text) }
                }
            }
            val widthClass = LocalWidthClass.current
            // One width decision for the whole transcript: the bubbles take the cap
            // resolved here instead of each subscribing to the width class.
            val bubbleMax = if (widthClass == WidthClass.COMPACT) {
                Dimens.bubbleCompactMax
            } else {
                Dimens.bubbleExpandedMax
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // The hero widget's wide/compact split needs the width its panel sees:
                // item width minus the widget row's 2x16dp inset and the panel card
                // style's 2x24dp content padding (keep in sync with MessageBubble's
                // widget box and WidgetPanel's card style). Resolved once here — a
                // BoxWithConstraints inside the widget re-ran subcomposition for every
                // recycled item.
                val widgetWide =
                    maxWidth >= WidgetTokens.WideBreakpoint + (Dimens.space16 + Dimens.space24) * 2
                // Saveable: a user who expanded a turn's reasoning does not lose the
                // collapse state to an activity recreation.
                val expandedTurns = rememberSaveable(
                    stateSaver = Saver<Set<String>, List<String>>(
                        save = { it.toList() },
                        restore = { it.toSet() },
                    ),
                ) { mutableStateOf(emptySet<String>()) }
                val turns = remember(
                    msgs.size,
                    msgs.lastOrNull()?.id,
                    msgs.lastOrNull()?.text?.isNotBlank(),
                    msgs.lastOrNull()?.reasoning?.isNotBlank(),
                    msgs.lastOrNull()?.toolCalls?.size,
                    msgs.lastOrNull()?.images?.size,
                    msgs.lastOrNull()?.isError,
                    vmIsRunning,
                ) {
                    chatTurns(msgs, vmIsRunning)
                }
                val turnByMessageId = remember(turns) {
                    turns.flatMap { turn -> turn.messageIds.map { it to turn } }.toMap()
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .contentColumn(list = true)
                        .fillMaxSize()
                        .align(Alignment.TopCenter)
                        .testTag("chatTranscript")
                        .consumeWindowInsets(padding),
                    reverseLayout = false,
                    contentPadding = PaddingValues(
                        start = padding.calculateStartPadding(LocalLayoutDirection.current),
                        top = padding.calculateTopPadding() + Dimens.space8,
                        end = padding.calculateEndPadding(LocalLayoutDirection.current),
                        bottom = padding.calculateBottomPadding() + Dimens.space8,
                    ),
                ) {
                    itemsIndexed(
                        msgs,
                        key = { _, m -> m.id },
                        contentType = { _, m -> m.role }) { index, m ->
                        // Latest instance for the remembered per-id closures: a
                        // streamed message keeps its id while its text grows.
                        val currentMsg by rememberUpdatedState(m)
                        val turn = turnByMessageId[m.id]
                        // A new bubble fades in (DESIGN.md §3.5 "Keyed list rows"). The
                        // placement stays off: the running-turn follow-scroll and
                        // ChatFollow own the position. Resolved once per row, because the
                        // bubble below is built in a receiver-less lambda.
                        val rowMotion = animatedListItem(fade = true, placement = false)
                        val summaryTurn = turn?.takeIf {
                            !it.isRunning && it.hasProcess && m.id == it.summaryAnchorId
                        }
                        val turnCollapsed = turn != null && !turn.isRunning && turn.hasProcess &&
                            turn.key !in expandedTurns.value
                        val isProcess = turn?.processIds?.contains(m.id) == true
                        val isFinal = turn?.finalAssistantId == m.id
                        val isWidget = m.widgetUri != null
                        // A settled turn keeps its process rows composed (at zero height)
                        // so the summary's tap can unfold them with the shared disclosure
                        // instead of popping whole rows in and out of the list. A row whose
                        // widget panel stays visible when collapsed is not one of them:
                        // only its tool row folds, inside MessageBubble.
                        val processAnimated = isProcess && !isWidget
                        val summaryRow: (@Composable () -> Unit)? = summaryTurn?.let { turnInfo ->
                            {
                                TurnProcessSummary(
                                    durationMs = turnInfo.durationMs,
                                    expanded = !turnCollapsed,
                                    hasError = turnInfo.hasError,
                                    interrupted = turnInfo.interrupted,
                                    modifier = Modifier.testTag("turnProcessSummary_${turnInfo.key}"),
                                    onToggle = {
                                        expandedTurns.value =
                                            if (turnInfo.key in expandedTurns.value) {
                                                expandedTurns.value - turnInfo.key
                                            } else {
                                                expandedTurns.value + turnInfo.key
                                            }
                                    },
                                )
                            }
                        }
                        // The summary and its detail rows are all ProcessRow surfaces: the
                        // first detail row takes the same seam as every later one, so
                        // expanding never changes the row pitch. A widget panel stays
                        // visible in a collapsed turn, so it needs the seam too.
                        val contentBelow = if (m.role == StoredMessage.ROLE_TOOL) {
                            !turnCollapsed || m.widgetUri != null
                        } else {
                            !turnCollapsed || isFinal
                        }
                        val header: (@Composable () -> Unit)? = summaryRow?.let { row ->
                            {
                                Column {
                                    row()
                                    if (contentBelow) {
                                        Spacer(Modifier.height(Dimens.space8))
                                    }
                                }
                            }
                        }
                        val startsTurn = index == 0 || m.role == StoredMessage.ROLE_USER
                        // Folded rows render their full content and let the disclosure own
                        // visibility; the flags only hide content that never folds (a
                        // collapsed turn's final reasoning).
                        val showReasoning = processAnimated || !turnCollapsed || (isFinal &&
                            m.text.isBlank() && m.images.isEmpty() && m.reasoning.isNotBlank())
                        val showBody = processAnimated || !turnCollapsed || isFinal
                        val showToolRow = processAnimated || !turnCollapsed
                        val bubble: @Composable (header: (@Composable () -> Unit)?) -> Unit =
                            { bubbleHeader ->
                                MessageBubble(
                                    m,
                                    // The row's own fade, resolved above.
                                    modifier = rowMotion,
                                    widgetExpanded = m.id in liveWidgets,
                                    onWidgetExpand = remember(m.id) {
                                        { stableWidgetExpand(m.id) }
                                    },
                                    widgetNav = widgetNav,
                                    widgetWide = widgetWide,
                                    // Resolved once for the transcript, not per bubble.
                                    bubbleMax = bubbleMax,
                                    widgetsEnabled = widgetsEnabled,
                                    // Live values only ride widget rows: a non-widget
                                    // bubble must not recompose when a store emits.
                                    liveNutrition = if (isWidget) liveNutrition else null,
                                    liveShopping = if (isWidget) liveShopping else null,
                                    streaming = m.id == streamingId,
                                    header = bubbleHeader,
                                    // Collapsed turns hide reasoning with the rest of the
                                    // process, unless reasoning IS the final answer: a
                                    // reasoning-only reply must never collapse to a bare
                                    // duration line.
                                    showReasoning = showReasoning,
                                    showBody = showBody,
                                    isFinalAnswer = isFinal,
                                    showToolRow = showToolRow,
                                    // The failed turn's error text is persisted on the
                                    // message, so every errored turn renders its card (and
                                    // Copy works) even after a restart or for older turns.
                                    errorText = m.errorHeadline,
                                    errorDetail = m.errorDetail,
                                    onRetry = when {
                                        m.role != StoredMessage.ROLE_ASSISTANT -> null
                                        m.isError && m.id == lastErrorId -> remember(m.id, lastErrorId) {
                                            { stableResendLast() }
                                        }

                                        m.isError -> remember(m.id) {
                                            { stableOnRetryOlder(currentMsg) }
                                        }

                                        else -> null
                                    },
                                    continueOn = if (m.id == lastErrorId) continueOn else null,
                                    onCopy = copySnackbar,
                                    onCopyError = if (m.role == StoredMessage.ROLE_ASSISTANT && m.isError) {
                                        // Copy reports the failure, not the question: the
                                        // localized headline plus everything the provider
                                        // said. Copying the previous user message is what
                                        // long-press selection is for.
                                        val copyText = m.fullErrorForCopy
                                        remember(m.id, copyText, clipLabel, snackCopied) {
                                            {
                                                scope.launch {
                                                    clipboard.setClipEntry(
                                                        ClipEntry(
                                                            ClipData.newPlainText(clipLabel, copyText)
                                                        )
                                                    )
                                                    snackbar.show(snackCopied)
                                                }
                                            }
                                        }
                                    } else null,
                                    onQuote = if (m.role == "assistant") {
                                        remember {
                                            { selectedText: String -> stableOnQuote(selectedText) }
                                        }
                                    } else null,
                                    editing = m.id == editingMessageId,
                                    onEditSave = remember(m.id) {
                                        { text: String, regenerate: Boolean ->
                                            stableOnEditSave(m.id, text, regenerate)
                                        }
                                    },
                                    onEditCancel = stableOnEditCancel,
                                    // Folded rows carry their own seam, so the bubble never
                                    // takes the turn's top padding; the summary column does.
                                    startsTurn = startsTurn && !processAnimated,
                                    onActions = if (m.role == "user") {
                                        remember(m.id, vmIsRunning, waitReplyHintShown, snackWaitReply) {
                                            {
                                                if (vmIsRunning) {
                                                    if (!waitReplyHintShown) {
                                                        stableOnWaitReplyHintShown()
                                                        snackbar.show(snackWaitReply)
                                                    }
                                                } else {
                                                    stableUserMessageActions(currentMsg)
                                                }
                                            }
                                        }
                                    } else null,
                                )
                            }
                        if (processAnimated) {
                            Column(
                                Modifier
                                    // The row's own fade, resolved above: a new turn
                                    // fades in like any other row, its placement stays
                                    // with the follow-scroll.
                                    .then(rowMotion)
                                    .padding(
                                        top = if (startsTurn) Dimens.space8 else 0.dp,
                                    ),
                            ) {
                                summaryRow?.invoke()
                                if (summaryRow != null) {
                                    // The summary's seam to the first detail row is the
                                    // same 8dp every later row gets from the row above it.
                                    Spacer(Modifier.height(Dimens.space8))
                                }
                                VerticalDisclosure(visible = !turnCollapsed) { bubble(null) }
                            }
                        } else {
                            bubble(header)
                        }
                    }
                    if (canContinue) {
                        item(key = "__turn_actions__", contentType = "turnactions") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Dimens.space16, vertical = Dimens.space4),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                // No Retry here: the failed bubble already carries it,
                                // and a second identical button beside it only added
                                // decision noise. This row is Continue-only.
                                AppButton(
                                    onClick = stableOnContinueTurn,
                                    modifier = Modifier.testTag("chatContinueTurn")
                                ) { Text(stringResource(R.string.chat_continue_generation)) }
                            }
                        }
                    }
                    // Only emit the status item while a run is live. An always-present
                    // empty item is not laid out, so `atBottom` never sees it as the
                    // last visible index and the jump-to-bottom FAB stays on screen
                    // even when the transcript is already at the bottom.
                    if (runStatus is RunStatus.Thinking || runStatus is RunStatus.ToolUse) {
                        item(key = "__running__", contentType = "runstatus") {
                            Box {
                                RunStatusRow(runStatus)
                            }
                        }
                    }
                }
                val jumpVisible = !isAtBottom && msgs.isNotEmpty()
                FloatingActionReveal(
                    visible = jumpVisible,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = padding.calculateBottomPadding() + Dimens.space8),
                ) {
                    AppFilledIconButton(
                        onClick = {
                            // Tapping jump is an explicit "follow the stream" choice.
                            followTail = true
                            scope.launch {
                                listState.animateScrollToEnd(lastItemSizePx.intValue)
                            }
                        },
                        modifier = Modifier.testTag("jumpToBottomFab"),
                    ) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.keyboard_arrow_down),
                            contentDescription = stringResource(R.string.cd_jump_to_bottom),
                        )
                    }
                }
            }
        }
    }
}
