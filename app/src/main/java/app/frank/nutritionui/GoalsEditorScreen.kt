package app.frank.nutritionui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.frank.App
import app.frank.R
import app.frank.goals.GoalFieldsColumn
import app.frank.goals.GoalForm
import app.frank.goals.GoalInputsSection
import app.frank.goals.GoalWeightSection
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.NutritionRepository
import app.frank.ui.AppIconButton
import app.frank.ui.ConfirmDialog
import app.frank.ui.Dimens
import app.frank.ui.DirtySaveBar
import app.frank.ui.dirtySaveBarClearance
import app.frank.ui.ErrorInline
import app.frank.ui.rememberScreenSnackbar

/** Wires the [GoalsEditorViewModel] (draft in [SavedStateHandle], so the form
 *  survives process death) and renders [GoalsEditorContent] from its state. */
@Composable
fun GoalsEditorScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    repo: NutritionRepository = App.graph.nutritionRepo,
    profileRepo: HealthProfileRepository = App.graph.healthProfileRepo,
    vm: GoalsEditorViewModel = viewModel(
        initializer = { GoalsEditorViewModel(repo, profileRepo, createSavedStateHandle()) },
    ),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val bodyFatClearedMsg = stringResource(R.string.calc_body_fat_removed_snack)
    val undoLabel = stringResource(R.string.action_undo)
    val snackbar = rememberScreenSnackbar()

    LaunchedEffect(vm) {
        vm.effects.collect { onBack() }
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = state.dirty,
        onBackCompleted = { vm.requestLeave() },
    )

    GoalsEditorContent(
        state = state,
        form = vm.form,
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar.host) },
        onNavigateUp = vm::requestLeave,
        onSave = vm::save,
        onRetrySave = vm::save,
        onDismissDiscard = vm::dismissDiscard,
        onConfirmDiscard = vm::confirmDiscard,
        onBodyFatCleared = { entry ->
            // Clearing body fat deletes a measurement: reversible, so undo-first.
            snackbar.destructiveUndo(bodyFatClearedMsg, undoLabel) {
                vm.form.restoreBodyFat(entry)
            }
        },
    )
}

/** Stateless renderer for the goals form; [form] is the VM-owned draft whose
 *  fields the shared goal widgets read and mutate directly. */
@Composable
internal fun GoalsEditorContent(
    state: GoalsEditorUiState,
    form: GoalForm,
    modifier: Modifier = Modifier,
    onNavigateUp: () -> Unit = {},
    onSave: () -> Unit = {},
    onRetrySave: () -> Unit = {},
    onDismissDiscard: () -> Unit = {},
    onConfirmDiscard: () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    onBodyFatCleared: ((entry: MeasurementEntry) -> Unit)? = null,
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nutrition_goals)) },
                navigationIcon = {
                    AppIconButton(onClick = onNavigateUp) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .widthIn(max = Dimens.formContentMaxWidth)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                if (state.writeFailed) {
                    ErrorInline(
                        message = stringResource(R.string.write_failed_text),
                        retryLabel = stringResource(R.string.action_retry),
                        onRetry = onRetrySave,
                        modifier = Modifier
                            .padding(horizontal = Dimens.space16, vertical = Dimens.space8)
                            .testTag("goals-save-failed"),
                    )
                } else {
                    Spacer(Modifier.height(Dimens.space16))
                }

                GoalWeightSection(form, modifier = Modifier.padding(horizontal = Dimens.space16))
                Spacer(Modifier.height(Dimens.space16))

                GoalFieldsColumn(form)

                // SectionHeader owns the 24dp top rhythm; a preceding spacer
                // would double it to 48dp.
                GoalInputsSection(
                    form,
                    onBodyFatCleared = onBodyFatCleared,
                )

                // Tail clearance follows the save bar's own entrance (§3.5).
                Spacer(Modifier.dirtySaveBarClearance(state.dirty))
            }

            DirtySaveBar(
                visible = state.dirty,
                enabled = state.saveEnabled && !state.saving,
                onSave = onSave,
                modifier = Modifier.align(Alignment.BottomCenter),
                // The screen body already applied the Scaffold bottom inset and
                // IME padding; the bar must not add a second band.
                applyBottomInset = false,
            )
        }
    }

    if (state.discardOpen) {
        ConfirmDialog(
            title = stringResource(R.string.goals_discard_title),
            text = stringResource(R.string.goals_discard_text),
            confirmLabel = stringResource(R.string.action_discard),
            destructive = true,
            onConfirm = onConfirmDiscard,
            onDismiss = onDismissDiscard,
        )
    }
}
