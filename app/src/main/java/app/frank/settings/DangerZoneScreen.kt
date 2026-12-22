package app.frank.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.R
import app.frank.ui.AppButtonSize
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.ConfirmDialog
import app.frank.ui.Dimens
import app.frank.ui.RoutedScreen
import app.frank.ui.WriteFailureBanner
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.screenGutter
import app.frank.ui.SettingsContentColumn

/**
 * Destructive data actions live on their own screen, away from the settings rows
 * that are part of normal use. The screen owns the confirm dialogs; the buttons
 * wipe nutrition, body and chat data and offer the narrow personalization reset
 * plus the broader app resets.
 */
@Composable
fun DangerZoneScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    aiFeaturesEnabled: Boolean = true,
    deps: DiaryDataScreenDeps = DiaryDataScreenDeps.fromGraph(),
    vm: DiaryDataViewModel = viewModel { DiaryDataViewModel(deps) },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val personalizationResetDoneMsg = stringResource(R.string.personalization_reset_done)
    val snackbar = rememberEffectSnackbarHost(vm.resetFinished, vm) {
        show(personalizationResetDoneMsg)
    }
    RoutedScreen(
        title = stringResource(R.string.danger_zone),
        modifier = modifier,
        onBack = onBack,
        snackbarHost = { SnackbarHost(snackbar.host) },
    ) { padding ->
        SettingsContentColumn(padding) {
            WriteFailureBanner(
                failed = state.personalizationWriteFailed,
                onRetry = vm::retryPersonalization,
                modifier = Modifier.padding(
                    start = screenGutter(),
                    end = screenGutter(),
                    top = Dimens.space16,
                ),
            )
            // The app bar already names the screen: these blocks follow it
            // directly, separated only by the 24dp breath above the first one.
            Spacer(Modifier.height(Dimens.space24))
            // Data wipes first, most specific to broadest: nutrition, body
            // records, chats. The start-over resets close as one broader block.
            AppFilledTonalButton(
                onClick = { vm.requestWipe(true) },
                enabled = state.hasNutritionData,
                size = AppButtonSize.M,
                destructive = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = screenGutter())
                    .testTag("diary-wipe-action"),
            ) { Text(stringResource(R.string.settings_wipe_nutrition)) }
            Spacer(Modifier.height(Dimens.space8))
            AppFilledTonalButton(
                onClick = { vm.requestWipeMeasurements(true) },
                enabled = state.hasMeasurements,
                size = AppButtonSize.M,
                destructive = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = screenGutter())
                    .testTag("diary-wipe-measurements-action"),
            ) { Text(stringResource(R.string.settings_wipe_measurements)) }
            if (aiFeaturesEnabled) {
                Spacer(Modifier.height(Dimens.space8))
                AppFilledTonalButton(
                    onClick = { vm.requestClearChats(true) },
                    enabled = state.sessions.isNotEmpty(),
                    size = AppButtonSize.M,
                    destructive = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = screenGutter())
                        .testTag("diary-delete-chats-action"),
                ) {
                    Text(
                        stringResource(R.string.settings_delete_chats)
                    )
                }
            }
            Spacer(Modifier.height(Dimens.space24))
            // Start-over resets: always armed, they are meaningful even with no
            // data (settings and the wizard gate are theirs to reset too). The
            // narrow personalization reset comes first, before the broader app resets.
            AppFilledTonalButton(
                onClick = { vm.requestResetPersonalization(true) },
                enabled = !state.resettingPersonalization,
                size = AppButtonSize.M,
                destructive = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = screenGutter())
                    .testTag("personalization-reset-action"),
            ) { Text(stringResource(R.string.personalization_reset_button)) }
            Spacer(Modifier.height(Dimens.space8))
            AppFilledTonalButton(
                onClick = { vm.requestResetApp(false) },
                size = AppButtonSize.M,
                destructive = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = screenGutter())
                    .testTag("diary-reset-action"),
            ) { Text(stringResource(R.string.settings_reset_app)) }
            Spacer(Modifier.height(Dimens.space8))
            AppFilledTonalButton(
                onClick = { vm.requestResetApp(true) },
                size = AppButtonSize.M,
                destructive = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = screenGutter())
                    .testTag("diary-reset-full-action"),
            ) { Text(stringResource(R.string.settings_reset_app_full)) }
            Spacer(Modifier.height(Dimens.space24))
        }
    }

    if (state.confirmWipe && state.hasNutritionData) {
        ConfirmDialog(
            title = stringResource(R.string.settings_wipe_nutrition_title),
            text = stringResource(R.string.settings_wipe_nutrition_text),
            onConfirm = vm::wipeNutrition,
            onDismiss = { vm.requestWipe(false) },
        )
    }
    if (state.confirmWipeMeasurements && state.hasMeasurements) {
        ConfirmDialog(
            title = stringResource(R.string.settings_wipe_measurements_title),
            text = stringResource(R.string.settings_wipe_measurements_text),
            onConfirm = vm::wipeMeasurements,
            onDismiss = { vm.requestWipeMeasurements(false) },
        )
    }
    if (state.pendingReset != null) {
        val wipeProviders = state.pendingReset == true
        ConfirmDialog(
            title = stringResource(
                if (wipeProviders) {
                    R.string.settings_reset_app_full_title
                } else {
                    R.string.settings_reset_app_title
                }
            ),
            text = stringResource(
                if (wipeProviders) {
                    R.string.settings_reset_app_full_text
                } else {
                    R.string.settings_reset_app_text
                }
            ),
            confirmLabel = stringResource(R.string.settings_reset_app_confirm),
            onConfirm = { vm.resetApp(wipeProviders) },
            onDismiss = { vm.requestResetApp(null) },
        )
    }
    if (state.confirmResetPersonalization) {
        ConfirmDialog(
            title = stringResource(R.string.personalization_reset_confirm_title),
            text = stringResource(R.string.personalization_reset_confirm_text),
            confirmLabel = stringResource(R.string.personalization_reset_confirm),
            confirmTag = "personalizationResetConfirm",
            onConfirm = vm::confirmResetPersonalization,
            onDismiss = { vm.requestResetPersonalization(false) },
        )
    }
    if (state.confirmClearChats) {
        ConfirmDialog(
            title = stringResource(R.string.settings_delete_all_title),
            text = pluralStringResource(
                R.plurals.settings_confirm_clear,
                state.sessions.size,
                state.sessions.size
            ),
            confirmLabel = stringResource(R.string.action_delete_all),
            onConfirm = vm::clearChats,
            onDismiss = { vm.requestClearChats(false) },
        )
    }
}
