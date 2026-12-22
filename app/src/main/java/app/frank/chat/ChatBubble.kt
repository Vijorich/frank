@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.frank.chat

import android.content.ClipData
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.style.MutableStyleState
import androidx.compose.foundation.style.styleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.ui.AppButton
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.Dimens
import app.frank.ui.FrankStyles
import app.frank.ui.LocalWidthClass
import app.frank.ui.MessageBubbleRadius
import app.frank.ui.VerticalDisclosure
import app.frank.ui.WidthClass
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

@Composable
internal fun ChatBubble(
    msg: StoredMessage,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    header: (@Composable () -> Unit)? = null,
    showReasoning: Boolean = true,
    showBody: Boolean = true,
    /** True for the turn's final assistant reply: a reasoning-only answer must
     *  open its block, an intermediate round stays behind its disclosure row. */
    isFinalAnswer: Boolean = false,
    onActions: (() -> Unit)? = null,
    errorText: String? = null,
    errorDetail: String? = null,
    onRetry: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    onCopyError: (() -> Unit)? = null,
    /** One-tap failover action for this message's error card, if any. */
    continueOn: LabeledAction? = null,
    onQuote: ((String) -> Unit)? = null,
    editing: Boolean = false,
    onEditSave: ((String, Boolean) -> Unit)? = null,
    onEditCancel: (() -> Unit)? = null,
    /** True when this message opens a turn (a user message, or the first row of a
     *  restored transcript). Only a turn boundary takes the full seam; every row
     *  inside the turn sits on the tight one, whatever its role or expand state. */
    startsTurn: Boolean = false,
    /** Bubble width cap resolved once above the transcript; null reads the width
     *  class here (standalone composition). */
    bubbleMax: Dp? = null,
) {
    if (msg.role == StoredMessage.ROLE_USER) {
        UserBubble(msg, modifier, onActions, editing, onEditSave, onEditCancel, startsTurn, bubbleMax)
    } else {
        AssistantMessage(
            msg,
            modifier,
            streaming,
            header = header,
            showReasoning = showReasoning,
            showBody = showBody,
            isFinalAnswer = isFinalAnswer,
            errorText = errorText,
            errorDetail = errorDetail,
            onRetry = onRetry,
            onCopy = onCopy,
            onCopyError = onCopyError,
            onQuote = onQuote,
            startsTurn = startsTurn,
            continueOn = continueOn,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserBubble(
    msg: StoredMessage,
    modifier: Modifier = Modifier,
    onActions: (() -> Unit)? = null,
    editing: Boolean = false,
    onEditSave: ((String, Boolean) -> Unit)? = null,
    onEditCancel: (() -> Unit)? = null,
    startsTurn: Boolean = false,
    bubbleMax: Dp? = null,
) {
    // Saveable: an in-progress edit must survive rotation; keyed on the message so
    // a saved/regenerated message starts its next edit from the new stored text.
    val draft = rememberSaveable(msg.id, msg.text, saver = TextFieldState.Saver) {
        TextFieldState(msg.text)
    }
    // The corner nearest the sender (bottom-end for a right-aligned user bubble)
    // tightens to 8dp: the shape points at the speaker instead of being a symmetric
    // pill, and a reply-to-reply run reads as one block.
    val bubbleShape = RoundedCornerShape(
        topStart = MessageBubbleRadius,
        topEnd = MessageBubbleRadius,
        bottomStart = MessageBubbleRadius,
        bottomEnd = Dimens.radiusPanelContent,
    )
    Column(
        modifier
            .fillMaxWidth()
            .padding(
                start = Dimens.space16,
                end = Dimens.space16,
                top = if (startsTurn) Dimens.space8 else 0.dp,
                bottom = Dimens.space8,
            ),
        horizontalAlignment = Alignment.End,
    ) {
        Surface(
            shape = bubbleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier
                .testTag("msgBubble_${msg.id}")
                .clip(bubbleShape)
                .then(
                    if (editing) {
                        Modifier
                    } else {
                        Modifier.combinedClickable(
                            onClick = { onActions?.invoke() },
                            onLongClick = { onActions?.invoke() },
                            onClickLabel = stringResource(R.string.cd_message_actions),
                            onLongClickLabel = stringResource(R.string.cd_message_actions),
                        )
                    }
                ),
        ) {
            val resolvedBubbleMax = bubbleMax
                ?: if (LocalWidthClass.current == WidthClass.COMPACT) {
                    Dimens.bubbleCompactMax
                } else {
                    Dimens.bubbleExpandedMax
                }
            Column(
                // widthIn before padding: the cap is the card's outer width, so the
                // padded bubble measures 320/480dp, not 352/512.
                Modifier
                    .widthIn(max = resolvedBubbleMax)
                    .padding(Dimens.space16),
            ) {
                // The assistant container never clips, so the tiles carry their own
                // media radius (the user bubble's clip owns the rounding there —
                // see BubbleImages; here the tiles must self-round).
                PhotoCarousel(
                    remember(msg.images) { msg.images.toImmutableList() },
                    imageRadius = Dimens.radiusMedia,
                )
                if (msg.images.isEmpty() && msg.evictedPhotos > 0) {
                    Text(
                        stringResource(R.string.chat_photo_evicted),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                ReasoningBlock(msg)
                if (msg.reasoning.isNotBlank() && msg.text.isNotBlank()) {
                    Spacer(Modifier.height(Dimens.space8))
                }
                if (editing) {
                    AppTextField(
                        state = draft,
                        shape = RoundedCornerShape(Dimens.radiusPanelContent),
                        label = stringResource(R.string.action_edit),
                        // A message starts with a capital, same contract as the
                        // composer.
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("messageInlineEditor"),
                    )
                    Spacer(Modifier.height(Dimens.space4))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.space4, Alignment.End),
                    ) {
                        AppTextButton(
                            onClick = {
                                onEditCancel?.invoke()
                                draft.setTextAndPlaceCursorAtEnd(msg.text)
                            },
                            modifier = Modifier.testTag("messageEditCancel"),
                        ) { Text(stringResource(R.string.action_cancel)) }
                        // Emphasis per job (§5.3): Save is the default completion of
                        // the edit and takes the filled slot; Save & regenerate is
                        // the compound alternative (it also truncates the turns
                        // after the message), so it sits one tier below — and the
                        // filled confirm takes the trailing slot of the end-aligned
                        // row, never the middle.
                        AppFilledTonalButton(
                            onClick = {
                                val text = draft.text.toString().trim()
                                if (text.isNotEmpty()) onEditSave?.invoke(text, true)
                            },
                            modifier = Modifier.testTag("messageEditSaveRegen"),
                        ) { Text(stringResource(R.string.composer_save_regen)) }
                        AppButton(
                            onClick = {
                                val text = draft.text.toString().trim()
                                if (text.isNotEmpty()) onEditSave?.invoke(text, false)
                            },
                            modifier = Modifier.testTag("messageEditSave"),
                        ) { Text(stringResource(R.string.action_save)) }
                    }
                } else if (msg.text.isNotBlank()) {
                    Text(
                        msg.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssistantMessage(
    msg: StoredMessage,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    header: (@Composable () -> Unit)? = null,
    showReasoning: Boolean = true,
    showBody: Boolean = true,
    isFinalAnswer: Boolean = false,
    errorText: String? = null,
    errorDetail: String? = null,
    onRetry: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    onCopyError: (() -> Unit)? = null,
    continueOn: LabeledAction? = null,
    onQuote: ((String) -> Unit)? = null,
    startsTurn: Boolean = false,
) {
    val clipboard = LocalClipboard.current
    val clipLabel = stringResource(R.string.app_name)
    val copyScope = rememberCoroutineScope()
    val selectionState = rememberSelectionState()
    val selectedText = selectionState.selectedTexts.joinToString("") { it.text }
    val toolbarProvider = remember { SelectionToolbarProvider() }
    var anchorCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val selectAllLabel = stringResource(R.string.cd_select_text)

    val selectAllGesture = Modifier
        .pointerInput(msg.id) {
            detectTapGestures(onLongPress = { selectionState.selectAll() })
        }
        .semantics {
            onLongClick(selectAllLabel) { selectionState.selectAll(); true }
        }
    val tintedBody = showBody && msg.isError && msg.text.isNotBlank()
    val hasErrorActions = onRetry != null || onCopyError != null

    Column(
        modifier
            .fillMaxWidth()
            .padding(
                top = if (startsTurn) Dimens.space8 else 0.dp,
                bottom = Dimens.space8,
            ),
        horizontalAlignment = Alignment.Start,
    ) {
        header?.invoke()
        Box(
            Modifier
                .testTag("msgBubble_${msg.id}")
                .fillMaxWidth()
                // Placement only: the coordinates object is stored once and the
                // toolbar provider reads its bounds lazily, so scrolling does not
                // need a rewrite here.
                .onPlaced { anchorCoords = it }
                .then(selectAllGesture),
        ) {
            // Process rows span the transcript width so the summary, reasoning and
            // tool rows share one surface and one trailing-icon line. Only the
            // answer body is capped to the reading width.
            Column(Modifier.fillMaxWidth()) {
                // The final assistant row is NOT one of the turn's process rows, so
                // it sits outside the turn's own disclosure. Expanding a collapsed
                // turn flips showReasoning here, and the block must unfold instead of
                // popping in and shoving the answer body down. A reasoning-only
                // answer opens its block as the answer and unfolds on first
                // appearance through ExpandableMessageBlock's initial reveal.
                VerticalDisclosure(visible = showReasoning) {
                    Column {
                        // A reasoning-only final answer has no body to show; open
                        // its block so the reply is visible instead of hiding
                        // behind the disclosure row. An intermediate round stays
                        // collapsed: its details are process, not the answer.
                        val reasoningIsAnswer = isFinalAnswer && showBody && msg.text.isBlank() &&
                            msg.images.isEmpty() && msg.reasoning.isNotBlank()
                        ReasoningBlock(msg, initiallyExpanded = reasoningIsAnswer)
                        if (showBody && msg.reasoning.isNotBlank() && msg.text.isNotBlank()) {
                            Spacer(Modifier.height(Dimens.space8))
                        }
                    }
                }
                if (showBody) {
                    Column(
                        Modifier
                            .widthIn(max = Dimens.bubbleExpandedMax)
                            .then(
                                if (tintedBody) {
                                    Modifier
                                        .padding(horizontal = Dimens.space16)
                                        .clip(RoundedCornerShape(Dimens.radiusCallout))
                                        .background(MaterialTheme.colorScheme.errorContainer)
                                        .padding(Dimens.space20)
                                } else {
                                    Modifier.padding(horizontal = Dimens.space16)
                                }
                            )
                    ) {
                        PhotoCarousel(
                            remember(msg.images) { msg.images.toImmutableList() },
                            imageRadius = Dimens.radiusMedia,
                        )
                        AssistantBodyText(
                            msg = msg,
                            streaming = streaming,
                            selectionState = selectionState,
                            toolbarProvider = toolbarProvider,
                        )
                        if (tintedBody && (hasErrorActions || errorText != null)) {
                            ErrorCardContent(
                                msgId = msg.id,
                                errorText = errorText,
                                errorDetail = errorDetail,
                                onRetry = onRetry,
                                onCopyError = onCopyError,
                                modifier = Modifier.padding(top = Dimens.space8),
                                continueOn = continueOn,
                            )
                        }
                    }
                }
            }
        }

        if (!tintedBody && (errorText != null || (msg.isError && hasErrorActions))) {
            val errorCardStyleState = remember { MutableStyleState(null) }
            ErrorCardContent(
                msgId = msg.id,
                errorText = errorText,
                errorDetail = errorDetail,
                onRetry = onRetry,
                onCopyError = onCopyError,
                modifier = Modifier
                    .padding(start = Dimens.space16, end = Dimens.space16, top = Dimens.space8)
                    .styleable(errorCardStyleState, FrankStyles.assistantErrorCard()),
                continueOn = continueOn,
            )
        }

        val session = toolbarProvider.session
        SelectionToolbarPopup(
            visible = selectedText.isNotBlank(),
            // A provider: anchorCoords stays unread in this scope, so a scrolling
            // transcript cannot recompose whole bubbles while a selection is open.
            bounds = {
                session?.let { s ->
                    anchorCoords?.let { coords -> s.dataProvider.contentBounds(coords) }
                }
            },
            onCopy = {
                copyScope.launch {
                    clipboard.setClipEntry(
                        ClipEntry(
                            ClipData.newPlainText(
                                clipLabel,
                                selectedText
                            )
                        )
                    )
                    onCopy?.invoke()
                }
                selectionState.clear()
                session?.close()
            },
            onQuote = if (onQuote != null) {
                {
                    onQuote(selectedText)
                    selectionState.clear()
                    session?.close()
                }
            } else {
                null
            },
            onDismiss = {
                selectionState.clear()
                session?.close()
            },
            toolbarTag = "msgSelectionToolbar_${msg.id}",
        )

        if (showBody && msg.interrupted && !msg.isError && msg.text.isNotBlank()) {
            Text(
                stringResource(R.string.chat_interrupted),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(start = Dimens.space16, top = Dimens.space4)
                    .testTag("msgInterrupted_${msg.id}"),
            )
        }
    }
}
