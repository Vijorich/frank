package app.frank.nutritionui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.frank.App
import app.frank.R
import app.frank.StringsResolver
import app.frank.backup.BackupRestorer
import app.frank.backup.FullBackupSources
import app.frank.backup.localizedFullBackupReadme
import app.frank.backup.MIN_BACKUP_PASSWORD_CHARS
import app.frank.nutrition.ImportOutcome
import app.frank.nutrition.ImportRow
import app.frank.nutrition.ImportWarning
import app.frank.nutrition.NutritionFormats
import app.frank.ui.AppButton
import app.frank.ui.AppButtonSize
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppIconButton
import app.frank.ui.AppSecureTextField
import app.frank.ui.AppTextButton
import app.frank.ui.CalloutInline
import app.frank.ui.ConfirmDialog
import app.frank.ui.heading
import app.frank.ui.DataPanel
import app.frank.ui.Dimens
import app.frank.ui.ErrorInline
import app.frank.ui.ExpressiveLeadingIcon
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.FrankTextStyles
import app.frank.ui.SectionHeader
import app.frank.ui.SettingsContentColumn
import app.frank.ui.StackedListItemPosition
import app.frank.ui.rememberIs24Hour
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import java.io.File
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.Locale

@Composable
fun BackupScreen(
    onBack: () -> Unit,
    sources: FullBackupSources = App.graph.fullBackupSources,
    vm: BackupViewModel = viewModel(initializer = { BackupViewModel(sources) }),
) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val readme = remember(resources) {
        val strings = StringsResolver { resId, args -> resources.getString(resId, *args) }
        localizedFullBackupReadme(strings)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val wholesaleBusy = state.busy != null || state.building
    // The restore/export runs NonCancellable after its claim, so leaving the route
    // mid-operation would let a later narrow reset queue behind it and immediately
    // overwrite what was just restored. Block system back while the operation runs.
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = wholesaleBusy,
        onBackCompleted = {},
    )
    val shareLabel = stringResource(R.string.export_share)
    val restoreErrorMsg = stringResource(R.string.backup_restore_failed)
    var exportPasswordOpen by rememberSaveable { mutableStateOf(false) }
    var restorePasswordOpen by rememberSaveable { mutableStateOf(false) }
    // Text is natively saveable; the empty sentinel means no pending picker result.
    var pendingBackupUri by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(vm) {
        vm.effects.collect { effect ->
            when (effect) {
                is BackupEffect.ExportReady -> {
                    // The archive was streamed into the cache file by the ViewModel;
                    // share it without pulling the bytes back into memory.
                    val uri = FileProvider.getUriForFile(
                        ctx,
                        ctx.packageName + ".fileprovider",
                        effect.file
                    )
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    ctx.startActivity(Intent.createChooser(intent, shareLabel))
                    vm.onExportShared()
                }
            }
        }
    }

    val csvPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Reads go through the ViewModel: a large file must not be pulled into memory
        // on the main thread inside this callback.
        vm.onCsvPicked(uri, ctx.contentResolver)
    }

    val backupPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            pendingBackupUri = uri.toString()
            restorePasswordOpen = true
        }

    BackupContent(
        state = state,
        onBack = onBack,
        onExport = { exportPasswordOpen = true },
        onPickBackup = { backupPicker.launch("*/*") },
        onPickCsv = { csvPicker.launch("text/*") },
        onConfirmImport = vm::importCsv,
        onConfirmRestore = vm::confirmRestore,
        onDismissRestore = vm::dismissRestore,
        restoreErrorMsg = restoreErrorMsg,
    )

    if (exportPasswordOpen) {
        BackupPasswordDialog(
            create = true,
            onDismiss = { exportPasswordOpen = false },
            onConfirm = { password ->
                exportPasswordOpen = false
                val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
                vm.export(File(dir, "frank-export.fbk"), password.toCharArray(), readme)
            },
        )
    }
    if (restorePasswordOpen) {
        BackupPasswordDialog(
            create = false,
            onDismiss = {
                restorePasswordOpen = false
                pendingBackupUri = ""
            },
            onConfirm = { password ->
                val uri = pendingBackupUri.takeIf { it.isNotBlank() }?.let(Uri::parse)
                restorePasswordOpen = false
                pendingBackupUri = ""
                if (uri != null) {
                    vm.onBackupPicked(uri, ctx.contentResolver, password.toCharArray())
                }
            },
        )
    }
}

@Composable
internal fun BackupPasswordDialog(
    create: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val password = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    val repeated = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    val value = password.text.toString()
    val repeatedValue = repeated.text.toString()
    val matches = !create || value == repeatedValue
    val showMismatch = create && repeatedValue.isNotEmpty() && !matches
    val valid = value.length >= MIN_BACKUP_PASSWORD_CHARS && matches
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (create) R.string.backup_password_title_create
                    else R.string.backup_password_title_restore
                )
            )
        },
        text = {
            // Scrollable: two fields, the hint and the mismatch line must stay
            // reachable at large font scales (§7).
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.space8),
            ) {
                Text(
                    stringResource(
                        if (create) R.string.backup_password_hint
                        else R.string.backup_password_restore_hint,
                        MIN_BACKUP_PASSWORD_CHARS
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AppSecureTextField(
                    state = password,
                    obfuscated = true,
                    label = stringResource(R.string.backup_password_label),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backupPassword"),
                )
                if (create) {
                    AppSecureTextField(
                        state = repeated,
                        obfuscated = true,
                        label = stringResource(R.string.backup_password_confirm_label),
                        isError = showMismatch,
                        supportingText = stringResource(
                            if (showMismatch) R.string.backup_password_mismatch
                            else R.string.backup_password_match_instruction,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backupPasswordConfirm"),
                    )
                }
            }
        },
        confirmButton = {
            AppButton(onClick = { onConfirm(value) }, enabled = valid) {
                Text(stringResource(R.string.backup_password_continue))
            }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/**
 * Stateless backup renderer; parsing/import/restore live in [BackupViewModel].
 *
 * Three jobs, three weights: one export card carrying the screen's single filled
 * CTA and its own footnote, one automatic-backup card, and one restore stack of
 * two rows for the rare transfers. Result callouts render under the stack that
 * produced them, so no note floats between cards.
 */
@Composable
internal fun BackupContent(
    state: BackupUiState,
    onBack: () -> Unit,
    onExport: () -> Unit,
    onPickBackup: () -> Unit,
    onPickCsv: () -> Unit,
    onConfirmImport: (List<ImportRow>) -> Unit,
    onConfirmRestore: () -> Unit,
    onDismissRestore: () -> Unit,
    restoreErrorMsg: String,
) {
    val importErrorMsg = stringResource(R.string.import_error)
    val exportErrorMsg = stringResource(R.string.dl_err_io)
    val wholesaleBusy = state.busy != null || state.building

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.backup_title)) },
                navigationIcon = {
                    AppIconButton(
                        onClick = onBack,
                        enabled = !wholesaleBusy,
                    ) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
            )
        },
    ) { padding ->
        SettingsContentColumn(
            padding = padding,
            modifier = Modifier.padding(top = Dimens.space16, bottom = Dimens.space24),
        ) {
            // The section gaps belong to the children, not to a parent
            // arrangement: AutoBackupSection emits a second top-level node into
            // this column (the round-now action block, a disclosure), and a
            // parent-arranged gap around a disclosure survives the whole
            // collapse and snaps away in one frame when the node is disposed. The
            // first section needs no top step (DESIGN.md §4.5).
            Column {
                BackupExportPanel(
                    meals = state.mealCount,
                    water = state.waterCount,
                    weight = state.weightCount,
                    chats = state.chatCount,
                    recipes = state.recipeCount,
                    building = state.building,
                    enabled = state.busy == null,
                    error = if (state.exportError) exportErrorMsg else null,
                    ready = state.ready,
                    droppedPhotos = state.exportDroppedPhotos,
                    onExport = onExport,
                )

                AutoBackupSection(
                    zone = state.zone,
                    modifier = Modifier.padding(top = Dimens.space24),
                )

                BackupTransferSection(
                    restore = state.restore,
                    csv = state.csv,
                    busyRestore = state.busy == BackupOp.Restore,
                    busyCsv = state.busy == BackupOp.Csv,
                    enabled = state.busy == null,
                    dateFormat = state.dateFormat,
                    onPickBackup = onPickBackup,
                    onPickCsv = onPickCsv,
                    onConfirmImport = onConfirmImport,
                    importErrorMsg = importErrorMsg,
                    restoreErrorMsg = restoreErrorMsg,
                    modifier = Modifier.padding(top = Dimens.space24),
                )
            }
        }
    }

    state.pendingRestore?.let { parsed ->
        val nutrition = parsed.backup.nutrition
        val household = parsed.backup.household
        // The archive replaces EVERYTHING — show the full blast radius, not just
        // the nutrition counts (chats, recipes, personas and photos go too).
        // The household domains are the exception: without a household snapshot
        // in the archive the restorer keeps the existing rows, so those four
        // lines are listed only when the wipe will actually happen.
        val measurementCount = BackupRestorer.restoredMeasurementCount(nutrition)
        val lines = buildList {
            add(
                pluralStringResource(
                    R.plurals.backup_confirm_meals,
                    nutrition.meals.size,
                    nutrition.meals.size
                )
            )
            add(
                pluralStringResource(
                    R.plurals.backup_confirm_water,
                    nutrition.water.size,
                    nutrition.water.size
                )
            )
            add(
                pluralStringResource(
                    R.plurals.backup_confirm_measurements,
                    measurementCount,
                    measurementCount
                )
            )
            add(
                pluralStringResource(
                    R.plurals.backup_confirm_chats,
                    parsed.backup.chats.size,
                    parsed.backup.chats.size
                )
            )
            if (household != null) {
                add(
                    pluralStringResource(
                        R.plurals.backup_confirm_recipes,
                        household.recipes.size,
                        household.recipes.size
                    )
                )
                add(
                    pluralStringResource(
                        R.plurals.backup_confirm_products,
                        household.products.size,
                        household.products.size
                    )
                )
                add(
                    pluralStringResource(
                        R.plurals.backup_confirm_shopping,
                        household.shoppingItems.size,
                        household.shoppingItems.size
                    )
                )
                add(
                    pluralStringResource(
                        R.plurals.backup_confirm_menu_plan,
                        household.menuPlan.size,
                        household.menuPlan.size
                    )
                )
            }
            add(
                pluralStringResource(
                    R.plurals.backup_confirm_personas,
                    parsed.backup.personas.size,
                    parsed.backup.personas.size
                )
            )
            add(
                pluralStringResource(
                    R.plurals.backup_confirm_photos,
                    parsed.photoFiles.size,
                    parsed.photoFiles.size
                )
            )
            add(
                pluralStringResource(
                    R.plurals.backup_confirm_progress_photos,
                    parsed.progressPhotoFiles.size,
                    parsed.progressPhotoFiles.size
                )
            )
        }
        ConfirmDialog(
            title = stringResource(R.string.restore_confirm_title),
            text = stringResource(R.string.restore_confirm_text) + "\n" + lines.joinToString("\n"),
            confirmLabel = stringResource(R.string.backup_restore_confirm),
            onConfirm = onConfirmRestore,
            onDismiss = onDismissRestore,
        )
    }
}

@Composable
private fun BackupSection(title: String, content: @Composable () -> Unit) {
    DataPanel {
        Text(
            title,
            style = MaterialTheme.typography.titleMediumEmphasized,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.heading(),
        )
        Spacer(Modifier.height(Dimens.space12))
        content()
    }
}

@Composable
private fun BackupExportPanel(
    meals: Int,
    water: Int,
    weight: Int,
    chats: Int,
    recipes: Int,
    building: Boolean,
    enabled: Boolean,
    error: String?,
    ready: Boolean,
    droppedPhotos: Int,
    onExport: () -> Unit,
) {
    // Zero counts are dropped: an empty database is "nothing to export", not a wall
    // of zeros (DESIGN.md §6.1 Empty is not zero). With data, one compact metadata line.
    val counts = buildList {
        if (meals > 0) add(pluralStringResource(R.plurals.backup_confirm_meals, meals, meals))
        if (water > 0) add(pluralStringResource(R.plurals.backup_confirm_water, water, water))
        if (weight > 0) {
            add(pluralStringResource(R.plurals.backup_confirm_measurements, weight, weight))
        }
        if (chats > 0) add(pluralStringResource(R.plurals.backup_confirm_chats, chats, chats))
        if (recipes > 0) {
            add(pluralStringResource(R.plurals.backup_confirm_recipes, recipes, recipes))
        }
    }.joinToString(" · ")

    BackupSection(stringResource(R.string.backup_export_header)) {
        if (counts.isNotEmpty()) {
            Text(
                counts,
                style = FrankTextStyles.tabular(MaterialTheme.typography.bodySmall),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Dimens.space12))
        }
        AppButton(
            onClick = onExport,
            // Stay enabled while building: the VM refuses re-entry, and a disabled
            // button dims the spinner to the disabled-content colour (§5.3).
            enabled = enabled,
            loading = building,
            size = AppButtonSize.M,
            leadingIcon = ImageVector.vectorResource(R.drawable.ic_share),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("backup-export-action"),
        ) {
            Text(stringResource(R.string.export_share))
        }
        error?.let {
            Spacer(Modifier.height(Dimens.space12))
            ErrorInline(
                message = it,
                shape = RoundedCornerShape(Dimens.radiusPanelContent),
            )
        }
        if (droppedPhotos > 0) {
            Spacer(Modifier.height(Dimens.space12))
            // Tertiary, not error: the export itself succeeded; this is the DESIGN.md
            // "attention without failure" tone for a degraded-but-usable result.
            CalloutInline(
                message = pluralStringResource(
                    R.plurals.export_truncated_photos,
                    droppedPhotos,
                    droppedPhotos
                ),
                container = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.testTag("backup-export-truncated"),
                shape = RoundedCornerShape(Dimens.radiusPanelContent),
            )
        }
        if (ready) {
            Spacer(Modifier.height(Dimens.space12))
            DoneNote(stringResource(R.string.export_done))
        }
        Spacer(Modifier.height(Dimens.space16))
        // The panel's own footnote: what the archive holds. It belongs to THIS card,
        // so it lives in it — a loose line here would read as belonging to the next
        // panel too (DESIGN.md: notes live inside the container they explain).
        Text(
            stringResource(R.string.export_full_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Restore and import are rare, one-shot transfers, not two more primary actions:
 * they live in one merged stack under a single header, the way every other
 * settings destination does. Export keeps the screen's one filled CTA.
 *
 * Each row owns its result: the error/confirm callout or the CSV preview renders
 * directly under the stack that produced it.
 */
@Composable
private fun BackupTransferSection(
    restore: RestoreState,
    csv: CsvState,
    busyRestore: Boolean,
    busyCsv: Boolean,
    enabled: Boolean,
    dateFormat: String?,
    onPickBackup: () -> Unit,
    onPickCsv: () -> Unit,
    onConfirmImport: (List<ImportRow>) -> Unit,
    importErrorMsg: String,
    restoreErrorMsg: String,
    modifier: Modifier = Modifier,
) {
    val retryLabel = stringResource(R.string.action_retry)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Dimens.space12)) {
        Column {
            // This section carries its own 24dp top step (the host column does not
            // arrange gaps), so the header's own top step is dropped at this
            // boundary (§4.5).
            SectionHeader(
                stringResource(R.string.backup_transfer_group),
                topSpacing = 0.dp,
                horizontalPadding = screenGutter(),
            )
            ExpressiveStackedGroup(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = screenGutter()),
            ) {
                TransferRow(
                    headline = stringResource(R.string.backup_restore_row),
                    supporting = stringResource(R.string.backup_restore_row_desc),
                    iconRes = R.drawable.download,
                    busy = busyRestore,
                    enabled = enabled,
                    onClick = onPickBackup,
                    tag = "backup-restore-action",
                    position = stackedListItemPosition(0, 2),
                )
                TransferRow(
                    headline = stringResource(R.string.backup_import_row),
                    supporting = stringResource(R.string.backup_import_row_desc),
                    iconRes = R.drawable.description,
                    busy = busyCsv,
                    enabled = enabled,
                    onClick = onPickCsv,
                    tag = "backup-csv-action",
                    position = stackedListItemPosition(1, 2),
                )
            }
        }

        val calloutModifier = Modifier.padding(horizontal = screenGutter())
        when (restore) {
            is RestoreState.Idle -> Unit
            is RestoreState.ParseError -> ErrorInline(
                message = importErrorMsg,
                retryLabel = retryLabel,
                onRetry = onPickBackup,
                modifier = calloutModifier,
            )

            is RestoreState.Error -> ErrorInline(
                message = restoreErrorMsg,
                retryLabel = retryLabel,
                onRetry = onPickBackup,
                modifier = calloutModifier,
            )

            is RestoreState.Done -> Column {
                DoneNote(
                    text = stringResource(
                        R.string.backup_import_done,
                        restore.meals, restore.water, restore.weight,
                    ),
                    modifier = calloutModifier,
                )
                if (!restore.photosComplete) {
                    CalloutInline(
                        message = stringResource(R.string.backup_restore_photos_incomplete),
                        modifier = calloutModifier.testTag("restore-photos-incomplete"),
                    )
                }
            }
        }

        when (csv) {
            is CsvState.Idle -> Unit
            is CsvState.Error -> ErrorInline(
                message = importErrorMsg,
                retryLabel = retryLabel,
                onRetry = onPickCsv,
                modifier = calloutModifier,
            )

            is CsvState.Preview -> CsvPreviewCard(
                outcome = csv.outcome,
                dateFormat = dateFormat,
                busy = busyCsv,
                onImport = onConfirmImport,
            )

            is CsvState.Done -> DoneNote(
                text = stringResource(R.string.import_done, csv.added, csv.skipped),
                modifier = calloutModifier,
            )
        }
    }
}

/** A file-pick action row: leading glyph, headline, one-line consequence, and a
 *  chevron — replaced in place by a spinner while its operation runs, so the row
 *  never reserves an empty progress band. */
@Composable
private fun TransferRow(
    headline: String,
    supporting: String,
    iconRes: Int,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String,
    position: StackedListItemPosition,
) {
    ExpressiveListItem(
        headline = headline,
        supportingText = supporting,
        leading = {
            ExpressiveLeadingIcon(icon = ImageVector.vectorResource(iconRes))
        },
        trailing = if (busy) {
            {
                // The app's one indeterminate-wait component: the morphing loading
                // indicator, sized into the row's trailing slot.
                AppLoadingIndicator(
                    modifier = Modifier.size(Dimens.iconMedium),
                    color = LocalContentColor.current,
                )
            }
        } else {
            null
        },
        enabled = enabled,
        onClick = onClick,
        position = position,
        modifier = Modifier.testTag(tag),
    )
}

@Composable
private fun importWarningText(warning: ImportWarning): String = when (warning) {
    ImportWarning.NoData -> stringResource(R.string.import_warn_no_data)
    is ImportWarning.SkippedTotals -> pluralStringResource(
        R.plurals.import_warn_skipped_totals,
        warning.count,
        warning.count,
    )
    ImportWarning.NoDateColumn -> stringResource(R.string.import_warn_no_date_column)
    is ImportWarning.UnparseableDates -> pluralStringResource(
        R.plurals.import_warn_unparseable_dates,
        warning.count,
        warning.count,
    )
    is ImportWarning.MissingDates -> pluralStringResource(
        R.plurals.import_warn_missing_dates,
        warning.count,
        warning.count,
    )
    is ImportWarning.UnrecognizedColumns -> stringResource(
        R.string.import_warn_unrecognized_columns,
        warning.columns.joinToString(", "),
    )
}

/** "12 Mar 14:05" preview label for an ISO logged-at value. Pure, so the preview card
 *  can cache its eight rows instead of building a formatter per row. The time
 *  rides the app's shared clock ([NutritionFormats.timeFormatter]) at the
 *  timestamp's OWN local time, so an offset-bearing export is not re-zoned into a
 *  different day's clock; a value whose time cannot be parsed shows its date only. */
private fun previewTimeLabel(
    iso: String?,
    dateFormat: String?,
    locale: Locale,
    is24Hour: Boolean,
): String? {
    if (iso == null) return null
    val date = NutritionFormats.formatDate(iso.substringBefore('T'), dateFormat, locale)
    val time = previewClock(iso, locale, is24Hour) ?: return date
    return "$date $time"
}

/** The clock half of [previewTimeLabel]: `Z`, a numeric offset or no offset all
 *  read their own wall-clock fields; no parse, no time. */
private fun previewClock(iso: String, locale: Locale, is24Hour: Boolean): String? {
    val local = runCatching { LocalDateTime.parse(iso) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(iso) }.getOrNull()?.toLocalDateTime()
        ?: return null
    return local.toLocalTime().format(NutritionFormats.timeFormatter(locale, is24Hour))
}

@Composable
private fun CsvPreviewCard(
    outcome: ImportOutcome,
    dateFormat: String?,
    busy: Boolean,
    onImport: (List<ImportRow>) -> Unit,
) {
    val locale = uiLocale()
    val is24Hour = rememberIs24Hour()
    DataPanel(Modifier.testTag("csv-preview")) {
        Text(
            pluralStringResource(
                R.plurals.import_preview,
                outcome.rows.size,
                outcome.rows.size
            ),
            style = MaterialTheme.typography.titleMediumEmphasized,
        )
        outcome.detectedApp?.let { app ->
            Text(
                stringResource(R.string.import_app, app),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (outcome.warnings.isNotEmpty()) {
            Spacer(Modifier.height(Dimens.space8))
            val warningTexts = mutableListOf<String>()
            for (warning in outcome.warnings) warningTexts += importWarningText(warning)
            Text(
                warningTexts.joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(Dimens.space8))
        // The eight preview labels are pure values of the outcome: format them once
        // instead of rebuilding a date formatter per row per recomposition. The clock
        // setting is a key too: a 12/24-hour switch must relabel the rows.
        val wholeKcal = rememberWholeNumberText(locale)
        val previewRows = remember(outcome.rows, dateFormat, locale, is24Hour) {
            outcome.rows.take(8).map { row ->
                row to previewTimeLabel(row.loggedAtIso, dateFormat, locale, is24Hour)
            }
        }
        previewRows.forEach { (row, formattedTime) ->
            val kcalText =
                row.calories?.let { stringResource(R.string.import_preview_kcal, wholeKcal(it)) }
            val timeLabel = formattedTime ?: stringResource(R.string.profile_not_set)
            Text(
                if (kcalText != null) {
                    stringResource(
                        R.string.import_preview_row_kcal,
                        timeLabel,
                        row.mealType,
                        row.description,
                        kcalText
                    )
                } else {
                    stringResource(
                        R.string.import_preview_row,
                        timeLabel,
                        row.mealType,
                        row.description
                    )
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (outcome.rows.size > 8) {
            Text(
                stringResource(R.string.import_more),
                style = MaterialTheme.typography.bodySmall
            )
        }
        Spacer(Modifier.height(Dimens.space12))
        Text(
            stringResource(R.string.import_preview_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Dimens.space12))
        AppFilledTonalButton(
            onClick = { onImport(outcome.rows) },
            enabled = outcome.rows.isNotEmpty() && !busy,
            size = AppButtonSize.M,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                pluralStringResource(
                    R.plurals.import_do,
                    outcome.rows.size,
                    outcome.rows.size
                )
            )
        }
    }
}

/** Success note in the panel that produced it: a tonal callout, never a loose line
 *  between cards. */
@Composable
private fun DoneNote(text: String, modifier: Modifier = Modifier) {
    CalloutInline(
        message = text,
        modifier = modifier,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        leading = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    ImageVector.vectorResource(R.drawable.check_circle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(Dimens.iconRow),
                )
            }
        },
    )
}
