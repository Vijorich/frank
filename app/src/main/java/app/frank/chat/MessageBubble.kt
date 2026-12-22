package app.frank.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.chatwidgets.LiveNutrition
import app.frank.chatwidgets.LiveShopping
import app.frank.chatwidgets.WidgetNav
import app.frank.ui.Dimens
import app.frank.ui.VerticalDisclosure
import app.frank.ui.effectsContentTransform

@Composable
internal fun MessageBubble(
    msg: StoredMessage,
    modifier: Modifier = Modifier,
    widgetExpanded: Boolean = true,
    onWidgetExpand: () -> Unit = {},
    widgetNav: WidgetNav = WidgetNav.NoOp,
    /** Transcript-resolved wide flag for widgets whose layout splits on width; the
     *  decision is made once above the lazy list, never measured per item. */
    widgetWide: Boolean = false,
    streaming: Boolean = false,
    /** Optional row rendered above this message, used for the collapsed turn summary. */
    header: (@Composable () -> Unit)? = null,
    showReasoning: Boolean = true,
    showBody: Boolean = true,
    isFinalAnswer: Boolean = false,
    showToolRow: Boolean = true,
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
    /** True when this message opens a turn; see [ChatBubble.startsTurn]. */
    startsTurn: Boolean = false,
    /** Bubble width cap resolved once above the lazy list (see [ChatBubble.bubbleMax]). */
    bubbleMax: Dp? = null,
    /** Widget visibility + live store values, resolved once above the transcript.
     *  Null visibility means the slot reads the pref itself (standalone tests). */
    widgetsEnabled: Boolean? = null,
    liveNutrition: LiveNutrition? = null,
    liveShopping: LiveShopping? = null,
) {
    when {
        msg.role == StoredMessage.ROLE_TOOL -> Column(
            modifier
                .fillMaxWidth()
                .padding(
                    top = if (startsTurn) Dimens.space8 else 0.dp,
                    bottom = Dimens.space8,
                )
        ) {
            header?.invoke()
            // The tool row folds with the turn's disclosure: a widget panel below it
            // stays visible while the row collapses, so the fold lives here rather
            // than around the whole item.
            VerticalDisclosure(visible = showToolRow) { ToolRow(msg) }
            msg.widgetUri?.let { uri ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .testTag("msgWidget_${msg.id}")
                        .padding(horizontal = Dimens.space16)
                ) {
                    // Note ↔ panel is a sized-slot swap (DESIGN.md §3.5 "Sized
                    // action slots"): the collapsed note is a compact chip, the
                    // expanded panel is tall, so the slot follows on the fast
                    // spatial token while the two contents crossfade — a bare
                    // branch swap would pop the whole item height.
                    val widgetTransform = effectsContentTransform()
                    AnimatedContent(
                        targetState = widgetExpanded,
                        transitionSpec = { widgetTransform },
                        label = "widgetExpand",
                    ) { expanded ->
                        if (expanded) {
                            WidgetSlot(
                                msg,
                                uri,
                                widgetNav,
                                widgetWide,
                                widgetsEnabled,
                                liveNutrition,
                                liveShopping,
                            )
                        } else {
                            WidgetNote(
                                text = stringResource(
                                    R.string.widget_collapsed,
                                    widgetDisplayName(uri)
                                ),
                                onExpand = onWidgetExpand,
                            )
                        }
                    }
                }
            }
        }

        msg.role == StoredMessage.ROLE_ASSISTANT && msg.text.isBlank() && msg.images.isEmpty() &&
            (msg.reasoning.isBlank() || !showReasoning) && errorText == null -> {
            if (header != null) {
                Column(
                    modifier
                        .fillMaxWidth()
                        .padding(
                            top = if (startsTurn) Dimens.space8 else 0.dp,
                            bottom = Dimens.space8,
                        )
                ) {
                    header()
                }
            }
        }

        else -> ChatBubble(
            msg,
            modifier,
            streaming,
            header = header,
            showReasoning = showReasoning,
            showBody = showBody,
            isFinalAnswer = isFinalAnswer,
            onActions = onActions,
            errorText = errorText,
            errorDetail = errorDetail,
            onRetry = onRetry,
            onCopy = onCopy,
            onCopyError = onCopyError,
            continueOn = continueOn,
            onQuote = onQuote,
            editing = editing,
            onEditSave = onEditSave,
            onEditCancel = onEditCancel,
            startsTurn = startsTurn,
            bubbleMax = bubbleMax,
        )
    }
}
