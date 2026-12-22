package app.frank.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.App
import app.frank.R
import app.frank.chat.ChatSession
import app.frank.chat.ChatStore
import app.frank.chatvm.ChatRunManager
import app.frank.nutrition.NutritionRepository
import app.frank.ui.Dimens
import app.frank.ui.RoutedScreen
import app.frank.ui.ExpressiveListItemModel
import app.frank.ui.ExpressiveStackedList
import app.frank.ui.screenGutter
import app.frank.ui.SettingsContentColumn
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

data class DiaryDataScreenDeps(
    val chatStore: ChatStore,
    val nutritionRepo: NutritionRepository,
    /** Wiping the diary also drops the stored auto-backup password: the keystore
     *  keeps no secret for data the user just erased. */
    val clearBackupSecrets: () -> Unit,
    /** Clearing every chat must also release every run session (in-flight turns,
     *  caches, pending retries) — the same contract ChatListDeps carries for
     *  single-chat deletes. */
    val runManager: ChatRunManager,
    /** The danger zone's "start over": every domain back to defaults, and
     *  [wipeProviders] additionally disconnects providers and deletes their keys.
     *  A one-call seam instead of the graph's `AppResetter` so a test asserts on
     *  its own reset without building the backup machinery behind the real one. */
    val resetApp: suspend (wipeProviders: Boolean) -> Unit,
    /** The danger zone's narrow personalization reset: memory, personas, context,
     *  coach behavior and UI preferences only (health, diary, reminders, providers,
     *  models, Health Connect and language stay). Seams mirror [resetApp] so tests
     *  can wire a real resetter or a no-op. */
    val resetPersonalization: suspend () -> Unit = {},
    val retryPersonalization: suspend () -> Unit = {},
    val personalizationResetFailed: StateFlow<Boolean> = MutableStateFlow(false),
    val personalizationWriteFailed: Flow<Boolean> = flowOf(false),
) {
    fun sessionsState(): StateFlow<List<ChatSession>> =
        chatStore.sessions

    companion object {
        fun fromGraph(): DiaryDataScreenDeps {
            val graph = App.graph
            val personalization = graph.personalizationResetter
            return DiaryDataScreenDeps(
                chatStore = graph.chatStore,
                nutritionRepo = graph.nutritionRepo,
                clearBackupSecrets = { graph.backupSecrets.clear() },
                runManager = graph.chatRunManager,
                resetApp = { wipeProviders -> graph.appResetter.reset(wipeProviders) },
                resetPersonalization = { personalization.reset() },
                retryPersonalization = { personalization.retry() },
                personalizationResetFailed = personalization.resetFailed,
                personalizationWriteFailed = personalization.writeFailed,
            )
        }
    }
}

/** Diary settings only: transfers and destructive actions moved to the root's App
 *  group and its own Danger zone screen. */
@Composable
fun DiaryDataScreen(
    onBack: () -> Unit = {},
    deps: DiaryDataScreenDeps = DiaryDataScreenDeps.fromGraph(),
) {
    val context = LocalContext.current
    var pdfDialog by rememberSaveable { mutableStateOf(false) }
    DiaryDataContent(
        settingsSection = { DiarySettingsSection(repo = deps.nutritionRepo) },
        onBack = onBack,
        onExportPdf = { pdfDialog = true },
    )
    if (pdfDialog) {
        PdfExportDialog(
            repo = deps.nutritionRepo,
            onDismiss = { pdfDialog = false },
            appContext = context.applicationContext,
        )
    }
}

/** Stateless diary-settings renderer; the live settings rows arrive via
 *  [settingsSection] because they collect store flows themselves. */
@Composable
internal fun DiaryDataContent(
    settingsSection: @Composable () -> Unit,
    onBack: () -> Unit,
    onExportPdf: () -> Unit,
) {
    RoutedScreen(
        title = stringResource(R.string.diary_settings_title),
        onBack = onBack,
    ) { padding ->
        SettingsContentColumn(padding) {
            // The PDF export is a diary action, not a transfer: it keeps its own
            // untitled single-row stack directly under the app bar.
            ExpressiveStackedList(
                items = listOf(
                    ExpressiveListItemModel(
                        headline = stringResource(R.string.pdf_export_title),
                        leadingIcon = ImageVector.vectorResource(R.drawable.description),
                        trailingIcon = ImageVector.vectorResource(R.drawable.download),
                        onClick = onExportPdf,
                        testTag = "diary-pdf-export",
                    ),
                ).toImmutableList(),
                modifier = Modifier.padding(
                    top = Dimens.space16,
                    start = screenGutter(),
                    end = screenGutter(),
                ),
            )

            settingsSection()

            Spacer(Modifier.height(Dimens.space24))
        }
    }
}
