package app.frank.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderChoice
import app.frank.connections.ProviderConnection
import app.frank.providers.AddProviderFormFields
import app.frank.providers.AddProviderUiState
import app.frank.providers.ModelPickerList
import app.frank.providers.providerChoiceLabel
import app.frank.ui.Dimens
import app.frank.ui.ErrorInline
import app.frank.ui.ExpressiveToggleItem
import app.frank.ui.heading
import app.frank.ui.stepContentTransform

/** The provider step's visible branch. */
private enum class ProviderPhase { FORM, PICKER }

/**
 * The wizard's AI step: first asks whether the user wants AI at all, then (only
 * while enabled) shows the same pieces as the settings Add-provider flow
 * ([AddProviderFormFields], [ModelPickerList]) — identical form with vendor
 * presets, then the model picker with search and favorites. The wizard has no
 * second confirm screen, so the first model tap commits the connection via
 * [onPickAndCommit]; after that taps re-point the committed connection's default
 * model in place. There is no collapsed summary state: while a connection
 * exists the step keeps showing the full picker with the chosen model
 * highlighted. Stateless: the host owns the [AddProviderUiState] producer (the
 * settings flow's view model) and its effects.
 */
@Composable
internal fun ProviderStep(
    state: AddProviderUiState,
    connections: List<Pair<ProviderConnection, ConnectionStatus>>,
    registryLoading: Boolean,
    modifier: Modifier = Modifier,
    aiEnabled: Boolean = true,
    onAiEnabledChange: (Boolean) -> Unit = {},
    onConnect: (fallbackName: String) -> Unit = {},
    onChoiceChange: (ProviderChoice) -> Unit = {},
    onNameChange: (String) -> Unit = {},
    onBaseUrlChange: (String) -> Unit = {},
    onApiKeyChange: (String) -> Unit = {},
    onPickAndCommit: (modelId: String, fallbackName: String) -> Unit = { _, _ -> },
    onToggleFavorite: (String) -> Unit = {},
    onReselectModel: (connId: String, modelId: String) -> Unit = { _, _ -> },
    onToggleCommittedFavorite: (connId: String, modelId: String) -> Unit = { _, _ -> },
) {
    val fallbackName = providerChoiceLabel(state.kind, state.baseUrl)

    Column(modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.onb_ai_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier
                .padding(horizontal = Dimens.space16)
                .heading(),
        )
        Spacer(Modifier.height(Dimens.space8))
        Text(
            stringResource(R.string.onb_ai_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Dimens.space16),
        )
        Spacer(Modifier.height(Dimens.space16))
        ExpressiveToggleItem(
            title = stringResource(R.string.onb_ai_enable),
            subtitle = stringResource(R.string.onb_ai_enable_desc),
            checked = aiEnabled,
            onCheckedChange = onAiEnabledChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.space16)
                .testTag("wizard-ai-toggle"),
        )

        // AI opted out: the question is the whole step and Next continues.
        if (!aiEnabled) return@Column
        Spacer(Modifier.height(Dimens.space16))

        val validated = state.validated
        val committed = connections.firstOrNull { (_, s) -> s is ConnectionStatus.Connected }
        val committedStatus = committed?.second as? ConnectionStatus.Connected
        if (registryLoading) {
            // The registry read is not a step: it resolves into the form or the
            // picker without a directional slide.
            val loadingLabel = stringResource(R.string.loading_provider_registry)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppLoadingIndicator(
                    Modifier
                        .size(Dimens.progressIndicatorSize)
                        .testTag("onb-provider-loading"),
                    contentDescription = loadingLabel,
                )
                Spacer(Modifier.width(Dimens.space8))
                Text(loadingLabel, style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }
        // A fresh picker and an already-committed model list are the same screen:
        // committing a tap must not replay the picker's entrance.
        val phase = if (
            (committedStatus != null && committedStatus.models.isNotEmpty()) ||
            (validated != null && validated.models.isNotEmpty())
        ) {
            ProviderPhase.PICKER
        } else {
            ProviderPhase.FORM
        }
        val forwardStep = stepContentTransform(forward = true)
        val backwardStep = stepContentTransform(forward = false)
        AnimatedContent(
            targetState = phase,
            transitionSpec = {
                if (targetState == ProviderPhase.PICKER) forwardStep else backwardStep
            },
            label = "providerStep",
        ) { target ->
            when (target) {
                // Committed connection (from this session or recovered after a
                // process recreation): the picker reads its stored model list, taps
                // re-point its default model in place.
                ProviderPhase.PICKER -> {
                    val committedNow = committedStatus
                    val freshNow = validated
                    val connection = committed?.first
                    // The model list belongs to the validation that opened this
                    // picker: snapshot it so an outgoing picker still has rows while
                    // a dismiss clears `validated`.
                    val modelIds = remember {
                        (committedNow?.models ?: freshNow?.models).orEmpty().map { it.id }
                    }
                    if (committedNow != null && connection != null) {
                        ModelPickerList(
                            models = modelIds,
                            picked = connection.modelId,
                            favorites = connection.favoriteModels,
                            onPick = { m -> onReselectModel(connection.id, m) },
                            onToggleFavorite = { m -> onToggleCommittedFavorite(connection.id, m) },
                            fillRemainingHeight = false,
                        )
                    } else {
                        // Freshly validated: the first tap commits the connection
                        // with the picked model — the wizard has no second confirm.
                        ModelPickerList(
                            models = modelIds,
                            picked = state.pickedModel,
                            favorites = state.favorites,
                            onPick = { m -> onPickAndCommit(m, fallbackName) },
                            onToggleFavorite = onToggleFavorite,
                            fillRemainingHeight = false,
                        )
                    }
                }

                ProviderPhase.FORM -> {
                    if (committed != null) {
                        // Committed but model-less: no model list to pick from, so
                        // Next stays gated; the user can retry with a corrected
                        // endpoint (a new connection) or skip the step.
                        ErrorInline(
                            stringResource(R.string.onb_no_models),
                            modifier = Modifier.padding(horizontal = Dimens.space16),
                        )
                        Spacer(Modifier.height(Dimens.space8))
                    }
                    AddProviderFormFields(
                        state = state,
                        connectError = state.lastError,
                        onChoiceChange = onChoiceChange,
                        onNameChange = onNameChange,
                        onBaseUrlChange = onBaseUrlChange,
                        onApiKeyChange = onApiKeyChange,
                        onConnect = onConnect,
                    )
                }
            }
        }
    }
}
