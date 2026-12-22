package app.frank.nutritionui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.backup.AutoBackupFailure
import app.frank.backup.BackupAutoSettings
import app.frank.nutrition.NutritionFormats
import app.frank.settings.LocalDateFormat
import app.frank.ui.AppButtonSize
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.CalloutInline
import app.frank.ui.Dimens
import app.frank.ui.ErrorInline
import app.frank.ui.ExpressiveDropdownItem
import app.frank.ui.VerticalDisclosure
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.ExpressiveToggleItem
import app.frank.ui.ExpressiveTrailingIcon
import app.frank.ui.FlexibleSelector
import app.frank.ui.MenuOption
import app.frank.ui.SectionHeader
import app.frank.ui.StackedListItemPosition
import app.frank.ui.WriteFailureBanner
import app.frank.ui.rememberIs24Hour
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.stackedSegmentShape
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** The "Automatic backups" block of the data and backup screen: mode, schedule,
 *  retention cap, SAF folder and password in one merged card. The mode row is a
 *  dropdown whose subtitle names the current mode, so the card reads as one
 *  setting per row. OFF keeps only that row; AUTO additionally asks for folder +
 *  password before it can run.
 *
 *  [modifier] carries the caller's section gap only: the block emits two top-level
 *  nodes (the card and the round-now action), so the space inside the block stays
 *  this file's business. Keep that split and the spacing child-owned: the host
 *  column arranges no gaps, so a future edit merging the two nodes would
 *  double-apply or silently lose their 24dp top steps. */
@Composable
internal fun AutoBackupSection(
    /** The profile time zone: a backup stamp is a moment, so the date and the
     *  clock it shows are the ones the rest of the app uses, not the device's. */
    zone: ZoneId,
    modifier: Modifier = Modifier,
    vm: AutoBackupViewModel = viewModel(
        initializer = {
            AutoBackupViewModel(App.graph.backupPrefs, App.graph.backupSecrets)
        },
    ),
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val passwordSet by vm.passwordSet.collectAsStateWithLifecycle()
    val writeFailed by vm.writeFailed.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val locale = uiLocale()
    val dateFormat = LocalDateFormat.current
    val is24Hour = rememberIs24Hour()
    var passwordDialogOpen by remember { mutableStateOf(false) }
    var manualQueued by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri -> vm.onFolderPicked(context, uri) }

    val modeOptions = listOf(
        MenuOption(BackupAutoSettings.Mode.OFF, stringResource(R.string.auto_backup_mode_off)),
        MenuOption(BackupAutoSettings.Mode.REMIND, stringResource(R.string.auto_backup_mode_remind)),
        MenuOption(BackupAutoSettings.Mode.AUTO, stringResource(R.string.auto_backup_mode_auto)),
    ).toImmutableList()
    val copiesOptions = BackupAutoSettings.ALLOWED_COPIES.map { it to it.toString() }

    val isOff = settings.mode == BackupAutoSettings.Mode.OFF
    val isAuto = settings.mode == BackupAutoSettings.Mode.AUTO
    val showLastBackup = !isOff && settings.lastSuccessIso.isNotBlank()
    val failureText = settings.lastFailure?.let { failure ->
        when (failure) {
            AutoBackupFailure.FOLDER_MISSING,
            AutoBackupFailure.PASSWORD_MISSING -> null

            AutoBackupFailure.FOLDER_UNAVAILABLE ->
                stringResource(R.string.auto_backup_folder_unavailable)

            AutoBackupFailure.WRITE_FAILED -> stringResource(R.string.auto_backup_failed_text)
        }
    }
    // The disclosure's exit keeps the row composed while it collapses, so the
    // message is served from the last non-null failure text: the store clears
    // the failure on the next success while the row is still animating out.
    // Written after successful composition (SideEffect, before layout), not during
    // it: a composition write is only safe while nothing reads the value first,
    // and this one feeds the row below.
    var shownFailureText by remember { mutableStateOf<String?>(null) }
    SideEffect(failureText) { if (failureText != null) shownFailureText = failureText }

    LaunchedEffect(settings.lastSuccessIso, settings.lastFailureIso) {
        if (settings.lastSuccessIso.isNotBlank() || settings.lastFailureIso.isNotBlank()) {
            manualQueued = false
        }
    }

    // Every setting of this block lives in ONE merged card: the mode row is the
    // first segment, the schedule rows follow, the retention control closes it. A
    // floating title above a control that then sat above a separately-titled card
    // read as two unrelated blocks (and put the mode switch before its own heading).
    // Only the always-visible mode row sits in the group's seamed content column;
    // every conditional row rides in its `trailing` slot, carrying the 2dp seam as
    // its disclosure's leadingGap, so the seam lives inside the clipped bounds and
    // collapses with the row instead of snapping at disposal (§3.5 "Settings stacked
    // rows", user decision 2026-12-07).
    // Each row's slot is derived from the CURRENT visibility flags, never from a
    // counter over composed rows: a disclosure keeps its row composed while the row
    // collapses (see VerticalDisclosure), so a counter would hand that row a slot
    // past the shrunken segment list (IndexOutOfBoundsException) and push the rows
    // that stay visible past their own slots. A row whose flag is off points one
    // past the end and takes the inner-corner fallback while it animates out; the
    // visible rows own the group's outer corners, so neighbour corners still snap
    // immediately when the set of visible rows changes.
    val segmentCount = 1 +
        (if (isOff) 0 else 1) +
        (if (isAuto) 2 else 0) +
        (if (isAuto) 1 else 0) +
        (if (showLastBackup) 1 else 0)
    fun positionFor(ordinal: Int): StackedListItemPosition =
        if (ordinal < segmentCount) {
            stackedListItemPosition(ordinal, segmentCount)
        } else {
            StackedListItemPosition.MIDDLE
        }

    // Slots of the visible rows in card order, after the always-visible mode row.
    val weeklyOrdinal = if (isOff) segmentCount else 1
    val folderOrdinal = if (isAuto) 2 else segmentCount
    val passwordOrdinal = if (isAuto) 3 else segmentCount
    val copiesOrdinal = if (isAuto) 4 else segmentCount
    val lastBackupOrdinal = if (showLastBackup) segmentCount - 1 else segmentCount

    Column(modifier) {
        // The banner owns its disclosure (§3.5 "Disclosures"), keyed on the
        // write-failure flag directly — no outer wrapper needed here.
        WriteFailureBanner(
            failed = writeFailed,
            onRetry = vm::retryPersist,
            modifier = Modifier.padding(horizontal = screenGutter(), vertical = Dimens.space8),
        )
        VerticalDisclosure(visible = isAuto && failureText != null) {
            ErrorInline(
                message = shownFailureText.orEmpty(),
                modifier = Modifier
                    .padding(horizontal = screenGutter(), vertical = Dimens.space8)
                    .testTag("auto_backup_failure"),
            )
        }
        // The section's own top step arrives through the caller's [modifier], so the
        // header's own top step is dropped at this boundary (§4.5).
        SectionHeader(
            stringResource(R.string.auto_backup_section),
            topSpacing = 0.dp,
            horizontalPadding = screenGutter(),
        )
        ExpressiveStackedGroup(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter()),
            trailing = {
                VerticalDisclosure(visible = !isOff, leadingGap = Dimens.stackedListGap) {
                    val weeklyPosition = positionFor(weeklyOrdinal)
                    ExpressiveToggleItem(
                        title = stringResource(R.string.auto_backup_weekly),
                        checked = settings.weekly,
                        onCheckedChange = vm::setWeekly,
                        modifier = Modifier.testTag("auto_backup_frequency"),
                        position = weeklyPosition,
                    )
                }

                // Folder, password and retention share one disclosure: the same mode
                // flag gates all three, and this nested group gives them their 2dp
                // seams without the trailing slot arranging a gap of its own. The
                // last-run row stays a sibling of this block instead: it also shows
                // in REMIND mode, and its slot in `segmentCount` is counted there,
                // so hiding it inside the AUTO block would leave a square bottom
                // corner on the weekly row.
                VerticalDisclosure(visible = isAuto, leadingGap = Dimens.stackedListGap) {
                    ExpressiveStackedGroup {
                        val folderPosition = positionFor(folderOrdinal)
                        val folderName = remember(settings.treeUri) {
                            settings.treeUri.takeIf { it.isNotBlank() }?.let { uri ->
                                runCatching {
                                    DocumentFile.fromTreeUri(
                                        context,
                                        android.net.Uri.parse(uri),
                                    )?.name
                                }.getOrNull()
                            }
                        }
                        ExpressiveListItem(
                            headline = stringResource(R.string.auto_backup_folder),
                            supportingText = folderName
                                ?: stringResource(R.string.auto_backup_folder_none),
                            trailing = {
                                ExpressiveTrailingIcon(
                                    ImageVector.vectorResource(R.drawable.edit)
                                )
                            },
                            onClick = { folderPicker.launch(null) },
                            modifier = Modifier.testTag("auto_backup_folder"),
                            position = folderPosition,
                        )

                        val passwordPosition = positionFor(passwordOrdinal)
                        ExpressiveListItem(
                            headline = stringResource(R.string.auto_backup_password),
                            supportingText = stringResource(
                                if (passwordSet) R.string.auto_backup_password_set
                                else R.string.auto_backup_password_missing
                            ),
                            trailing = {
                                ExpressiveTrailingIcon(
                                    ImageVector.vectorResource(R.drawable.edit)
                                )
                            },
                            onClick = { passwordDialogOpen = true },
                            modifier = Modifier.testTag("auto_backup_password"),
                            position = passwordPosition,
                        )

                        val copiesPosition = positionFor(copiesOrdinal)
                        AutoBackupControlSegment(
                            shape = stackedSegmentShape(copiesPosition),
                            modifier = Modifier.testTag("auto_backup_copies"),
                        ) {
                            Text(
                                stringResource(R.string.auto_backup_copies),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.height(Dimens.space8))
                            FlexibleSelector(
                                options = copiesOptions.toImmutableList(),
                                selected = settings.maxCopies,
                                onSelect = vm::setMaxCopies,
                                tagFor = { "auto_backup_copies_$it" },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                // Also shown in REMIND, so this row is gated on `showLastBackup`
                // rather than on the AUTO block above; its seam is its own leading
                // gap either way, so collapsing it leaves none behind.
                VerticalDisclosure(
                    visible = showLastBackup,
                    leadingGap = Dimens.stackedListGap,
                ) {
                    val lastBackupPosition = positionFor(lastBackupOrdinal)
                    // The stamp is a formatted display value, not a timestamp cache:
                    // rebuilt only when one of its inputs changes.
                    val stamp = remember(settings.lastSuccessIso, zone, dateFormat, locale, is24Hour) {
                        formatAutoBackupStamp(
                            settings.lastSuccessIso,
                            zone,
                            dateFormat,
                            locale,
                            is24Hour,
                        )
                    }
                    ExpressiveListItem(
                        headline = stringResource(R.string.auto_backup_last_backup_row),
                        supportingText = stamp,
                        modifier = Modifier.testTag("auto_backup_last_success"),
                        position = lastBackupPosition,
                    )
                }
            },
        ) {
            val modePosition = positionFor(0)
            ExpressiveDropdownItem(
                title = stringResource(R.string.auto_backup_mode_title),
                subtitle = modeOptions.first { it.key == settings.mode }.label,
                options = modeOptions,
                selectedKey = settings.mode,
                onSelectRequest = vm::setMode,
                modifier = Modifier.testTag("auto_backup_mode"),
                tagPrefix = "auto_backup_mode",
                position = modePosition,
            )
        }
    }

    VerticalDisclosure(visible = isAuto, leadingGap = Dimens.space24) {
        // One group, one cadence: the 24dp gap above this block is the disclosure's
        // own leading gap (the host column arranges no section gaps), so the callout
        // and the action sit 12dp apart inside this block instead of adding their
        // own spacers on top of that gap.
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Dimens.space12),
        ) {
            if (settings.treeUri.isBlank()) {
                CalloutInline(
                    message = stringResource(R.string.auto_backup_folder_needed),
                    modifier = Modifier
                        .padding(horizontal = screenGutter())
                        .testTag("auto_backup_folder_needed"),
                )
            }
            if (!passwordSet) {
                CalloutInline(
                    message = stringResource(R.string.auto_backup_password_needed),
                    modifier = Modifier
                        .padding(horizontal = screenGutter())
                        .testTag("auto_backup_password_needed"),
                )
            }

            // Tonal, not filled: "Share backup" is the backup screen's primary
            // action; two identical filled M buttons would compete for it.
            AppFilledTonalButton(
                onClick = { manualQueued = vm.runNow(context) },
                enabled = passwordSet && settings.treeUri.isNotBlank(),
                size = AppButtonSize.M,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = screenGutter())
                    .testTag("auto_backup_now"),
            ) {
                Text(stringResource(R.string.auto_backup_run_now))
            }
            if (manualQueued) {
                Text(
                    stringResource(R.string.auto_backup_started),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = screenGutter())
                        .testTag("auto_backup_started"),
                )
            }
        }
    }

    if (passwordDialogOpen) {
        BackupPasswordDialog(
            create = true,
            onDismiss = { passwordDialogOpen = false },
            onConfirm = { value ->
                vm.setPassword(value)
                passwordDialogOpen = false
            },
        )
    }
}

/** One non-row segment of the automatic-backup card: the retention control in the
 *  same surface/shape language as the rows around it, so the copies choice stays
 *  inside the card instead of floating above or between cards. [shape] comes from
 *  the caller's segment index in the merged card. */
@Composable
private fun AutoBackupControlSegment(
    shape: Shape,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(horizontal = Dimens.space16, vertical = Dimens.space12),
            content = content,
        )
    }
}

/** The last-backup moment in the app's own conventions: the profile zone, the
 *  date-format setting, the app language and the system 12/24-hour clock. A stamp
 *  that cannot be parsed still says something: the raw ISO text. */
private fun formatAutoBackupStamp(
    iso: String,
    zone: ZoneId,
    dateFormat: String?,
    locale: Locale,
    is24Hour: Boolean,
): String = runCatching {
    NutritionFormats.formatDateTime(Instant.parse(iso), zone, dateFormat, locale, is24Hour)
}.getOrDefault(iso)
