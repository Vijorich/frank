package app.frank.chat

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.frank.R
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.FrankTextStyles
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

internal val AT_BOTTOM_TOLERANCE = Dimens.chatAtBottomTolerance

internal val WavyIndicatorWidth = Dimens.iconLarge

internal fun atBottom(
    lastVisibleIndex: Int,
    itemCount: Int,
    /** Signed: negative means the last item runs past the end of the content viewport,
     *  i.e. the newest message's tail is still below the fold (a message taller than
     *  the viewport). */
    bottomGapPx: Int,
    tolerancePx: Int,
    /** False when the list cannot scroll further (content fits the viewport): the
     *  empty space below the last item is not a gap the user can close. */
    canScrollForward: Boolean = true,
): Boolean = lastVisibleIndex >= itemCount - 1 &&
    (!canScrollForward || bottomGapPx in 0..tolerancePx)

/**
 * "Scroll to bottom" must mean the end of the content, not the start of the last
 * item: `scrollToItem(itemCount)` / `requestScrollToItem(itemCount)` clamp to the
 * last index with a zero offset, so a newest message taller than the viewport lands
 * with its START at the viewport top and its tail (the actual newest text) hidden.
 * A forward raw scroll cannot help after an inset change: it is clamped by the OLD
 * content padding before the new inset is measured, leaving the same gap. A huge
 * delta is fine once the layout is current, because the list clamps at the end.
 */
private const val SCROLL_TO_END_PX = 1_000_000f

/** Scroll to the content end once the list has a layout. */
internal suspend fun LazyListState.scrollToEnd() {
    scrollBy(SCROLL_TO_END_PX)
}

/**
 * Animated scroll to the content end. `animateScrollToItem(itemCount)` looks for an
 * item that cannot exist and finishes in a second, near-instant loop after a visible
 * stop; aiming at the REAL last item with its tail overflow keeps one motion.
 * [lastItemSizeHintPx] is the last item's height from the last frame it was measured
 * on screen (the FAB is tapped after scrolling away, when it is no longer laid out).
 */
internal suspend fun LazyListState.animateScrollToEnd(lastItemSizeHintPx: Int) {
    val info = layoutInfo
    val total = info.totalItemsCount
    if (total == 0) return
    val lastIndex = total - 1
    val last = info.visibleItemsInfo.lastOrNull()
    val size = if (last?.index == lastIndex) last.size else lastItemSizeHintPx
    if (size <= 0) {
        // Never measured (e.g. a transcript restored mid-history): aim at the index,
        // then let the residual pass below finish the tall item's tail.
        animateScrollToItem(total)
    } else {
        val overflow = (size - (info.viewportEndOffset - info.afterContentPadding)).coerceAtLeast(0)
        animateScrollToItem(lastIndex, overflow)
    }
    // A stale hint (the newest message grew while off-screen) leaves a small tail;
    // finish it smoothly instead of snapping. Normally this is zero.
    val after = layoutInfo
    val tail = after.visibleItemsInfo.lastOrNull { it.index == lastIndex } ?: return
    val residual = tail.offset + tail.size -
        (after.viewportEndOffset - after.afterContentPadding)
    if (residual > 0) animateScrollBy(residual.toFloat())
}

/**
 * Same-frame request for the content end, applied by the measure that runs with the
 * new [bottomPaddingPx]. When the last item is taller than the content viewport the
 * index-only request would show its start, so ask for it with the positive offset
 * that puts its tail at the new content end (`scrollOffset` moves the item up).
 */
internal fun LazyListState.requestScrollToEnd(bottomPaddingPx: Int) {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull()
    if (last != null && last.index == info.totalItemsCount - 1) {
        val overflow = last.size - (info.viewportEndOffset - bottomPaddingPx)
        if (overflow > 0) {
            requestScrollToItem(last.index, overflow)
            return
        }
    }
    requestScrollToItem(info.totalItemsCount)
}

internal fun formatElapsed(elapsedMs: Long): String =
    android.text.format.DateUtils.formatElapsedTime((elapsedMs / 1000).coerceAtLeast(0))

internal fun autoConnectBusy(
    connections: List<Pair<ProviderConnection, ConnectionStatus>>,
): Boolean = connections.any { (_, s) -> s is ConnectionStatus.Validating }

@Composable
internal fun runPhaseLabel(phase: String): String = when (phase) {
    "connecting" -> stringResource(R.string.run_phase_connecting)
    "thinking" -> stringResource(R.string.run_phase_thinking)
    "reasoning" -> stringResource(R.string.run_phase_reasoning)
    "processing" -> stringResource(R.string.run_phase_processing)
    else -> phase
}

@Composable
internal fun AutoConnectHint(onDismiss: () -> Unit = {}) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16, vertical = Dimens.space8)
            .testTag("autoConnectHint"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
    ) {
        LinearWavyProgressIndicator(Modifier.width(Dimens.iconLarge))
        Text(
            stringResource(R.string.chat_connecting),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        AppIconButton(onClick = onDismiss) {
            Icon(
                ImageVector.vectorResource(R.drawable.close),
                contentDescription = stringResource(R.string.action_dismiss),
                modifier = Modifier.size(Dimens.iconSmall),
            )
        }
    }
}

@Composable
internal fun RunStatusRow(
    status: app.frank.chatvm.RunStatus,
) {
    val finishedLabel = stringResource(R.string.chat_run_finished)
    // The tool name is an untranslated wire identifier; only the joining format is localizable.
    val toolFormat = stringResource(R.string.chat_run_tool_status)
    val pendingToolFormat = stringResource(R.string.chat_run_tool_pending_named)
    val pendingToolLabel = stringResource(R.string.chat_run_tool_pending)
    // Idle/Error reach the row only on the running -> finished transition: the
    // live-region label swap below IS the finish announcement.
    val label = when (status) {
        is app.frank.chatvm.RunStatus.Thinking -> runPhaseLabel(status.phase)
        is app.frank.chatvm.RunStatus.ToolPending ->
            status.toolName?.let { pendingToolFormat.format(it) } ?: pendingToolLabel
        is app.frank.chatvm.RunStatus.ToolUse -> toolFormat.format(
            status.serverName,
            status.toolName
        )

        else -> finishedLabel
    }
    val running = status.running
    val startedAt = remember(running) { System.currentTimeMillis() }
    var nowMs by remember(running) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(running) {
        while (running) {
            delay(1.seconds)
            nowMs = System.currentTimeMillis()
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16, vertical = Dimens.space8)
            .testTag("runStatusRow"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
    ) {
        LinearWavyProgressIndicator(
            Modifier
                .width(WavyIndicatorWidth)
                .testTag("runWavy")
        )
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                // Announce the streaming state: without a live region a screen-reader
                // user gets silence while a reply generates and no cue when it
                // finishes. It must sit on this Text node itself — the row has no text
                // of its own and semantics{} doesn't merge children, so a row-level
                // live region announces nothing.
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        // The 1 Hz elapsed timer deliberately stays OUT of any live region: it changes
        // every second and TalkBack would re-announce it continuously.
        Text(
            formatElapsed(nowMs - startedAt),
            style = FrankTextStyles.tabular(MaterialTheme.typography.labelSmall),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("runElapsed"),
        )
        // No Cancel here: the composer's STOP is the thumb-zone control for stopping a
        // run; a second identical action one row up is noise, not a second choice.
    }
}
