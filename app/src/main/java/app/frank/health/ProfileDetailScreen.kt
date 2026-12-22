package app.frank.health

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.nutrition.NutritionRepository
import app.frank.settings.UiPrefs
import app.frank.ui.AppButton
import app.frank.ui.AppIconButton
import app.frank.ui.AppTextField
import app.frank.ui.AppTextButton
import app.frank.ui.Dimens
import app.frank.ui.ErrorInline
import app.frank.ui.SectionHeader
import app.frank.ui.rememberScreenSnackbar
import java.time.ZoneId

class ProfileDetailScreenDeps(
    val profileRepo: HealthProfileRepository,
    val nutritionRepo: NutritionRepository,
    val uiPrefs: UiPrefs,
) {
    companion object {
        fun fromGraph() =
            ProfileDetailScreenDeps(
                App.graph.healthProfileRepo,
                App.graph.nutritionRepo,
                App.graph.uiPrefs,
            )
    }
}

@Composable
fun ProfileDetailScreen(
    onBack: () -> Unit,
    onOpenGoals: () -> Unit,
    modifier: Modifier = Modifier,
    deps: ProfileDetailScreenDeps = ProfileDetailScreenDeps.fromGraph(),
    vm: ProfileDetailViewModel = viewModel { ProfileDetailViewModel(deps) },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = rememberScreenSnackbar()
    val removedMsg = stringResource(R.string.profile_item_removed_snack)
    val undoLabel = stringResource(R.string.action_undo)
    val avatarFailedMsg = stringResource(R.string.profile_avatar_failed)
    val pickAvatar = rememberAvatarPicker(
        onPicked = vm::setAvatarJpegBase64,
        onError = { snackbar.show(avatarFailedMsg, replace = true) },
    )
    ProfileDetailContent(
        state = state,
        modifier = modifier,
        zone = deps.nutritionRepo.zone(),
        onBack = onBack,
        onOpenGoals = onOpenGoals,
        onUpdateProfile = vm::updateProfile,
        onLogWeight = vm::logWeight,
        onRetryWrite = vm::retryWrite,
        snackbarHost = { SnackbarHost(snackbar.host) },
        onPickAvatar = pickAvatar,
        onRemoveAvatar = vm::clearAvatar,
        // The removal is reported per section callback, not as a channel effect, so
        // the shell issues the undo itself on the shared host.
        onItemRemoved = { _, undo -> snackbar.destructiveUndo(removedMsg, undoLabel, undo) },
    )
}

/** Stateless profile-editor renderer; persistence lives in [ProfileDetailViewModel].
 *  One grouped form: Basics (avatar header, birth date, sex; name is edited from
 *  the header's overflow menu), Body (height, weight record, activity, read-only
 *  Goal link — edited on its own screen) and Food preferences (diet style,
 *  allergies, conditions, likes, dislikes). */
@Composable
internal fun ProfileDetailContent(
    state: ProfileDetailUiState,
    zone: ZoneId,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onOpenGoals: () -> Unit = {},
    onUpdateProfile: ((HealthProfile) -> HealthProfile) -> Unit = {},
    onLogWeight: (grams: Double, iso: String) -> Unit = { _, _ -> },
    onRetryWrite: () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    onPickAvatar: () -> Unit = {},
    onRemoveAvatar: () -> Unit = {},
    onItemRemoved: ((item: String, undo: () -> Unit) -> Unit)? = null,
) {
    var editingName by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        modifier = modifier,
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.health_section_profile)) },
                navigationIcon = {
                    AppIconButton(onClick = onBack) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = Dimens.formContentMaxWidth)
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
            ) {
                if (state.writeFailed) {
                    // Auto-save has no Save button: a failed write must say so where
                    // the edit happened, not only on the Health home.
                    ErrorInline(
                        message = stringResource(R.string.health_write_failed),
                        retryLabel = stringResource(R.string.action_retry),
                        onRetry = onRetryWrite,
                        modifier = Modifier
                            .padding(
                                start = Dimens.space16,
                                end = Dimens.space16,
                                top = Dimens.space16,
                            )
                            .testTag("profileWriteFailed"),
                    )
                }
                // No spacer here: the section header's own 24dp top breath is the gap
                // (§4.5), and stacking 12dp on it read as 36.
                SectionHeader(
                    stringResource(R.string.profile_section_basics),
                    modifier = Modifier.testTag("profile-section-basics"),
                )
                ProfileAvatarSection(
                    name = state.profile.name,
                    imageBase64 = state.avatarJpegBase64,
                    onEditName = { editingName = true },
                    onPick = onPickAvatar,
                    onRemove = onRemoveAvatar,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.space16),
                )
                Spacer(Modifier.height(Dimens.space16))
                ProfileIdentitySection(
                    profile = state.profile,
                    dateFormat = state.settings.dateFormat,
                    zone = zone,
                    onProfileChange = onUpdateProfile,
                    includeName = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.space16),
                )

                SectionHeader(
                    stringResource(R.string.profile_section_body),
                    modifier = Modifier.testTag("profile-section-body"),
                )
                ProfileBodySection(
                    profile = state.profile,
                    settings = state.settings,
                    currentWeightKg = state.currentWeightKg,
                    zone = zone,
                    onProfileChange = onUpdateProfile,
                    onLogWeight = onLogWeight,
                    goals = state.goals,
                    onOpenGoals = onOpenGoals,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.space16),
                )

                SectionHeader(
                    stringResource(R.string.profile_section_food),
                    modifier = Modifier.testTag("profile-section-food"),
                )
                ProfilePreferencesSection(
                    profile = state.profile,
                    onProfileChange = onUpdateProfile,
                    onItemRemoved = onItemRemoved,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.space16),
                )
                Spacer(Modifier.height(Dimens.space24))
            }
        }
    }
    if (editingName) {
        EditNameDialog(
            initial = state.profile.name,
            onSave = { name ->
                onUpdateProfile { it.copy(name = name) }
                editingName = false
            },
            onDismiss = { editingName = false },
        )
    }
}

@Composable
private fun EditNameDialog(
    initial: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberSaveable(initial, saver = TextFieldState.Saver) {
        TextFieldState(initial)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_name_edit)) },
        text = {
            AppTextField(
                state = state,
                label = stringResource(R.string.profile_name),
                singleLine = true,
                inputTransformation = InputTransformation.maxLengthTrim(MAX_NAME_LENGTH),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profileEditNameField"),
            )
        },
        confirmButton = {
            AppButton(
                onClick = { onSave(state.text.toString().trim()) },
                modifier = Modifier.testTag("profileEditNameSave"),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
