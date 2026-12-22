package app.frank.chat

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.ui.AppButton
import app.frank.ui.CalloutInline
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.cappedContentColumn
import app.frank.ui.ExpressiveListItem
import app.frank.ui.stackedListItemPosition

/**
 * The only thing an empty chat shows while it cannot run a turn: the setup status
 * and the one navigation action that fixes it. The empty-chat suggestions and the
 * composer are withheld so no dead controls compete with the fix. A chat with
 * messages keeps its transcript readable and only loses the composer (see
 * [ChatReadinessBanner]).
 */
@Composable
internal fun ChatSetupState(
    readiness: ChatReadiness,
    onOpenProviders: () -> Unit,
    onOpenModels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (readiness == ChatReadiness.READY) return
    val noProvider = readiness == ChatReadiness.NO_PROVIDER
    val title = stringResource(
        if (noProvider) R.string.chat_no_provider_msg else R.string.chat_no_model_msg
    )
    val actionLabel = stringResource(
        if (noProvider) R.string.chat_open_providers else R.string.chat_open_models
    )
    val onAction = if (noProvider) onOpenProviders else onOpenModels
    val tag = if (noProvider) "chatNoProvider" else "chatNoModel"
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EmptyState(
                title = title,
                icon = ImageVector.vectorResource(R.drawable.hub),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(tag),
                action = {
                    AppButton(
                        onClick = onAction,
                        modifier = Modifier.testTag("${tag}Action"),
                    ) {
                        Text(actionLabel)
                    }
                },
            )
        }
    }
}

/**
 * The compact setup banner shown above an existing transcript while the chat cannot
 * run a turn: the transcript stays readable (with its error card, retry and failover)
 * and only the composer is withheld until the one action fixes readiness.
 */
@Composable
internal fun ChatReadinessBanner(
    readiness: ChatReadiness,
    onOpenProviders: () -> Unit,
    onOpenModels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (readiness == ChatReadiness.READY) return
    val noProvider = readiness == ChatReadiness.NO_PROVIDER
    val tag = if (noProvider) "chatNoProviderBanner" else "chatNoModelBanner"
    CalloutInline(
        message = stringResource(
            if (noProvider) R.string.chat_no_provider_msg else R.string.chat_no_model_msg
        ),
        modifier = modifier
            .cappedContentColumn(list = true)
            .testTag(tag)
            .padding(horizontal = Dimens.space16, vertical = Dimens.space8),
    ) {
        AppButton(
            onClick = if (noProvider) onOpenProviders else onOpenModels,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${tag}Action"),
        ) {
            Text(
                stringResource(
                    if (noProvider) R.string.chat_open_providers else R.string.chat_open_models
                )
            )
        }
    }
}

@Composable
internal fun EmptyChatState(
    onSuggestion: (String) -> Unit,
    /** The photo suggestion opens the picker and attaches, it does not send text. */
    onPickPhoto: () -> Unit,
    modifier: Modifier = Modifier,
    suggestions: List<ChatSuggestion> = DEFAULT_SUGGESTIONS,
) {
    // Scrollable: the keyboard, a large font scale or a short window must still
    // reach every suggestion. The old fixed, centered state could clip the last
    // buttons under the IME.
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        EmptyState(
            title = stringResource(R.string.chat_empty_title),
            icon = ImageVector.vectorResource(R.drawable.chat_fill),
            modifier = Modifier.fillMaxWidth(),
            action = {
                // One connected list instead of three separate buttons: the prompts
                // are a single decision, and the row anatomy is the same one every
                // other stacked list in the app uses.
                Column(
                    modifier = Modifier
                        .widthIn(max = Dimens.formContentMaxWidth)
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.space16),
                    verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
                ) {
                    suggestions.forEachIndexed { i, suggestion ->
                        val label = when (suggestion) {
                            is ChatSuggestion.Text -> suggestion.text
                            is ChatSuggestion.Prompt -> stringResource(suggestion.resId)
                        }
                        ExpressiveListItem(
                            headline = label,
                            leadingIcon = ImageVector.vectorResource(suggestionIcon(suggestion)),
                            position = stackedListItemPosition(i, suggestions.size),
                            onClick = {
                                if (suggestion.photo) onPickPhoto() else onSuggestion(label)
                            },
                            modifier = Modifier.testTag("suggestionButton$i"),
                        )
                    }
                }
            },
        )
    }
}

/** Bundled prompts get their subject's icon; user-authored suggestions and any
 *  prompt without a dedicated glyph fall back to the idea bulb. */
@DrawableRes
private fun suggestionIcon(suggestion: ChatSuggestion): Int = when {
    suggestion.photo -> R.drawable.photo_camera
    suggestion is ChatSuggestion.Prompt && suggestion.resId == R.string.suggestion_water ->
        R.drawable.water_drop

    suggestion is ChatSuggestion.Prompt && suggestion.resId == R.string.suggestion_weight ->
        R.drawable.monitor_weight

    suggestion is ChatSuggestion.Prompt && suggestion.resId in MEAL_SUGGESTIONS ->
        R.drawable.restaurant

    else -> R.drawable.lightbulb
}

private val MEAL_SUGGESTIONS = setOf(
    R.string.suggestion_eat,
    R.string.suggestion_breakfast,
    R.string.suggestion_lunch,
    R.string.suggestion_dinner,
)

internal val DEFAULT_SUGGESTIONS = listOf(
    ChatSuggestion.Prompt(R.string.suggestion_eat),
    ChatSuggestion.Prompt(R.string.suggestion_photo, photo = true),
    ChatSuggestion.Prompt(R.string.suggestion_water),
)
