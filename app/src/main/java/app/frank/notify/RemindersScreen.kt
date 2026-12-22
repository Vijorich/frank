@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.frank.notify

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveTrailingIcon
import app.frank.ui.SettingsContentColumn
import app.frank.ui.VerticalDisclosure
import app.frank.ui.WriteFailureBanner
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.screenGutter
import kotlinx.coroutines.flow.StateFlow
import timber.log.Timber

@Composable
fun RemindersScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    aiFeaturesEnabled: Boolean = true,
    deps: RemindersScreenDeps = RemindersScreenDeps.fromGraph(),
    // The dialog slot rides the saved state (see RemindersViewModel.KEY_DIALOG), so a
    // process death restores the open dialog with the rest of the screen.
    vm: RemindersViewModel = viewModel(
        initializer = { RemindersViewModel(deps, createSavedStateHandle()) },
    ),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val deletedMsg = stringResource(R.string.weight_deleted)
    val undoLabel = stringResource(R.string.action_undo)
    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        when (effect) {
            is RemindersEffect.SnackDeleted -> destructiveUndo(deletedMsg, undoLabel) {
                vm.undoDeleteSnack(effect.index, effect.reminder)
            }
        }
    }

    var notificationPermissionGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionDeniedOnce by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationPermissionGranted = granted
            if (!granted) permissionDeniedOnce = true
        }
    val needsPermission =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationPermissionGranted

    // Android 14 denies SCHEDULE_EXACT_ALARM by default: without surfacing the grant
    // state, every reminder silently degrades to inexact with no remedy offered.
    val alarmManager = context.getSystemService(android.app.AlarmManager::class.java)
    var exactAlarmsDenied by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms(),
        )
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                val denied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    !alarmManager.canScheduleExactAlarms()
                if (exactAlarmsDenied && !denied) {
                    // Alarms armed while exact access was denied keep their inexact
                    // (Doze-batched) window until each fires once: replay the current
                    // settings so the restored access upgrades them now, not hours late.
                    deps.reminderStore.reArm()
                }
                exactAlarmsDenied = denied
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar.host) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.reminders_title)) },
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
        @Suppress("InlinedApi") // Requesting the API-33 permission string is a no-op on older SDKs.
        RemindersContent(
            state = state,
            aiFeaturesEnabled = aiFeaturesEnabled,
            needsPermission = needsPermission,
            // After the first denial Android stops showing the dialog; sending the
            // user back into it would be a dead control, so the CTA opens the app's
            // notification settings instead.
            permissionPermanentlyDenied = permissionDeniedOnce,
            onRequestPermission = {
                if (permissionDeniedOnce) {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
                            ).putExtra(
                                android.provider.Settings.EXTRA_APP_PACKAGE,
                                context.packageName,
                            ),
                        )
                    }.onFailure { Timber.w(it, "notification settings screen unreachable") }
                } else {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            exactAlarmsDenied = exactAlarmsDenied,
            onRequestExactAlarms = {
                // The API-31 settings action only resolves on 31+, which is also the
                // only range where exactAlarmsDenied can be true; runCatching stays
                // as the last-resort guard for ROMs without the activity.
                @Suppress("InlinedApi")
                runCatching {
                    context.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                            .setData("package:${context.packageName}".toUri()),
                    )
                }.onFailure { Timber.w(it, "exact alarm settings screen unreachable") }
            },
            padding = padding,
            onOpenDialog = vm::open,
            onDismissDialog = vm::dismiss,
            onSetMealEnabled = vm::setMealEnabled,
            onSetWater = vm::setWater,
            onRequestDeleteSnack = vm::deleteSnack,
            onApplyWaterSmart = vm::applyWaterSmart,
            onToggleWaterHour = vm::toggleWaterHour,
            onOpenWaterHourEdit = vm::openWaterHourEdit,
            onEveningToggled = vm::eveningToggled,
            onWeeklyToggled = vm::weeklyToggled,
            onConfirmMealTime = vm::confirmMealTime,
            onConfirmAddSnack = vm::confirmAddSnack,
            onConfirmEvening = vm::confirmEvening,
            onConfirmWeekly = vm::confirmWeekly,
            onSetChatPrompt = vm::setChatPrompt,
            onSetEveningPrompt = vm::setEveningPrompt,
            onMeasurementToggled = vm::measurementToggled,
            onConfirmMeasurement = vm::confirmMeasurement,
            onAddOneShot = vm::confirmAddOneShot,
            onDeleteOneShot = vm::deleteOneShot,
            onConfirmPause = vm::confirmPause,
            onResumeNow = vm::resumeNow,
            onConfirmWaterWake = vm::confirmWaterWake,
            onConfirmWaterSleep = vm::confirmWaterSleep,
            onConfirmWaterHourEdit = vm::confirmWaterHourEdit,
            onRetryPersist = vm::retryPersist,
        )
    }
}

/** The reminders form: a stateless renderer over [RemindersUiState]. Every dialog
 *  opens through [onOpenDialog] carrying the value that describes it, so the screen
 *  holds no dialog state of its own. */
@Composable
internal fun RemindersContent(
    state: RemindersUiState,
    needsPermission: Boolean,
    onRequestPermission: () -> Unit,
    padding: PaddingValues = PaddingValues(),
    aiFeaturesEnabled: Boolean = true,
    permissionPermanentlyDenied: Boolean = false,
    exactAlarmsDenied: Boolean = false,
    onRequestExactAlarms: () -> Unit = {},
    onOpenDialog: (ReminderDialog) -> Unit = {},
    onDismissDialog: () -> Unit = {},
    onSetMealEnabled: (Boolean) -> Unit = {},
    onRequestDeleteSnack: (Int) -> Unit = {},
    onSetWater: (Boolean) -> Unit = {},
    onApplyWaterSmart: (on: Boolean, wakeHour: Int, sleepHour: Int) -> Unit = { _, _, _ -> },
    onToggleWaterHour: (Int) -> Unit = {},
    onOpenWaterHourEdit: (Int?) -> Unit = {},
    onEveningToggled: (Boolean) -> Unit = {},
    onWeeklyToggled: (Boolean) -> Unit = {},
    onMeasurementToggled: (Boolean) -> Unit = {},
    onSetChatPrompt: (String) -> Unit = {},
    onSetEveningPrompt: (String) -> Unit = {},
    onConfirmMealTime: (hour: Int, minute: Int) -> Unit = { _, _ -> },
    onConfirmAddSnack: (hour: Int, minute: Int) -> Unit = { _, _ -> },
    onConfirmEvening: (hour: Int, minute: Int) -> Unit = { _, _ -> },
    onConfirmWeekly: (hour: Int, dayOfWeek: Int) -> Unit = { _, _ -> },
    onConfirmMeasurement: (hour: Int, minute: Int, dayOfWeek: Int) -> Unit = { _, _, _ -> },
    onConfirmWaterWake: (hour: Int) -> Unit = {},
    onConfirmWaterSleep: (hour: Int) -> Unit = {},
    onConfirmWaterHourEdit: (Int) -> Unit = {},
    onAddOneShot: (date: String, hour: Int, minute: Int, message: String) -> Unit = { _, _, _, _ -> },
    onDeleteOneShot: (String) -> Unit = {},
    onConfirmPause: (date: String) -> Unit = {},
    onResumeNow: () -> Unit = {},
    onRetryPersist: () -> Unit = {},
) {
    val settings = state.settings
    val timeLabels = rememberTimeLabels()
    SettingsContentColumn(padding) {
        Column(Modifier.padding(top = Dimens.space16)) {
            WriteFailureBanner(
                failed = state.writeFailed,
                onRetry = onRetryPersist,
                modifier = Modifier.padding(horizontal = screenGutter()),
                trailingGap = Dimens.space12,
            )
            VerticalDisclosure(visible = needsPermission, trailingGap = Dimens.space12) {
                PermissionCard(
                    title = stringResource(R.string.reminders_need_permission_title),
                    message = stringResource(R.string.reminders_need_permission),
                    buttonLabel = stringResource(
                        if (permissionPermanentlyDenied) R.string.reminders_open_settings
                        else R.string.reminders_grant
                    ),
                    onGrant = onRequestPermission,
                )
            }
            VerticalDisclosure(visible = exactAlarmsDenied, trailingGap = Dimens.space12) {
                PermissionCard(
                    title = stringResource(R.string.reminders_exact_alarm_title),
                    message = stringResource(R.string.reminders_exact_alarm_desc),
                    buttonLabel = stringResource(R.string.reminders_exact_alarm_grant),
                    onGrant = onRequestExactAlarms,
                )
            }

            MealRemindersSection(
                settings = settings,
                timeLabels = timeLabels,
                onSetMealEnabled = onSetMealEnabled,
                onRequestDeleteSnack = onRequestDeleteSnack,
                onOpenDialog = onOpenDialog,
            )

            WaterRemindersSection(
                waterTrackingEnabled = state.waterTrackingEnabled,
                settings = settings,
                timeLabels = timeLabels,
                onSetWater = onSetWater,
                onApplyWaterSmart = onApplyWaterSmart,
                onToggleWaterHour = onToggleWaterHour,
                onOpenWaterHourEdit = onOpenWaterHourEdit,
                onOpenDialog = onOpenDialog,
            )

            CadenceRemindersSection(
                settings = settings,
                timeLabels = timeLabels,
                dialog = state.dialog,
                onEveningToggled = onEveningToggled,
                onWeeklyToggled = onWeeklyToggled,
                onMeasurementToggled = onMeasurementToggled,
                onOpenDialog = onOpenDialog,
            )

            OneShotRemindersSection(
                settings = settings,
                timeLabels = timeLabels,
                onOpenDialog = onOpenDialog,
                onDeleteOneShot = onDeleteOneShot,
            )

            if (aiFeaturesEnabled) {
                ExpressiveListItem(
                    headline = stringResource(R.string.reminders_chat_prompt),
                    supportingText = settings.chatPrompt.ifBlank {
                        stringResource(R.string.reminders_chat_prompt_desc)
                    },
                    supportingMaxLines = if (settings.chatPrompt.isBlank()) 1 else 2,
                    trailing = {
                        ExpressiveTrailingIcon(ImageVector.vectorResource(R.drawable.edit))
                    },
                    onClick = { onOpenDialog(ReminderDialog.ChatPrompt) },
                    modifier = Modifier
                        .padding(start = screenGutter(), top = Dimens.space12, end = screenGutter())
                        .testTag("remindersChatPromptRow"),
                )
            }
            PauseRemindersSection(
                settings = settings,
                onResumeNow = onResumeNow,
                onOpenDialog = onOpenDialog,
            )

            // The column no longer arranges gaps: the tail owns its former 12dp
            // lead, so the resting bottom whitespace matches the old layout.
            Spacer(
                Modifier
                    .padding(top = Dimens.space12)
                    .height(Dimens.space24)
            )
        }
    }

    RemindersDialogs(
        state = state,
        aiFeaturesEnabled = aiFeaturesEnabled,
        onDismiss = onDismissDialog,
        onSetChatPrompt = onSetChatPrompt,
        onSetEveningPrompt = onSetEveningPrompt,
        onConfirmMealTime = onConfirmMealTime,
        onConfirmAddSnack = onConfirmAddSnack,
        onConfirmEvening = onConfirmEvening,
        onConfirmWeekly = onConfirmWeekly,
        onConfirmMeasurement = onConfirmMeasurement,
        onConfirmWaterWake = onConfirmWaterWake,
        onConfirmWaterSleep = onConfirmWaterSleep,
        onConfirmWaterHour = onConfirmWaterHourEdit,
        onAddOneShot = onAddOneShot,
        onConfirmPause = onConfirmPause,
    )
}

class RemindersScreenDeps(
    val goals: StateFlow<NutritionGoals>,
    /** The nutrition settings ride along for the water-tracking flag: while it
     *  is off the water reminder section is hidden and no water alarm arms. */
    val nutritionSettings: StateFlow<NutritionSettings>,
    val reminderStore: ReminderSettingsStore,
) {
    companion object {
        fun fromGraph(): RemindersScreenDeps = RemindersScreenDeps(
            App.graph.nutritionRepo.goals,
            App.graph.nutritionRepo.settings,
            App.graph.reminderSettingsStore,
        )
    }
}
