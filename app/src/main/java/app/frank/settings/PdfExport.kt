package app.frank.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.R
import app.frank.nutrition.DiaryPdfExporter
import app.frank.nutrition.NutritionRepository
import app.frank.ui.AppButton
import app.frank.ui.AppTextButton
import app.frank.ui.ConnectedField
import app.frank.ui.ConnectedFieldGroup
import app.frank.ui.DateFieldButton
import app.frank.ui.Dimens
import app.frank.ui.ErrorInline
import app.frank.ui.uiLocale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** Owns the PDF export so rotation can neither cancel a mid-write export nor
 *  drop its progress/error — same contract as `BackupViewModel.export`. The
 *  dialog is a pure renderer; the ready file rides in state so the share fires
 *  once per composition, after the rotation settles. */
internal class PdfExportViewModel(
    private val repo: NutritionRepository,
    private val appContext: Context,
) : ViewModel() {

    data class UiState(
        val exporting: Boolean = false,
        val failed: Boolean = false,
        val ready: File? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun export(start: LocalDate, end: LocalDate) {
        // File I/O: a second tap during the export would write a second file.
        if (_state.value.exporting) return
        _state.update { it.copy(exporting = true, failed = false, ready = null) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    DiaryPdfExporter(appContext, repo).export(start, end)
                }
            }
            _state.update {
                it.copy(exporting = false, failed = result.isFailure, ready = result.getOrNull())
            }
        }
    }

    fun consumeReady() = _state.update { it.copy(ready = null) }
}

@Composable
internal fun PdfExportDialog(
    repo: NutritionRepository,
    onDismiss: () -> Unit,
    /** Explicit process-scoped context: the default-parameter VM factory captures
     *  only constructor parameters, never a composition-local read. */
    appContext: Context,
    vm: PdfExportViewModel = viewModel { PdfExportViewModel(repo, appContext) },
) {
    val context = LocalContext.current
    val ui by vm.state.collectAsStateWithLifecycle()
    val today = LocalDate.now(repo.zone())
    // Saveable as epoch days: the chosen range survives rotation.
    var startEpoch by rememberSaveable { mutableLongStateOf(today.minusDays(29).toEpochDay()) }
    var endEpoch by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val start = LocalDate.ofEpochDay(startEpoch)
    val end = LocalDate.ofEpochDay(endEpoch)
    val rangeSwapped = end.isBefore(start)
    val rangeTooLong = start.plusDays(DiaryPdfExporter.MAX_RANGE_DAYS).isBefore(end) ||
        start.plusDays(DiaryPdfExporter.MAX_RANGE_DAYS) == end
    val rangeValid = !rangeSwapped && !rangeTooLong
    val rangeErrorText = if (rangeSwapped) {
        stringResource(R.string.pdf_export_range_order_error)
    } else {
        stringResource(R.string.pdf_export_range_length_error, DiaryPdfExporter.MAX_RANGE_DAYS)
    }
    val failed = stringResource(R.string.pdf_export_failed)

    ui.ready?.let { file ->
        LaunchedEffect(file) {
            sharePdf(context, file)
            vm.consumeReady()
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!ui.exporting) onDismiss() },
        title = { Text(stringResource(R.string.pdf_export_title)) },
        text = {
            Column {
                ConnectedFieldGroup(
                    fields = listOf(
                        ConnectedField(visible = true) { shape ->
                            DateFieldButton(
                                date = start,
                                onDateChange = { startEpoch = it.toEpochDay() },
                                dateFormat = null,
                                locale = uiLocale(),
                                label = stringResource(R.string.pdf_export_start),
                                maxDate = today,
                                shape = shape,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        ConnectedField(visible = true) { shape ->
                            DateFieldButton(
                                date = end,
                                onDateChange = { endEpoch = it.toEpochDay() },
                                dateFormat = null,
                                locale = uiLocale(),
                                label = stringResource(R.string.pdf_export_end),
                                maxDate = today,
                                shape = shape,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                    ).toImmutableList(),
                )
                Spacer(Modifier.height(Dimens.space8))
                Text(
                    stringResource(R.string.pdf_export_hint, DiaryPdfExporter.MAX_RANGE_DAYS),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!rangeValid) {
                    Spacer(Modifier.height(Dimens.space8))
                    ErrorInline(message = rangeErrorText)
                }
                if (ui.failed) {
                    Spacer(Modifier.height(Dimens.space8))
                    ErrorInline(message = failed)
                }
            }
        },
        confirmButton = {
            AppButton(
                // Keep the label and guard re-entry here: swapping the label for a
                // spinner renames and resizes the only action mid-flight (§5.3).
                onClick = { if (!ui.exporting) vm.export(start, end) },
                enabled = rangeValid,
            ) {
                if (ui.exporting) {
                    AppLoadingIndicator(Modifier.size(Dimens.iconMedium))
                    Spacer(Modifier.width(Dimens.space8))
                }
                Text(stringResource(R.string.pdf_export_share))
            }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss, enabled = !ui.exporting) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

private fun sharePdf(context: android.content.Context, file: File) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, context.getString(R.string.pdf_export_share)))
}
